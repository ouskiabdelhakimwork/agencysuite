package ma.agencysuite.files.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.files.FilesApi.expectProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.files.application.TestStorageQuota;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tenant.AgencyId;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Quota de stockage : refus a l'atteinte du quota du palier (413 {@code storage-quota-exceeded}), limite exacte
 * acceptee, espace libere par un depot qui echoue, et deux depots simultanes qui ne depassent jamais le quota
 * ensemble (reservation sous verrou de ligne).
 */
@FilesTest
class FileQuotaTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private FilesTestData filesData;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyId;
    private UUID folder;

    @BeforeEach
    void createAgency() throws Exception {
        api = new FilesApi(mvc);
        agencyId = data.createAgency("fq-" + suffix);
        data.subscribe(agencyId, "STARTER");
        UUID customer = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Quota " + suffix));
        folder = api.folderId(agency(agencyId), "customer", customer, "MISC");
    }

    @AfterEach
    void cleanUp() {
        TestStorageQuota.clear(new AgencyId(agencyId));
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void anAgencyWithoutAnActiveSubscriptionCannotUploadAnything() throws Exception {
        UUID noPlan = data.createAgency("fq-noplan-" + suffix);
        UUID customer = new CrmApi(mvc).createOk(agency(noPlan), CrmApi.individual("Client Sans Palier"));
        UUID misc = api.folderId(agency(noPlan), "customer", customer, "MISC");

        expectProblem(api.upload(agency(noPlan), misc, "a.pdf", FileSamples.pdf()), 413, "storage-quota-exceeded");
        assertThat(filesData.countFiles(noPlan)).isZero();
    }

    @Test
    void aFileThatFillsTheQuotaExactlyIsAcceptedAndOneByteMoreIsRefused() throws Exception {
        TestStorageQuota.set(new AgencyId(agencyId), 1000);

        api.upload(agency(agencyId), folder, "plein.pdf", FileSamples.pdf(1000)).andExpect(status().isCreated());
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(1000);
        expectProblem(api.upload(agency(agencyId), folder, "un-de-trop.pdf", FileSamples.pdf(1001)), 413,
                "storage-quota-exceeded");
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(1000);
        assertThat(filesData.countFiles(agencyId)).isEqualTo(1);
    }

    @Test
    void thePlacedFilesCountTowardsTheQuotaUntilTheyAreFreed() throws Exception {
        TestStorageQuota.set(new AgencyId(agencyId), 1000);
        api.uploadOk(agency(agencyId), folder, "a.pdf", FileSamples.pdf(600));

        expectProblem(api.upload(agency(agencyId), folder, "b.pdf", FileSamples.pdf(600)), 413,
                "storage-quota-exceeded");
        api.upload(agency(agencyId), folder, "c.pdf", FileSamples.pdf(400)).andExpect(status().isCreated());
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(1000);
    }

    @Test
    void aRefusedTypeDoesNotConsumeAnySpace() throws Exception {
        TestStorageQuota.set(new AgencyId(agencyId), 1000);

        expectProblem(api.upload(agency(agencyId), folder, "x.svg", FileSamples.svg()), 415, "file-type-rejected");

        assertThat(filesData.usedBytes(agencyId)).isZero();
    }

    @Test
    void eachAgencyHasItsOwnCounter() throws Exception {
        TestStorageQuota.set(new AgencyId(agencyId), 1000);
        api.uploadOk(agency(agencyId), folder, "a.pdf", FileSamples.pdf(900));
        UUID other = data.createAgency("fq-other-" + suffix);
        data.subscribe(other, "STARTER");
        UUID customer = new CrmApi(mvc).createOk(agency(other), CrmApi.individual("Autre Client"));
        UUID otherFolder = api.folderId(agency(other), "customer", customer, "MISC");

        api.upload(agency(other), otherFolder, "b.pdf", FileSamples.pdf(5000)).andExpect(status().isCreated());

        assertThat(filesData.usedBytes(agencyId)).isEqualTo(900);
        assertThat(filesData.usedBytes(other)).isEqualTo(5000);
    }

    /**
     * Huit depots simultanes de 300 octets avec un quota de 1000 : trois exactement passent (900 octets), les cinq
     * autres sont refuses, et le compteur vaut 900. Sans verrou de ligne, plusieurs lecteurs verraient « 0 utilise » en
     * meme temps et le quota serait depasse.
     */
    @Test
    void concurrentUploadsNeverExceedTheQuotaTogether() throws Exception {
        TestStorageQuota.set(new AgencyId(agencyId), 1000);
        int threads = 8;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            String name = "simultane-" + i + ".pdf";
            results.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return api.upload(agency(agencyId), folder, name, FileSamples.pdf(300)).andReturn().getResponse()
                        .getStatus();
            }));
        }
        ready.await();
        go.countDown();
        int created = 0;
        int refused = 0;
        for (Future<Integer> result : results) {
            int httpStatus = result.get(60, TimeUnit.SECONDS);
            if (httpStatus == 201) {
                created++;
            } else if (httpStatus == 413) {
                refused++;
            }
        }
        pool.shutdownNow();

        assertThat(created).isEqualTo(3);
        assertThat(refused).isEqualTo(5);
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(900);
        assertThat(filesData.countFiles(agencyId)).isEqualTo(3);
    }

    /** Premier depot de l'agence en parallele : la creation du compteur ne doit pas faire echouer un depot. */
    @Test
    void concurrentFirstUploadsOfANewAgencyAllSucceedWhenTheQuotaAllowsIt() throws Exception {
        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> results = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            String name = "premier-" + i + ".pdf";
            results.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return api.upload(agency(agencyId), folder, name, FileSamples.pdf(200)).andReturn().getResponse()
                        .getStatus();
            }));
        }
        ready.await();
        go.countDown();
        for (Future<Integer> result : results) {
            assertThat(result.get(60, TimeUnit.SECONDS)).isEqualTo(201);
        }
        pool.shutdownNow();

        assertThat(filesData.usedBytes(agencyId)).isEqualTo(6 * 200);
    }
}
