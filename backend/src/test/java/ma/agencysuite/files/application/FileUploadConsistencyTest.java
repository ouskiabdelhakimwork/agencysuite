package ma.agencysuite.files.application;

import static ma.agencysuite.TestTokens.agency;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.verify;

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.util.EnumSet;
import java.util.UUID;
import ma.agencysuite.TestTokens;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.files.application.FilesException.TooLarge;
import ma.agencysuite.files.domain.FileStatus;
import ma.agencysuite.files.domain.StoredFile;
import ma.agencysuite.iam.IamTestData;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.security.Actor;
import ma.agencysuite.shared.security.ActorContext;
import ma.agencysuite.shared.security.CurrentUser;
import ma.agencysuite.shared.security.PermissionCode;
import ma.agencysuite.shared.security.UserContext;
import ma.agencysuite.shared.storage.StorageException;
import ma.agencysuite.shared.tasks.TaskQueue;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Coherence du depot : jamais d'objet sans fiche ni de fiche sans objet, jamais d'espace reserve a vide.
 * <ul>
 *   <li>echec du stockage (apres la reservation) : fiche supprimee, reservation liberee ;</li>
 *   <li>echec de la base apres l'envoi (transaction 3) : objet supprime, fiche supprimee, reservation liberee ;</li>
 *   <li>nettoyage impossible (stockage encore en panne) : la fiche {@code UPLOADING} reste, avec sa reservation, pour la
 *       tache de nettoyage periodique du lot 2b ; aucun objet sans fiche ;</li>
 *   <li>taille annoncee fausse (trop courte ou trop longue) : coupure, rien n'est conserve.</li>
 * </ul>
 */
@FilesTest
class FileUploadConsistencyTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private FilesTestData filesData;
    @Autowired
    private IamTestData iam;
    @Autowired
    private FileUploads uploads;
    @Autowired
    private TransactionTemplate transaction;
    @MockitoSpyBean
    private EncryptedObjectStore store;
    @MockitoSpyBean
    private TaskQueue queue;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyId;
    private UUID folder;

    @BeforeEach
    void createAgency() throws Exception {
        api = new FilesApi(mvc);
        agencyId = data.createAgency("fcons-" + suffix);
        data.subscribe(agencyId, "STARTER");
        UUID customer = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Coherence " + suffix));
        folder = api.folderId(agency(agencyId), "customer", customer, "MISC");
    }

    @AfterEach
    void cleanUp() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    /**
     * Fait echouer l'enregistrement de la tache d'analyse (donc la transaction 3 du depot, apres l'envoi). La methode de la
     * file exige une transaction (MANDATORY) meme pendant la declaration du comportement du faux : elle se fait dans
     * une transaction.
     */
    private void failTheScanTaskRegistration() {
        transaction.executeWithoutResult(status ->
                doThrow(new IllegalStateException("base en panne")).when(queue).enqueue(anyString(), anyMap(), anyInt()));
    }

    private boolean objectExists(String key) {
        return TenantContext.callAsAgency(new AgencyId(agencyId), () -> store.exists(key));
    }

    @Test
    void aStorageFailureRemovesTheRowAndFreesTheReservation() {
        doThrow(new StorageException("stockage en panne")).when(store).put(anyString(), any(InputStream.class),
                anyLong());

        assertThatThrownBy(() -> api.upload(agency(agencyId), folder, "panne.pdf", FileSamples.pdf(4000)))
                .hasRootCauseInstanceOf(StorageException.class);

        assertThat(filesData.countFiles(agencyId)).isZero();
        assertThat(filesData.usedBytes(agencyId)).isZero();
    }

    @Test
    void aDatabaseFailureAfterTheSendRemovesTheObjectTheRowAndTheReservation() {
        failTheScanTaskRegistration();

        assertThatThrownBy(() -> api.upload(agency(agencyId), folder, "base.pdf", FileSamples.pdf(4000)))
                .hasRootCauseInstanceOf(IllegalStateException.class);

        ArgumentCaptor<String> key = ArgumentCaptor.forClass(String.class);
        verify(store).put(key.capture(), any(InputStream.class), anyLong());
        assertThat(objectExists(key.getValue())).as("l'objet envoye a ete supprime").isFalse();
        assertThat(filesData.countFiles(agencyId)).isZero();
        assertThat(filesData.usedBytes(agencyId)).isZero();
    }

    @Test
    void ifTheCleanUpCannotRunTheUploadingRowAndItsReservationAreKeptForThePeriodicCleaner() {
        failTheScanTaskRegistration();
        doThrow(new StorageException("suppression impossible")).when(store).delete(anyString());

        assertThatThrownBy(() -> api.upload(agency(agencyId), folder, "reste.pdf", FileSamples.pdf(4000)))
                .hasRootCauseInstanceOf(IllegalStateException.class);

        // Aucun objet sans fiche : la fiche UPLOADING existe encore, et son espace reste reserve
        assertThat(filesData.countFilesWithStatus(agencyId, "UPLOADING")).isEqualTo(1);
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(4000);
    }

    // ---- taille annoncee fausse : le service est appele directement (MockMvc impose Content-Length = taille reelle ;
    // le meme scenario avec un vrai serveur HTTP est dans FilesOverHttpTest)

    private StoredFile uploadAsManager(String name, long declaredLength, byte[] body) {
        UUID userId = iam.userId(agencyId, TestTokens.managerSub(agencyId));
        return TenantContext.callAsAgency(new AgencyId(agencyId), () -> ActorContext.callAs(Actor.agencyUser(userId),
                () -> UserContext.callAs(new CurrentUser(userId, EnumSet.allOf(PermissionCode.class)),
                        () -> uploads.upload(folder, FilesApi.encodeName(name), declaredLength,
                                new ByteArrayInputStream(body)))));
    }

    @Test
    void aBodyLongerThanAnnouncedBeyondTheDetectionPartIsCutWith413AndKeepsNothing() {
        byte[] body = FileSamples.pdf(100 * 1024);

        assertThatThrownBy(() -> uploadAsManager("long.pdf", 80 * 1024, body)).isInstanceOf(TooLarge.class);

        assertThat(filesData.countFiles(agencyId)).isZero();
        assertThat(filesData.usedBytes(agencyId)).isZero();
    }

    @Test
    void aBodyLongerThanAnnouncedWithinTheDetectionPartIsCutBeforeAnythingIsReserved() {
        byte[] body = FileSamples.pdf(3000);

        assertThatThrownBy(() -> uploadAsManager("mentir.pdf", 1000, body)).isInstanceOf(TooLarge.class);

        assertThat(filesData.countFiles(agencyId)).isZero();
        assertThat(filesData.usedBytes(agencyId)).isZero();
    }

    @Test
    void aBodyShorterThanAnnouncedFailsAndKeepsNothing() {
        byte[] body = FileSamples.pdf(5000);

        assertThatThrownBy(() -> uploadAsManager("court.pdf", 9000, body)).isNotInstanceOf(FilesException.class);

        assertThat(filesData.countFiles(agencyId)).isZero();
        assertThat(filesData.usedBytes(agencyId)).isZero();
    }

    @Test
    void anExactBodyThroughTheServiceIsAccepted() {
        byte[] body = FileSamples.pdf(5000);

        StoredFile file = uploadAsManager("exact.pdf", 5000, body);

        assertThat(file.getStatus()).isEqualTo(FileStatus.PENDING);
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(5000);
    }
}
