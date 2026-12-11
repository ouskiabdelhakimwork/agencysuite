package ma.agencysuite.files.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.files.FilesApi.expectProblem;
import static ma.agencysuite.files.FilesApi.sha256;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FakeClamd;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.platform.PlatformTestData;
import ma.agencysuite.shared.tasks.TaskRunnerAccess;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Depot, analyse et telechargement des <b>vrais</b> fichiers Office de {@code src/test/resources/office/} (voir
 * {@code OoxmlRealFilesTest}) : acceptes sous leur extension, refuses sous une autre, rendus identiques octet pour octet.
 */
@FilesTest
class RealOfficeFilesUploadTest {

    private static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private TaskRunnerAccess runner;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyId;
    private UUID folder;

    @BeforeEach
    void createAgency() throws Exception {
        FakeClamd.clean();
        api = new FilesApi(mvc);
        agencyId = data.createAgency("freal-" + suffix);
        data.subscribe(agencyId, "STARTER");
        UUID customer = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Office " + suffix));
        folder = api.folderId(agency(agencyId), "customer", customer, "MISC");
    }

    @AfterEach
    void cleanUp() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream in = RealOfficeFilesUploadTest.class.getResourceAsStream("/office/" + name)) {
            return in.readAllBytes();
        }
    }

    @Test
    void theRealWordAndExcelFilesAreAcceptedScannedAndDownloadedIdentical() throws Exception {
        byte[] word = resource("test-word.docx");
        byte[] excel = resource("test-excel.xlsx");

        UUID wordId = api.uploadOk(agency(agencyId), folder, "test-word.docx", word);
        UUID excelId = api.uploadOk(agency(agencyId), folder, "test-excel.xlsx", excel);
        runner.runNow(100);

        api.get(agency(agencyId), wordId).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CLEAN"))
                .andExpect(jsonPath("$.contentType").value(DOCX))
                .andExpect(jsonPath("$.sha256").value(sha256(word)));
        api.get(agency(agencyId), excelId).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("CLEAN"))
                .andExpect(jsonPath("$.contentType").value(XLSX))
                .andExpect(jsonPath("$.sha256").value(sha256(excel)));
        assertThat(api.content(agency(agencyId), wordId).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsByteArray()).isEqualTo(word);
        assertThat(api.content(agency(agencyId), excelId).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsByteArray()).isEqualTo(excel);
    }

    @Test
    void aRealOfficeFileUnderAnotherExtensionIsRefused() throws Exception {
        expectProblem(api.upload(agency(agencyId), folder, "test-word.xlsx", resource("test-word.docx")), 415,
                "file-type-rejected").andExpect(jsonPath("$.reason").value("EXTENSION_MISMATCH"));
        expectProblem(api.upload(agency(agencyId), folder, "test-excel.docx", resource("test-excel.xlsx")), 415,
                "file-type-rejected").andExpect(jsonPath("$.reason").value("EXTENSION_MISMATCH"));
    }
}
