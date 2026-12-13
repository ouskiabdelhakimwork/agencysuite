package ma.agencysuite.shared.tasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import jakarta.persistence.EntityManager;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import javax.sql.DataSource;
import ma.agencysuite.TestcontainersConfiguration;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tasks.TaskClaimer.ClaimedTask;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Correctif V16 : {@code claim_background_tasks} ne rend jamais plus de {@code p_limit} tâches.
 *
 * <p><b>Cause du défaut de V13</b> : {@code UPDATE ... WHERE id IN (SELECT ... LIMIT p_limit FOR UPDATE SKIP LOCKED)}.
 * Quand le planificateur choisit un « Nested Loop Semi Join » dont la sous-requête est le côté interne (typiquement
 * parce que les statistiques annoncent une table vide ou presque, donc une file vide qui reçoit soudain quelques
 * tâches), la sous-requête est exécutée une fois par ligne de la table cible ; à chaque exécution, {@code LockRows}
 * saute les lignes déjà modifiées par la commande en cours et en prend d'autres : la {@code LIMIT} borne chaque
 * exécution, pas le total. Mesuré sur V13 : 5 tâches rendues pour {@code p_limit = 2}.
 *
 * <p>Ces tests sont rouges sur V13 et verts sur V16 (sélection calculée une seule fois, CTE {@code MATERIALIZED}).
 * Le premier reproduit le déclencheur réel (statistiques périmées) et répète le scénario : le dépassement dépend de
 * l'ordre physique des lignes, donc il n'est pas constant d'un tour à l'autre, d'où les {@value #ROUNDS} tours. Le
 * second force le pire plan et ne dépend ni des statistiques ni de l'ordre des lignes.
 *
 * <p>Les opérations de maintenance de la base ({@code ANALYZE}, {@code SET LOCAL}) passent par une connexion directe
 * de la source de données, avec le compte propriétaire (comme {@link PlatformTestData}). Tests uniquement.
 */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class TaskClaimLimitTest {

    private static final int LIMIT = 2;
    private static final int READY = 8;
    private static final int ROUNDS = 30;
    private static final String TYPE = "CLAIM_LIMIT_PROBE";

    @Autowired
    private TaskClaimer claimer;
    @Autowired
    private TaskQueue queue;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private TransactionTemplate transaction;
    @Autowired
    private EntityManager entityManager;
    @Autowired
    private DataSource dataSource;

    private final String suffix = PlatformTestData.randomSuffix();
    private AgencyId agency;
    /** Proche de l'heure réelle : la fonction refuse une horloge à plus de 5 minutes de celle de la base. */
    private Instant now;

    @BeforeEach
    void createAnAgencyAndTheClock() {
        agency = new AgencyId(data.createAgency("tcl-" + suffix));
        Instant reference = DatabaseClock.now(transaction, entityManager);
        Instant jvm = Instant.now();
        now = (reference.isAfter(jvm) ? reference : jvm).plusSeconds(30);
    }

    @AfterEach
    void deleteTestData() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void aClaimNeverReturnsMoreThanTheLimitWhenTheQueueStatisticsAreStale() throws SQLException {
        // Les statistiques ne sont "vraies" que si aucune autre tache n'existe : sinon le scenario n'a pas lieu d'etre
        assumeTrue(tasksOfOtherAgencies() <= 1, "d'autres taches existent dans la base : statistiques non maitrisables");
        List<Integer> returned = new ArrayList<>();

        for (int round = 0; round < ROUNDS; round++) {
            // File vide et statistiques a jour (0 ligne), puis une rafale de taches pretes : le cas de production
            owner("DELETE FROM background_task WHERE agency_id = ?");
            owner("ANALYZE background_task");
            enqueue(READY);

            returned.add(claimer.claim(LIMIT, now, now.plus(Duration.ofMinutes(5)), "worker-probe").size());
        }

        assertThat(returned).as("lignes rendues par appel, p_limit = %d, %d taches pretes, %d tours", LIMIT, READY,
                ROUNDS).containsOnly(LIMIT);
    }

    @Test
    void aClaimNeverReturnsMoreThanTheLimitEvenWithTheWorstJoinStrategy() throws SQLException {
        enqueue(READY);

        int returned;
        try (Connection connection = dataSource.getConnection()) {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                // Plans en cache de cette connexion oublies, puis la jointure la plus defavorable : table cible en externe,
                // sous-requete rejouee pour chaque ligne (celle qui rendait 5 taches pour p_limit = 2 en V13)
                statement.execute("DISCARD PLANS");
                for (String setting : new String[] {"enable_hashjoin", "enable_mergejoin", "enable_material",
                        "enable_memoize", "enable_hashagg", "enable_sort"}) {
                    statement.execute("SET LOCAL " + setting + " = off");
                }
                try (ResultSet rows = statement.executeQuery("""
                        SELECT task_id FROM claim_background_tasks(now() + interval '1 minute',
                                                                    now() + interval '6 minutes', 'worker-probe', %d)
                        """.formatted(LIMIT))) {
                    int count = 0;
                    while (rows.next()) {
                        count++;
                    }
                    returned = count;
                }
            } finally {
                connection.rollback();                                          // les taches restent PENDING
            }
        }

        assertThat(returned).isEqualTo(LIMIT);
    }

    @Test
    void parallelClaimsEachReturnAtMostTheLimitAndNeverTheSameTaskTwice() throws Exception {
        int tasks = 200;
        owner("ANALYZE background_task");                                       // statistiques a 0 ligne : defavorable
        enqueue(tasks);
        ConcurrentLinkedQueue<UUID> claimedIds = new ConcurrentLinkedQueue<>();
        ConcurrentLinkedQueue<Integer> sizes = new ConcurrentLinkedQueue<>();

        ExecutorService pool = Executors.newFixedThreadPool(4);
        try {
            List<Callable<Void>> workers = new ArrayList<>();
            for (int worker = 0; worker < 4; worker++) {
                String name = "worker-probe-" + worker;
                workers.add(() -> {
                    for (int call = 0; call < 40; call++) {
                        List<ClaimedTask> claimed = claimer.claim(LIMIT, now, now.plus(Duration.ofMinutes(5)), name);
                        sizes.add(claimed.size());
                        claimed.forEach(task -> claimedIds.add(task.id()));
                    }
                    return null;
                });
            }
            for (Future<Void> done : pool.invokeAll(workers)) {
                done.get();
            }
        } finally {
            pool.shutdownNow();
        }
        // Ce qui reste (des taches verrouillees par un appel voisin ont pu etre sautees) est pris en serie
        while (true) {
            List<ClaimedTask> rest = claimer.claim(LIMIT, now, now.plus(Duration.ofMinutes(5)), "worker-probe-end");
            if (rest.isEmpty()) {
                break;
            }
            sizes.add(rest.size());
            rest.forEach(task -> claimedIds.add(task.id()));
        }

        assertThat(sizes).as("lignes rendues par appel").allSatisfy(size -> assertThat(size).isLessThanOrEqualTo(LIMIT));
        Set<UUID> distinct = new HashSet<>(claimedIds);
        assertThat(claimedIds).as("une tache n'est jamais prise deux fois").hasSameSizeAs(distinct);
        assertThat(distinct).as("toutes les taches sont prises, une seule fois").hasSize(tasks);
    }

    // ---- aides

    private void enqueue(int count) {
        TenantContext.runAsAgency(agency, () -> transaction.executeWithoutResult(status -> {
            for (int i = 0; i < count; i++) {
                queue.enqueue(TYPE, Map.of("n", i));
            }
        }));
    }

    /** Instruction de maintenance (suppression des taches de ce test, ANALYZE) avec le compte proprietaire. */
    private void owner(String sql) throws SQLException {
        try (Connection connection = dataSource.getConnection()) {
            if (sql.contains("?")) {
                try (PreparedStatement statement = connection.prepareStatement(sql)) {
                    statement.setObject(1, agency.value());
                    statement.executeUpdate();
                }
            } else {
                try (Statement statement = connection.createStatement()) {
                    statement.execute(sql);
                }
            }
        }
    }

    private long tasksOfOtherAgencies() throws SQLException {
        try (Connection connection = dataSource.getConnection();
                PreparedStatement statement = connection.prepareStatement(
                        "SELECT count(*) FROM background_task WHERE agency_id <> ?")) {
            statement.setObject(1, agency.value());
            try (ResultSet result = statement.executeQuery()) {
                result.next();
                return result.getLong(1);
            }
        }
    }
}
