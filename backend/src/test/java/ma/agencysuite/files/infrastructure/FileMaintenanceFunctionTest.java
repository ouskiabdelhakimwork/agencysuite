package ma.agencysuite.files.infrastructure;

import static ma.agencysuite.TestTokens.agency;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import jakarta.persistence.EntityManager;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.assertj.core.api.AbstractThrowableAssert;
import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.hibernate.query.NativeQuery;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Fonction SQL {@code agencies_with_file_maintenance} (V15), la seule chose qui traverse les agences pour la
 * maintenance des fichiers : bornes de chaque parametre (une borne refusee = un test, les bornes elles-memes sont
 * acceptees ; l'erreur 22023 est levee AVANT toute lecture), {@code SECURITY DEFINER} a chemin de recherche fige,
 * {@code EXECUTE} retire a {@code PUBLIC}, <b>uniquement des identifiants d'agences</b> rendus, rien de modifie, et Row
 * Level Security intacte en SQL direct.
 *
 * <p>Les instants sont pris par rapport a l'horloge de la base, avec au moins une minute de marge sur les bornes
 * d'horloge (comme les tests de V13).
 */
@FilesTest
class FileMaintenanceFunctionTest {

    private static final String CALL = """
            SELECT work_agency_id FROM agencies_with_file_maintenance(CAST(:now AS timestamptz),
                CAST(:uploading AS timestamptz), CAST(:pending AS timestamptz), CAST(:trashed AS timestamptz),
                CAST(:limit AS integer))
            """;
    private static final String INVALID_PARAMETER = "22023";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private FilesTestData filesData;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyA;
    private UUID agencyB;
    private UUID folderA;
    private UUID folderB;
    private Instant now;

    @BeforeEach
    void createTwoAgenciesAndReadTheDatabaseClock() throws Exception {
        FakeClamd.clean();
        api = new FilesApi(mvc);
        agencyA = data.createAgency("fmf-a-" + suffix);
        agencyB = data.createAgency("fmf-b-" + suffix);
        folderA = api.internalFolderId(agency(agencyA), "MISC");
        folderB = api.internalFolderId(agency(agencyB), "MISC");
        now = databaseNow();
    }

    @AfterEach
    void cleanUp() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- p_limit

    @ParameterizedTest
    @ValueSource(ints = {1, 100})
    void theLimitBoundsAreAccepted(int limit) {
        assertThatCode(() -> call(now, now.minus(Duration.ofHours(2)), now.minus(Duration.ofDays(2)),
                now.minus(Duration.ofDays(40)), limit)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(ints = {0, -1, 101, 1000})
    void aLimitOutsideOneToHundredIsRefused(int limit) {
        assertRefused(() -> call(now, now.minus(Duration.ofHours(2)), now.minus(Duration.ofDays(2)),
                now.minus(Duration.ofDays(40)), limit), "p_limit must be between 1 and 100");
    }

    // ---- p_now

    @ParameterizedTest
    @ValueSource(longs = {-240, 0, 240})
    void aClockWithinFiveMinutesOfTheDatabaseIsAccepted(long offsetSeconds) {
        Instant at = now.plusSeconds(offsetSeconds);

        assertThatCode(() -> call(at, at.minus(Duration.ofHours(2)), at.minus(Duration.ofDays(2)),
                at.minus(Duration.ofDays(40)), 10)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {-360, -3_600, -86_400, 360, 3_600, 86_400, 31_536_000})
    void aClockMoreThanFiveMinutesAwayFromTheDatabaseIsRefused(long offsetSeconds) {
        Instant at = now.plusSeconds(offsetSeconds);

        assertRefused(() -> call(at, at.minus(Duration.ofHours(2)), at.minus(Duration.ofDays(2)),
                at.minus(Duration.ofDays(40)), 10), "p_now must be within 5 minutes of the database clock");
    }

    // ---- p_uploading_before : de 10 minutes a 7 jours avant p_now

    @ParameterizedTest
    @ValueSource(longs = {601, 3_600, 604_799})
    void anUploadThresholdBetweenTenMinutesAndSevenDaysIsAccepted(long ageSeconds) {
        assertThatCode(() -> call(now, now.minusSeconds(ageSeconds), now.minus(Duration.ofDays(2)),
                now.minus(Duration.ofDays(40)), 10)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 60, 599, -3_600, 604_801, 2_592_000})
    void anUploadThresholdYoungerThanTenMinutesOrOlderThanSevenDaysIsRefused(long ageSeconds) {
        assertRefused(() -> call(now, now.minusSeconds(ageSeconds), now.minus(Duration.ofDays(2)),
                now.minus(Duration.ofDays(40)), 10), "p_uploading_before must be between 7 days and 10 minutes");
    }

    // ---- p_scan_pending_before : de 1 heure a 30 jours avant p_now

    @ParameterizedTest
    @ValueSource(longs = {3_601, 86_400, 2_591_999})
    void aPendingScanThresholdBetweenOneHourAndThirtyDaysIsAccepted(long ageSeconds) {
        assertThatCode(() -> call(now, now.minus(Duration.ofHours(2)), now.minusSeconds(ageSeconds),
                now.minus(Duration.ofDays(40)), 10)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 600, 3_599, -86_400, 2_592_001, 31_536_000})
    void aPendingScanThresholdYoungerThanOneHourOrOlderThanThirtyDaysIsRefused(long ageSeconds) {
        assertRefused(() -> call(now, now.minus(Duration.ofHours(2)), now.minusSeconds(ageSeconds),
                now.minus(Duration.ofDays(40)), 10), "p_scan_pending_before must be between 30 days and 1 hour");
    }

    // ---- p_trashed_before : de 1 jour a 366 jours avant p_now

    @ParameterizedTest
    @ValueSource(longs = {86_401, 2_592_000, 31_622_399})
    void aTrashThresholdBetweenOneDayAndAYearIsAccepted(long ageSeconds) {
        assertThatCode(() -> call(now, now.minus(Duration.ofHours(2)), now.minus(Duration.ofDays(2)),
                now.minusSeconds(ageSeconds), 10)).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(longs = {0, 3_600, 86_399, -86_400, 31_622_401, 315_360_000})
    void aTrashThresholdYoungerThanOneDayOrOlderThanAYearIsRefused(long ageSeconds) {
        assertRefused(() -> call(now, now.minus(Duration.ofHours(2)), now.minus(Duration.ofDays(2)),
                now.minusSeconds(ageSeconds), 10), "p_trashed_before must be between 366 days and 1 day");
    }

    // ---- parametres obligatoires

    @Test
    void aMissingParameterIsRefused() {
        Instant uploading = now.minus(Duration.ofHours(2));
        Instant pending = now.minus(Duration.ofDays(2));
        Instant trashed = now.minus(Duration.ofDays(40));

        assertRefused(() -> call(null, uploading, pending, trashed, 10), "all parameters are required");
        assertRefused(() -> call(now, null, pending, trashed, 10), "all parameters are required");
        assertRefused(() -> call(now, uploading, null, trashed, 10), "all parameters are required");
        assertRefused(() -> call(now, uploading, pending, null, 10), "all parameters are required");
        assertRefused(() -> call(now, uploading, pending, trashed, null), "all parameters are required");
    }

    // ---- ce que la fonction rend

    @Test
    void itReturnsTheAgenciesWithWorkAndOnlyThose() {
        // A : un envoi interrompu depuis 2 h ; B : un envoi de 30 minutes seulement (pas encore interrompu)
        filesData.insertAbandonedUpload(agencyA, folderA, 100, Duration.ofHours(2));
        filesData.insertAbandonedUpload(agencyB, folderB, 100, Duration.ofMinutes(30));

        List<UUID> found = call(now, now.minus(Duration.ofHours(1)), now.minus(Duration.ofDays(2)),
                now.minus(Duration.ofDays(40)), 100);

        assertThat(found).contains(agencyA).doesNotContain(agencyB);
    }

    @Test
    void itFindsTheAgenciesWithALostScanOrAFileToPurge() {
        UUID lostScan = filesData.insertFile(agencyA, folderA, "PENDING", 10);
        filesData.backdateUpdatedAt(lostScan, Duration.ofDays(3));
        UUID trashed = filesData.insertFile(agencyB, folderB, "CLEAN", 10);
        filesData.backdateDeletedAt(trashed, Duration.ofDays(40));

        List<UUID> found = call(now, now.minus(Duration.ofHours(1)), now.minus(Duration.ofDays(2)),
                now.minus(Duration.ofDays(30)), 100);

        assertThat(found).contains(agencyA, agencyB);
    }

    /** Contrat etroit : une seule colonne, un identifiant d'agence. Jamais un nom, un fichier ou un compteur. */
    @Test
    void itReturnsASingleColumnWhichIsAnAgencyIdentifier() {
        @SuppressWarnings("unchecked")
        List<Object> columns = platform(() -> (List<Object>) entityManager.createNativeQuery("""
                SELECT a.attname FROM pg_proc p
                CROSS JOIN LATERAL unnest(p.proargnames, p.proargmodes) WITH ORDINALITY AS a(attname, mode, n)
                WHERE p.proname = 'agencies_with_file_maintenance' AND a.mode = 't' ORDER BY a.n
                """).getResultList());

        assertThat(columns).containsExactly("work_agency_id");
        List<UUID> found = call(now, now.minus(Duration.ofHours(1)), now.minus(Duration.ofDays(2)),
                now.minus(Duration.ofDays(30)), 100);
        assertThat(found).allSatisfy(id -> assertThat(id).isInstanceOf(UUID.class));
    }

    @Test
    void itModifiesNothing() {
        UUID abandoned = filesData.insertAbandonedUpload(agencyA, folderA, 100, Duration.ofHours(2));
        UUID trashed = filesData.insertFile(agencyA, folderA, "CLEAN", 10);
        filesData.backdateDeletedAt(trashed, Duration.ofDays(40));
        long files = filesData.countFiles(agencyA);
        long used = filesData.usedBytes(agencyA);

        call(now, now.minus(Duration.ofHours(1)), now.minus(Duration.ofDays(2)), now.minus(Duration.ofDays(30)), 100);

        assertThat(filesData.countFiles(agencyA)).isEqualTo(files);
        assertThat(filesData.usedBytes(agencyA)).isEqualTo(used);
        assertThat(filesData.fileExists(abandoned)).isTrue();
        assertThat(filesData.fileExists(trashed)).isTrue();
        assertThat(filesData.statusOf(abandoned)).isEqualTo("UPLOADING");
    }

    // ---- droits et RLS

    /**
     * SECURITY DEFINER, chemin de recherche fige (pas de detournement par un objet du meme nom dans un autre schema),
     * EXECUTE retire a PUBLIC et accorde au seul role applicatif.
     */
    @Test
    @SuppressWarnings("unchecked")
    void theFunctionIsSecurityDefinerWithAFixedSearchPathAndNotCallableByPublic() {
        List<Object[]> functions = platform(() -> (List<Object[]>) entityManager.createNativeQuery("""
                SELECT proname, prosecdef, proconfig::text, proacl::text FROM pg_proc
                WHERE proname = 'agencies_with_file_maintenance'
                """).getResultList());

        assertThat(functions).hasSize(1);
        Object[] function = functions.get(0);
        assertThat(function[1]).as("SECURITY DEFINER").isEqualTo(true);
        assertThat((String) function[2]).as("chemin de recherche").contains("search_path=public, pg_temp");
        assertThat((String) function[3]).as("droits").contains("agencysuite_app=X/")
                .doesNotStartWith("{=X").doesNotContain(",=X");
    }

    /**
     * La fonction voit les fichiers de toutes les agences sans ouvrir de perimetre ; l'acces direct aux tables, lui,
     * reste filtre : une session sans agence ne voit rien, une session d'agence ne voit que ses lignes.
     */
    @Test
    void rowLevelSecurityStaysIntactInDirectSqlWhileTheFunctionSeesEveryAgency() {
        filesData.insertAbandonedUpload(agencyA, folderA, 100, Duration.ofHours(2));
        filesData.insertAbandonedUpload(agencyB, folderB, 100, Duration.ofHours(2));

        List<UUID> found = call(now, now.minus(Duration.ofHours(1)), now.minus(Duration.ofDays(2)),
                now.minus(Duration.ofDays(30)), 100);
        Number withoutScope = transaction.execute(status -> (Number) entityManager
                .createNativeQuery("SELECT count(*) FROM stored_file").getSingleResult());
        Number seenByA = TenantContext.callAsAgency(new AgencyId(agencyA), () -> transaction.execute(status ->
                (Number) entityManager.createNativeQuery("SELECT count(*) FROM stored_file").getSingleResult()));
        Number otherAgencyRowsSeenByA = TenantContext.callAsAgency(new AgencyId(agencyA), () -> transaction.execute(
                status -> (Number) entityManager.createNativeQuery("SELECT count(*) FROM stored_file WHERE agency_id = :b")
                        .setParameter("b", agencyB).getSingleResult()));

        assertThat(found).contains(agencyA, agencyB);
        assertThat(withoutScope.longValue()).as("session sans agence").isZero();
        assertThat(seenByA.longValue()).as("agence A").isEqualTo(1);
        assertThat(otherAgencyRowsSeenByA.longValue()).as("lignes de B vues par A").isZero();
    }

    // ---- aides

    private static void assertRefused(ThrowingCallable call, String message) {
        AbstractThrowableAssert<?, ? extends Throwable> assertion = assertThatThrownBy(call).rootCause();
        assertion.hasMessageContaining(message);
        assertion.isInstanceOfSatisfying(SQLException.class,
                error -> assertThat(error.getSQLState()).as("SQLSTATE").isEqualTo(INVALID_PARAMETER));
    }

    /** Appel sans perimetre (comme la maintenance) : seule la fonction voit les agences. */
    @SuppressWarnings("unchecked")
    private List<UUID> call(Instant at, Instant uploading, Instant pending, Instant trashed, Integer limit) {
        return transaction.execute(status -> {
            NativeQuery<?> query = entityManager.createNativeQuery(CALL).unwrap(NativeQuery.class);
            query.setParameter("now", at, Instant.class);
            query.setParameter("uploading", uploading, Instant.class);
            query.setParameter("pending", pending, Instant.class);
            query.setParameter("trashed", trashed, Instant.class);
            query.setParameter("limit", limit, Integer.class);
            return (List<UUID>) query.getResultList();
        });
    }

    private Instant databaseNow() {
        Object value = transaction.execute(status -> entityManager.createNativeQuery("SELECT now()")
                .getSingleResult());
        return switch (value) {
            case Instant instant -> instant;
            case java.time.OffsetDateTime offset -> offset.toInstant();
            case Timestamp timestamp -> timestamp.toInstant();
            default -> throw new IllegalStateException("Type inattendu : " + value.getClass());
        };
    }

    private <T> T platform(Supplier<T> work) {
        return TenantContext.callAsPlatform(() -> transaction.execute(status -> work.get()));
    }
}
