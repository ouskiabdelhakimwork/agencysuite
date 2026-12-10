package ma.agencysuite.files.api;

import static ma.agencysuite.TestTokens.agency;
import static ma.agencysuite.files.FilesApi.expectProblem;
import static ma.agencysuite.files.FilesApi.sha256;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import ma.agencysuite.crm.CrmApi;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.FilesTest;
import ma.agencysuite.files.FilesTestData;
import ma.agencysuite.iam.AuditTestData;
import ma.agencysuite.platform.PlatformTestData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * Depot d'un fichier (etape 6, lot 2a) : types acceptes et refuses (detectes sur le contenu), noms, taille annoncee,
 * contenu de la fiche, audit, tache d'analyse. Quota et concurrence : {@code FileQuotaTest}.
 */
@FilesTest
class FileUploadApiTest {

    @Autowired
    private MockMvc mvc;
    @Autowired
    private PlatformTestData data;
    @Autowired
    private FilesTestData filesData;
    @Autowired
    private AuditTestData audit;

    private final String suffix = PlatformTestData.randomSuffix();
    private FilesApi api;
    private UUID agencyId;
    private UUID customerId;
    private UUID miscFolder;
    private UUID identityFolder;

    @BeforeEach
    void createAgencyCustomerAndFolders() throws Exception {
        api = new FilesApi(mvc);
        agencyId = data.createAgency("fup-" + suffix);
        data.subscribe(agencyId, "STARTER");
        customerId = new CrmApi(mvc).createOk(agency(agencyId), CrmApi.individual("Client Depot " + suffix));
        miscFolder = api.folderId(agency(agencyId), "customer", customerId, "MISC");
        identityFolder = api.folderId(agency(agencyId), "customer", customerId, "IDENTITY");
    }

    @AfterEach
    void cleanUp() {
        data.deleteAgenciesWithSuffix(suffix);
    }

    // ---- types acceptes

    static Stream<Arguments> acceptedFiles() {
        return Stream.of(
                Arguments.of("rapport.pdf", FileSamples.pdf(), "application/pdf"),
                Arguments.of("photo.jpg", FileSamples.jpeg(), "image/jpeg"),
                Arguments.of("photo.JPEG", FileSamples.jpeg(), "image/jpeg"),
                Arguments.of("scan.png", FileSamples.png(), "image/png"),
                Arguments.of("image.heic", FileSamples.heic(), "image/heic"),
                Arguments.of("image.heif", FileSamples.heif(), "image/heif"),
                Arguments.of("image-ios.heic", FileSamples.heif(), "image/heif"),
                Arguments.of("lettre.docx", FileSamples.docx(), "application/vnd.openxmlformats-officedocument."
                        + "wordprocessingml.document"),
                Arguments.of("tableau.xlsx", FileSamples.xlsx(), "application/vnd.openxmlformats-officedocument."
                        + "spreadsheetml.sheet"),
                Arguments.of("liste.csv", FileSamples.csv(), "text/plain"),
                Arguments.of("note.txt", FileSamples.text(), "text/plain"),
                Arguments.of("export.txt", FileSamples.csv(), "text/plain"));
    }

    @ParameterizedTest(name = "{0} est accepte comme {2}")
    @MethodSource("acceptedFiles")
    void aFileOfAnAcceptedTypeIsStoredInQuarantineWithItsDetectedType(String name, byte[] content,
            String expectedType) throws Exception {
        api.upload(agency(agencyId), miscFolder, name, content)
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.id").isNotEmpty())
                .andExpect(jsonPath("$.name").value(name))
                .andExpect(jsonPath("$.contentType").value(expectedType))
                .andExpect(jsonPath("$.size").value(content.length))
                .andExpect(jsonPath("$.sha256").value(sha256(content)))
                .andExpect(jsonPath("$.status").value("PENDING"))
                .andExpect(jsonPath("$.scanSignature").doesNotExist())
                .andExpect(jsonPath("$.scannedAt").doesNotExist())
                .andExpect(jsonPath("$.folderId").value(miscFolder.toString()))
                .andExpect(jsonPath("$.sensitive").value(false))
                .andExpect(jsonPath("$.storageKey").doesNotExist());
    }

    @Test
    void anUploadCreatesThePendingScanTaskAuditsWithoutTheNameAndCountsTheUsedSpace() throws Exception {
        byte[] content = FileSamples.pdf(3000);
        UUID id = api.uploadOk(agency(agencyId), miscFolder, "secret-nom-du-client.pdf", content);

        // Une tache FILE_SCAN avec 10 tentatives (propre a ce type de tache), en attente
        List<FilesTestData.TaskRow> tasks = filesData.scanTasks(id);
        assertThat(tasks).hasSize(1);
        assertThat(tasks.get(0).status()).isEqualTo("PENDING");
        assertThat(tasks.get(0).maxAttempts()).isEqualTo(10);
        assertThat(tasks.get(0).attempts()).isZero();
        // Espace reserve
        assertThat(filesData.usedBytes(agencyId)).isEqualTo(3000);
        // Audit : codes seulement, jamais le nom
        List<AuditTestData.Row> uploaded = audit.entries(agencyId).stream()
                .filter(row -> row.action().equals("FILE_UPLOADED")).toList();
        assertThat(uploaded).hasSize(1);
        AuditTestData.Row row = uploaded.get(0);
        assertThat(row.entityType()).isEqualTo("FILE");
        assertThat(row.entityId()).isEqualTo(id.toString());
        assertThat(row.actorType()).isEqualTo("AGENCY_USER");
        assertThat(row.details()).contains("CUSTOMER", "application/pdf").doesNotContain("secret", "client");
    }

    @Test
    void anUploadInASensitiveFolderMakesTheFileSensitive() throws Exception {
        api.upload(agency(agencyId), identityFolder, "passeport-fictif.pdf", FileSamples.pdf())
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.sensitive").value(true));
    }

    @Test
    void aTravelerAndTheInternalSpaceAlsoAcceptFiles() throws Exception {
        UUID traveler = new ma.agencysuite.crm.TravelerApi(mvc).createOk(agency(agencyId),
                ma.agencysuite.crm.TravelerApi.traveler("Voyageur", "Test"));
        UUID visas = api.folderId(agency(agencyId), "traveler", traveler, "VISAS");
        UUID templates = api.internalFolderId(agency(agencyId), "TEMPLATES");

        api.upload(agency(agencyId), visas, "visa.pdf", FileSamples.pdf()).andExpect(status().isCreated());
        api.upload(agency(agencyId), templates, "modele.docx", FileSamples.docx()).andExpect(status().isCreated());
    }

    // ---- types refuses (detectes sur le contenu)

    static Stream<Arguments> rejectedFiles() {
        return Stream.of(
                // faux PDF : du HTML renomme
                Arguments.of("faux.pdf", FileSamples.html(), "NOT_ALLOWED"),
                Arguments.of("page.html", FileSamples.html(), "NOT_ALLOWED"),
                Arguments.of("logo.svg", FileSamples.svg(), "NOT_ALLOWED"),
                Arguments.of("image.png", FileSamples.svg(), "NOT_ALLOWED"),
                // macros
                Arguments.of("macro.docm", FileSamples.docm(), "MACROS"),
                Arguments.of("macro.xlsm", FileSamples.xlsm(), "MACROS"),
                Arguments.of("deguise.docx", FileSamples.docm(), "MACROS"),
                Arguments.of("deguise.xlsx", FileSamples.xlsm(), "MACROS"),
                Arguments.of("vba.docx", FileSamples.docxDeclaringVba(), "MACROS"),
                // executables renommes
                Arguments.of("photo.jpg", FileSamples.exe(), "NOT_ALLOWED"),
                Arguments.of("programme.exe", FileSamples.exe(), "NOT_ALLOWED"),
                Arguments.of("document.pdf", FileSamples.elf(), "NOT_ALLOWED"),
                // archives, anciens formats, autres documents Office
                Arguments.of("archive.zip", FileSamples.plainZip(), "NOT_ALLOWED"),
                Arguments.of("deguise.docx", FileSamples.plainZip(), "NOT_ALLOWED"),
                Arguments.of("ancien.doc", FileSamples.oleDocument(), "NOT_ALLOWED"),
                Arguments.of("ancien.xls", FileSamples.oleDocument(), "NOT_ALLOWED"),
                Arguments.of("presentation.pptx", FileSamples.pptx(), "NOT_ALLOWED"),
                // extension qui ne correspond pas au contenu
                Arguments.of("photo.png", FileSamples.jpeg(), "EXTENSION_MISMATCH"),
                Arguments.of("rapport.docx", FileSamples.pdf(), "EXTENSION_MISMATCH"),
                Arguments.of("tableau.docx", FileSamples.xlsx(), "EXTENSION_MISMATCH"),
                Arguments.of("lettre.xlsx", FileSamples.docx(), "EXTENSION_MISMATCH"),
                Arguments.of("LISEZMOI", FileSamples.text(), "EXTENSION_MISMATCH"),
                Arguments.of("note.", FileSamples.text(), "EXTENSION_MISMATCH"),
                Arguments.of("script.sh", FileSamples.text(), "EXTENSION_MISMATCH"));
    }

    @ParameterizedTest(name = "{0} est refuse ({2})")
    @MethodSource("rejectedFiles")
    void aFileOfARejectedTypeIsRefusedAndNothingIsStored(String name, byte[] content, String reason)
            throws Exception {
        expectProblem(api.upload(agency(agencyId), miscFolder, name, content), 415, "file-type-rejected")
                .andExpect(jsonPath("$.reason").value(reason));

        assertThat(filesData.countFiles(agencyId)).isZero();
        assertThat(filesData.usedBytes(agencyId)).isZero();
    }

    @Test
    void anEmptyFileIsRefused() throws Exception {
        expectProblem(api.upload(agency(agencyId), miscFolder, "vide.pdf", new byte[0]), 415, "file-type-rejected");
    }

    @Test
    void theRejectionDoesNotEchoTheNameOrTheType() throws Exception {
        String body = api.upload(agency(agencyId), miscFolder, "nom-secret-de-passager.svg", FileSamples.svg())
                .andExpect(status().isUnsupportedMediaType()).andReturn().getResponse().getContentAsString();

        assertThat(body).doesNotContain("nom-secret", "passager", "svg+xml");
    }

    // ---- noms

    @Test
    void aNameWithAnotherNormalizationFormIsStoredInNfc() throws Exception {
        String decomposed = "résumé.pdf";
        UUID id = api.uploadOk(agency(agencyId), miscFolder, decomposed, FileSamples.pdf());

        api.get(agency(agencyId), id).andExpect(jsonPath("$.name").value("résumé.pdf"));
    }

    @Test
    void anArabicNameRoundTrips() throws Exception {
        String name = "جواز-سفر.pdf";
        UUID id = api.uploadOk(agency(agencyId), miscFolder, name, FileSamples.pdf());

        api.get(agency(agencyId), id).andExpect(jsonPath("$.name").value(name));
    }

    static Stream<String> invalidNames() {
        return Stream.of("", "a/b.pdf", "a\\b.pdf", "controle\u0007.pdf", "ligne\nbis.pdf", "nul\u0000.pdf",
                "bidi‮fdp.exe.pdf", "x".repeat(252) + ".pdf", "   ");
    }

    @ParameterizedTest
    @MethodSource("invalidNames")
    void anInvalidNameIsRefused(String name) throws Exception {
        expectProblem(api.upload(agency(agencyId), miscFolder, name, FileSamples.pdf()), 400, "invalid-file-name");

        assertThat(filesData.countFiles(agencyId)).isZero();
    }

    @Test
    void aNameOfExactlyTheMaximumLengthIsAccepted() throws Exception {
        String name = "x".repeat(251) + ".pdf";

        api.upload(agency(agencyId), miscFolder, name, FileSamples.pdf()).andExpect(status().isCreated());
    }

    static Stream<String> malformedHeaders() {
        return Stream.of(
                "rapport.pdf",
                "UTF-8'rapport.pdf",
                "ISO-8859-1''rapport.pdf",
                "UTF-8''rapport%2.pdf",
                "UTF-8''rapport%ZZ.pdf",
                "UTF-8''%FF%FE.pdf",
                "UTF-8''rapport espace.pdf",
                "UTF-8''café.pdf");
    }

    @ParameterizedTest
    @MethodSource("malformedHeaders")
    void aMalformedNameHeaderIsRefused(String header) throws Exception {
        expectProblem(api.uploadWithHeader(agency(agencyId), miscFolder, header, FileSamples.pdf()), 400,
                "invalid-file-name");
    }

    @Test
    void aMissingNameHeaderIsRefused() throws Exception {
        expectProblem(api.uploadWithHeader(agency(agencyId), miscFolder, null, FileSamples.pdf()), 400,
                "invalid-file-name");
    }

    // ---- requete (taille annoncee absente ou fausse : FilesOverHttpTest, avec un vrai serveur)

    @Test
    void aRequestThatIsNotARawBodyIsRefusedWith415() throws Exception {
        mvc.perform(MockMvcRequestBuilders.post(FilesApi.FILES + "/folders/" + miscFolder + "/files")
                        .with(agency(agencyId)).contentType(MediaType.APPLICATION_JSON).content("{}")
                        .header("X-File-Name", FilesApi.encodeName("a.pdf")))
                .andExpect(status().isUnsupportedMediaType());
    }

    @Test
    void anUnknownFolderGives404AndNothingIsRead() throws Exception {
        expectProblem(api.upload(agency(agencyId), UUID.randomUUID(), "a.pdf", FileSamples.pdf()), 404, "not-found");
    }

    // ---- espace archive

    @Test
    void anArchivedCustomerKeepsItsFilesReadableButRefusesNewUploads() throws Exception {
        UUID id = api.uploadOk(agency(agencyId), miscFolder, "avant.pdf", FileSamples.pdf());
        new CrmApi(mvc).archive(agency(agencyId), customerId).andExpect(status().isOk());

        expectProblem(api.upload(agency(agencyId), miscFolder, "apres.pdf", FileSamples.pdf()), 409,
                "workspace-archived");
        api.get(agency(agencyId), id).andExpect(status().isOk());
        api.list(agency(agencyId), miscFolder).andExpect(status().isOk()).andExpect(jsonPath("$.totalElements")
                .value(1));
        api.workspace(agency(agencyId), "customer", customerId).andExpect(status().isOk());
        assertThat(filesData.countFiles(agencyId)).isEqualTo(1);
    }

    @Test
    void anArchivedTravelerRefusesNewUploads() throws Exception {
        var travelers = new ma.agencysuite.crm.TravelerApi(mvc);
        UUID traveler = travelers.createOk(agency(agencyId), ma.agencysuite.crm.TravelerApi.traveler("Archive", "T"));
        UUID visas = api.folderId(agency(agencyId), "traveler", traveler, "VISAS");
        travelers.archive(agency(agencyId), traveler).andExpect(status().isOk());

        expectProblem(api.upload(agency(agencyId), visas, "visa.pdf", FileSamples.pdf()), 409, "workspace-archived");
    }

    // ---- liste

    @Test
    void theListShowsTheFilesWithTheirStatusAndPaginates() throws Exception {
        for (int i = 1; i <= 3; i++) {
            api.uploadOk(agency(agencyId), miscFolder, "fichier-" + i + ".pdf", FileSamples.pdf());
        }

        api.list(agency(agencyId), miscFolder, Map.of("size", "2", "page", "0"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.totalElements").value(3))
                .andExpect(jsonPath("$.totalPages").value(2))
                .andExpect(jsonPath("$.items[0].name").value("fichier-1.pdf"))
                .andExpect(jsonPath("$.items[0].status").value("PENDING"));
        api.list(agency(agencyId), miscFolder, Map.of("size", "2", "page", "1"))
                .andExpect(jsonPath("$.items.length()").value(1));
        api.list(agency(agencyId), miscFolder, Map.of("size", "101"))
                .andExpect(status().isBadRequest());
        api.list(agency(agencyId), miscFolder, Map.of("sort", "-size"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void theFilesOfAFolderStayApartFromTheOtherFolders() throws Exception {
        UUID contracts = api.folderId(agency(agencyId), "customer", customerId, "CONTRACTS");
        api.uploadOk(agency(agencyId), miscFolder, "divers.pdf", FileSamples.pdf());
        api.uploadOk(agency(agencyId), contracts, "contrat.pdf", FileSamples.pdf());

        api.list(agency(agencyId), contracts).andExpect(jsonPath("$.totalElements").value(1))
                .andExpect(jsonPath("$.items[0].name").value("contrat.pdf"));
    }
}
