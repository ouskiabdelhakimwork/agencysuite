package ma.agencysuite.files.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.TestTokens.agencyUser;
import static ma.agencysuite.files.FilesApi.expectProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.iam.IamTestData;
import ma.agencysuite.iam.domain.UserStatus;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Droits (etape 6, lot 2a) : tout utilisateur de l'agence depose et telecharge ; les dossiers Identite (sensibles) et
 * leur contenu demandent {@code identity.read} et sont introuvables (404, pas 403) sans elle ; la relance d'une analyse
 * echouee est reservee a l'auteur ou a {@code files.manage} (gerant).
 *
 * <p>Roles : gerant (tout), commercial ({@code identity.read}, pas {@code files.manage}), comptable (ni l'un ni
 * l'autre).
 */
@FilesTest
@TestPropertySource(properties = "agencysuite.files.scan-max-attempts=2")
class FileRightsTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private IamTestData iam;
    @Autowired
    private FilesTestData filesData;
    @Autowired
    private TaskRunnerAccess runner;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyId;
    private UUID customerId;
    private UUID misc;
    private UUID identity;
    private JwtRequestPostProcessor manager;
    private JwtRequestPostProcessor sales;
    private JwtRequestPostProcessor otherSales;
    private JwtRequestPostProcessor accountant;

    @BeforeEach
    void createAgencyUsersAndFolders() throws Exception {
        FakeClamd.clean();
        api = new FilesApi(mvc);
        agencyId = data.createAgency("frights-" + suffix);
        data.subscribe(agencyId, "STARTER");
        manager = agency(agencyId);
        sales = agencyUser(agencyId, iam.createUser(agencyId, UserStatus.ACTIVE, "SALES"));
        otherSales = agencyUser(agencyId, iam.createUser(agencyId, UserStatus.ACTIVE, "SALES"));
        accountant = agencyUser(agencyId, iam.createUser(agencyId, UserStatus.ACTIVE, "ACCOUNTANT"));
        customerId = new CrmApi(mvc).createOk(manager, CrmApi.individual("Client Droits " + suffix));
        misc = api.folderId(manager, "customer", customerId, "MISC");
        identity = api.folderId(manager, "customer", customerId, "IDENTITY");
    }

    @AfterEach
    void cleanUp() {
        FakeClamd.clean();
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- dossiers sensibles

    @Test
    void withoutIdentityReadTheIdentityFolderIsNotListed() throws Exception {
        api.workspace(accountant, "customer", customerId).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[?(@.systemKey=='IDENTITY')]").isEmpty());
        api.workspace(sales, "customer", customerId).andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(4))
                .andExpect(jsonPath("$[?(@.systemKey=='IDENTITY')].sensitive").value(true));
        api.workspace(manager, "customer", customerId).andExpect(jsonPath("$.length()").value(4));
    }

    @Test
    void withoutIdentityReadTheIdentityFolderAndItsContentAreNotFound() throws Exception {
        UUID passport = api.uploadOk(sales, identity, "piece-fictive.pdf", FileSamples.pdf());
        runner.runNow(100);

        expectProblem(api.list(accountant, identity), 404, "not-found");
        expectProblem(api.get(accountant, passport), 404, "not-found");
        expectProblem(api.content(accountant, passport), 404, "not-found");
        expectProblem(api.rescan(accountant, passport), 404, "not-found");
        expectProblem(api.upload(accountant, identity, "autre.pdf", FileSamples.pdf()), 404, "not-found");
        assertThat(filesData.countFiles(agencyId)).isEqualTo(1);
    }

    @Test
    void withIdentityReadTheIdentityFolderIsUsable() throws Exception {
        UUID passport = api.uploadOk(sales, identity, "piece-fictive.pdf", FileSamples.pdf());
        runner.runNow(100);

        api.list(otherSales, identity).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements").value(1));
        api.get(otherSales, passport).andExpect(status().isOk()).andExpect(jsonPath("$.sensitive").value(true));
        api.content(otherSales, passport).andExpect(status().isOk());
        api.content(manager, passport).andExpect(status().isOk());
    }

    @Test
    void theNotFoundOfASensitiveFileLooksLikeTheNotFoundOfAnUnknownOne() throws Exception {
        UUID passport = api.uploadOk(sales, identity, "piece-fictive.pdf", FileSamples.pdf());

        String hidden = api.get(accountant, passport).andReturn().getResponse().getContentAsString();
        String unknown = api.get(accountant, UUID.randomUUID()).andReturn().getResponse().getContentAsString();

        // Seule l'adresse demandee (instance) differe : meme statut, meme type, meme titre, meme detail
        assertThat(withoutInstance(hidden)).isEqualTo(withoutInstance(unknown));
        assertThat(hidden).contains("urn:agencysuite:problem:not-found").doesNotContain("identit");
    }

    private static String withoutInstance(String problemJson) {
        return problemJson.replaceAll("\"instance\":\"[^\"]*\",?", "");
    }

    // ---- depot et telechargement ouverts a tous dans les dossiers ordinaires

    @Test
    void anyUserOfTheAgencyUploadsAndDownloadsInAnOrdinaryFolder() throws Exception {
        UUID byAccountant = api.uploadOk(accountant, misc, "facture.pdf", FileSamples.pdf());
        runner.runNow(100);

        api.content(accountant, byAccountant).andExpect(status().isOk());
        api.content(sales, byAccountant).andExpect(status().isOk());
        api.list(sales, misc).andExpect(jsonPath("$.totalElements").value(1));
        api.get(sales, byAccountant).andExpect(jsonPath("$.createdBy").isNotEmpty());
    }

    @Test
    void aRequestWithoutATokenIsRefused() throws Exception {
        mvc.perform(MockMvcRequestBuilders.get(FilesApi.FILES + "/folders/" + misc + "/files"))
                .andExpect(status().isUnauthorized());
    }

    // ---- relance de l'analyse : auteur ou gerant

    private UUID scanFailedFileBy(JwtRequestPostProcessor author) throws Exception {
        FakeClamd.down();
        UUID id = api.uploadOk(author, misc, "echec.pdf", FileSamples.pdf());
        runner.runNow(100);
        filesData.makeTasksReady(agencyId);
        runner.runNow(100);
        assertThat(api.statusOf(manager, id)).isEqualTo("SCAN_FAILED");
        FakeClamd.clean();
        return id;
    }

    @Test
    void theAuthorMayRescanItsOwnFile() throws Exception {
        UUID id = scanFailedFileBy(sales);

        api.rescan(sales, id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void aManagerMayRescanSomeoneElsesFile() throws Exception {
        UUID id = scanFailedFileBy(sales);

        api.rescan(manager, id).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PENDING"));
    }

    @Test
    void anotherUserWithoutFilesManageMayNotRescan() throws Exception {
        UUID id = scanFailedFileBy(sales);

        expectProblem(api.rescan(otherSales, id), 403, "permission-denied")
                .andExpect(jsonPath("$.permission").value("files.manage"));
        expectProblem(api.rescan(accountant, id), 403, "permission-denied");
        assertThat(api.statusOf(manager, id)).isEqualTo("SCAN_FAILED");
    }
}
