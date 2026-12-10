package ma.agencysuite.files.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.files.FilesApi.expectProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.UUID;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.iam.AuditTestData;
import ma.agencysuite.iam.IamTestData;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Telechargement (etape 6, lot 2a) : seulement un fichier {@code CLEAN}, contenu identique octet pour octet, en-tetes
 * de securite, audit sans le nom. La coupure de connexion sur un contenu altere (vrai serveur HTTP) est dans
 * {@code FilesOverHttpTest}.
 */
@FilesTest
class FileDownloadApiTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private IamTestData iam;
    @Autowired
    private AuditTestData audit;
    @Autowired
    private TaskRunnerAccess runner;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyId;
    private UUID folder;

    @BeforeEach
    void createAgencyAndFolder() throws Exception {
        FakeClamd.clean();
        api = new FilesApi(mvc);
        agencyId = data.createAgency("fdl-" + suffix);
        data.subscribe(agencyId, "STARTER");
        UUID customer = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Telechargement"));
        folder = api.folderId(agency(agencyId), "customer", customer, "MISC");
    }

    @AfterEach
    void cleanUp() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    private UUID cleanFile(String name, byte[] content) throws Exception {
        UUID id = api.uploadOk(agency(agencyId), folder, name, content);
        runner.runNow(100);
        assertThat(api.statusOf(agency(agencyId), id)).isEqualTo("CLEAN");
        return id;
    }

    @Test
    void aCleanFileIsDownloadedByteForByteWithTheSecurityHeaders() throws Exception {
        byte[] original = FileSamples.pdf(3 * 1024 * 1024 + 123);
        UUID id = cleanFile("rapport annuel.pdf", original);

        api.content(agency(agencyId), id)
                .andExpect(status().isOk())
                .andExpect(content().bytes(original))
                .andExpect(header().string("Content-Type", "application/pdf"))
                .andExpect(header().string("Content-Length", String.valueOf(original.length)))
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"rapport annuel.pdf\"; filename*=UTF-8''rapport%20annuel.pdf"))
                .andExpect(header().string("X-Content-Type-Options", "nosniff"))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Security-Policy", "sandbox"));
    }

    @Test
    void aSmallFileSmallerThanTheFirstChunkIsDownloadedToo() throws Exception {
        byte[] original = FileSamples.text();
        UUID id = cleanFile("note.txt", original);

        api.content(agency(agencyId), id).andExpect(status().isOk()).andExpect(content().bytes(original))
                .andExpect(header().string("Content-Type", "text/plain"));
    }

    @Test
    void anArabicNameIsEncodedInTheDispositionHeader() throws Exception {
        UUID id = cleanFile("جواز.pdf", FileSamples.pdf());

        api.content(agency(agencyId), id).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"____.pdf\"; filename*=UTF-8''%D8%AC%D9%88%D8%A7%D8%B2.pdf"));
    }

    @Test
    void aNameWithQuotesCannotBreakTheDispositionHeader() throws Exception {
        UUID id = cleanFile("a\"b.pdf", FileSamples.pdf());

        api.content(agency(agencyId), id).andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition",
                        "attachment; filename=\"a_b.pdf\"; filename*=UTF-8''a%22b.pdf"));
    }

    @Test
    void theContentTypeIsTheDetectedTypeOfTheContent() throws Exception {
        UUID docx = cleanFile("lettre.docx", FileSamples.docx());
        UUID xlsx = cleanFile("tableau.xlsx", FileSamples.xlsx());

        api.content(agency(agencyId), docx).andExpect(header().string("Content-Type",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document"));
        api.content(agency(agencyId), xlsx).andExpect(header().string("Content-Type",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
    }

    @Test
    void aFileStillPendingIsNeverDownloadable() throws Exception {
        UUID id = api.uploadOk(agency(agencyId), folder, "attente.pdf", FileSamples.pdf());

        expectProblem(api.content(agency(agencyId), id), 409, "file-quarantined");
    }

    @Test
    void anUnknownFileGives404() throws Exception {
        expectProblem(api.content(agency(agencyId), UUID.randomUUID()), 404, "not-found");
    }

    @Test
    void everyDownloadIsAuditedWithTheFileIdAndWithoutItsName() throws Exception {
        UUID id = cleanFile("confidentiel-voyageur.pdf", FileSamples.pdf());
        api.content(agency(agencyId), id).andExpect(status().isOk());
        api.content(agency(agencyId), id).andExpect(status().isOk());

        List<AuditTestData.Row> downloads = audit.entries(agencyId).stream()
                .filter(row -> row.action().equals("FILE_DOWNLOADED")).toList();
        assertThat(downloads).hasSize(2);
        for (AuditTestData.Row row : downloads) {
            assertThat(row.entityType()).isEqualTo("FILE");
            assertThat(row.entityId()).isEqualTo(id.toString());
            assertThat(row.actorType()).isEqualTo("AGENCY_USER");
            assertThat(row.actorId()).isEqualTo(iam.userId(agencyId, ma.agencysuite.TestTokens.managerSub(agencyId)));
            assertThat(row.details()).isEqualTo("{}");
        }
    }

    @Test
    void aRefusedDownloadIsNotAudited() throws Exception {
        UUID id = api.uploadOk(agency(agencyId), folder, "attente.pdf", FileSamples.pdf());
        api.content(agency(agencyId), id).andExpect(status().isConflict());

        assertThat(audit.entries(agencyId).stream().filter(row -> row.action().equals("FILE_DOWNLOADED"))).isEmpty();
    }
}
