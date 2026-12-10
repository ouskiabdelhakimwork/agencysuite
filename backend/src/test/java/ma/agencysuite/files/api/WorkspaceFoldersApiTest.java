package ma.agencysuite.files.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.files.FilesApi.expectProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.crm.TravelerApi;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.platform.PlatformTestData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Espaces et arborescence type (etape 6, lot 2a) : creee a la premiere ouverture, de facon idempotente ; deux
 * ouvertures simultanees ne creent jamais de doublon ; un espace inconnu ou d'une autre agence est introuvable.
 */
@FilesTest
class WorkspaceFoldersApiTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private FilesTestData filesData;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyId;

    @BeforeEach
    void createAgency() {
        api = new FilesApi(mvc);
        agencyId = data.createAgency("fws-" + suffix);
    }

    @AfterEach
    void cleanUp() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    @Test
    void aCustomerSpaceHasTheFourStandardFoldersInOrderWithOnlyIdentitySensitive() throws Exception {
        UUID customer = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Arbo " + suffix));

        api.workspace(agency(agencyId), "customer", customer).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].systemKey", contains("IDENTITY", "CONTRACTS", "INVOICES", "MISC")))
                .andExpect(jsonPath("$[*].name", contains("IDENTITY", "CONTRACTS", "INVOICES", "MISC")))
                .andExpect(jsonPath("$[*].sensitive", contains(true, false, false, false)))
                .andExpect(jsonPath("$[0].parentId").doesNotExist())
                .andExpect(jsonPath("$[0].id").isNotEmpty())
                .andExpect(jsonPath("$[0].version").value(0));
    }

    @Test
    void aTravelerSpaceHasItsThreeStandardFolders() throws Exception {
        UUID traveler = new TravelerApi(mvc).createOk(agency(agencyId), TravelerApi.traveler("Voyageur", "Arbo"));

        api.workspace(agency(agencyId), "traveler", traveler).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].systemKey", contains("IDENTITY", "VISAS", "MISC")))
                .andExpect(jsonPath("$[*].sensitive", contains(true, false, false)));
    }

    @Test
    void theInternalSpaceHasItsThreeStandardFolders() throws Exception {
        api.internalFolders(agency(agencyId)).andExpect(status().isOk())
                .andExpect(jsonPath("$[*].systemKey", contains("AGENCY", "TEMPLATES", "MISC")))
                .andExpect(jsonPath("$[*].sensitive", contains(false, false, false)));
    }

    @Test
    void openingASpaceTwiceCreatesTheTreeOnlyOnce() throws Exception {
        UUID customer = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Idem " + suffix));

        String first = api.workspace(agency(agencyId), "customer", customer).andReturn().getResponse()
                .getContentAsString();
        String second = api.workspace(agency(agencyId), "customer", customer).andReturn().getResponse()
                .getContentAsString();

        assertThat(second).isEqualTo(first);
        assertThat(filesData.countFolders(agencyId)).isEqualTo(4);
    }

    @Test
    void eachSpaceHasItsOwnFolders() throws Exception {
        UUID one = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Un " + suffix));
        UUID two = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Deux " + suffix));

        List<String> idsOfOne = JsonPath.read(api.workspace(agency(agencyId), "customer", one).andReturn()
                .getResponse().getContentAsString(), "$[*].id");
        List<String> idsOfTwo = JsonPath.read(api.workspace(agency(agencyId), "customer", two).andReturn()
                .getResponse().getContentAsString(), "$[*].id");

        assertThat(Set.copyOf(idsOfOne)).doesNotContainAnyElementsOf(idsOfTwo);
        assertThat(filesData.countFolders(agencyId)).isEqualTo(8);
    }

    /** Dix ouvertures simultanees du meme espace neuf : toutes reussissent, exactement quatre dossiers existent. */
    @Test
    void simultaneousFirstOpeningsOfACustomerSpaceCreateNoDuplicate() throws Exception {
        UUID customer = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Course " + suffix));

        List<Integer> statuses = openConcurrently(10, () -> api.workspace(agency(agencyId), "customer", customer)
                .andReturn().getResponse().getStatus());

        assertThat(statuses).containsOnly(200);
        assertThat(filesData.countFolders(agencyId)).isEqualTo(4);
    }

    @Test
    void simultaneousFirstOpeningsOfTheInternalSpaceCreateNoDuplicate() throws Exception {
        List<Integer> statuses = openConcurrently(10, () -> api.internalFolders(agency(agencyId)).andReturn()
                .getResponse().getStatus());

        assertThat(statuses).containsOnly(200);
        assertThat(filesData.countFolders(agencyId)).isEqualTo(3);
    }

    @Test
    void anUnknownSpaceIsNotFound() throws Exception {
        expectProblem(api.workspace(agency(agencyId), "customer", UUID.randomUUID()), 404, "not-found");
        expectProblem(api.workspace(agency(agencyId), "traveler", UUID.randomUUID()), 404, "not-found");
        expectProblem(api.workspace(agency(agencyId), "supplier", UUID.randomUUID()), 404, "not-found");
        assertThat(filesData.countFolders(agencyId)).isZero();
    }

    @Test
    void aCustomerIdUsedAsATravelerIdIsNotFound() throws Exception {
        UUID customer = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Type " + suffix));

        expectProblem(api.workspace(agency(agencyId), "traveler", customer), 404, "not-found");
    }

    @Test
    void anArchivedCustomersTreeStaysReadable() throws Exception {
        UUID customer = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Archive " + suffix));
        new CrmApi(mvc).archive(agency(agencyId), customer).andExpect(status().isOk());

        api.workspace(agency(agencyId), "customer", customer).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4));
    }

    @Test
    void theInternalSpaceOfOneAgencyIsNotSharedWithAnother() throws Exception {
        UUID other = data.createAgency("fws-other-" + suffix);
        api.internalFolders(agency(agencyId)).andExpect(status().isOk());
        api.internalFolders(agency(other)).andExpect(status().isOk());

        assertThat(filesData.countFolders(agencyId)).isEqualTo(3);
        assertThat(filesData.countFolders(other)).isEqualTo(3);
    }

    private List<Integer> openConcurrently(int threads, java.util.concurrent.Callable<Integer> open)
            throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch go = new CountDownLatch(1);
        List<Future<Integer>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                ready.countDown();
                go.await();
                return open.call();
            }));
        }
        ready.await();
        go.countDown();
        List<Integer> statuses = new ArrayList<>();
        for (Future<Integer> future : futures) {
            statuses.add(future.get(60, TimeUnit.SECONDS));
        }
        pool.shutdownNow();
        return statuses;
    }
}
