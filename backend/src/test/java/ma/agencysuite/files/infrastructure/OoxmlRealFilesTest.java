package ma.agencysuite.files.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import ma.agencysuite.files.application.ContentTypeDetector.Detection;
import ma.agencysuite.files.application.FileTypePolicy;
import ma.agencysuite.files.application.FilesException.TypeRejected;
import ma.agencysuite.files.application.FilesException.TypeRejection;
import ma.agencysuite.shared.document.OoxmlClassifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/**
 * <b>Vrais fichiers Office</b> (etape 6, lot 2b, plan § 8) : un {@code .docx} cree avec Word et un {@code .xlsx} cree
 * avec Excel sur le poste du developpeur (contenu fictif « Document de test »), dans {@code src/test/resources/office/}.
 * Contrairement aux contenus de {@code FileSamples}, construits a la main, ce sont des sorties reelles d'Office :
 * ils verifient que {@code [Content_Types].xml} y est lu dans la partie examinee et que le type est reconnu.
 *
 * <p><b>Fichiers nettoyes avant d'etre versionnes</b> (validation du developpeur) : {@code docProps/core.xml} (auteur,
 * dernier modificateur) et {@code docProps/app.xml} retires avec leurs references dans {@code [Content_Types].xml} et
 * {@code _rels/.rels}, et le chemin local ({@code x15ac:absPath}) retire de {@code xl/workbook.xml}. Un test garde
 * qu'aucun de ces elements ne revienne.
 */
class OoxmlRealFilesTest {

    private static final String DOCX = OoxmlClassifier.DOCX;
    private static final String XLSX = OoxmlClassifier.XLSX;

    private final TikaContentTypeDetector detector = new TikaContentTypeDetector();

    private static byte[] resource(String name) {
        try (InputStream in = OoxmlRealFilesTest.class.getResourceAsStream("/office/" + name)) {
            assertThat(in).as("ressource /office/" + name).isNotNull();
            return in.readAllBytes();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @ParameterizedTest
    @CsvSource({"test-word.docx, " + DOCX, "test-excel.xlsx, " + XLSX})
    void aRealOfficeFileIsDetectedByContentAndAcceptedWithItsExtension(String file, String expectedType)
            throws IOException {
        byte[] content = resource(file);

        Detection detection = detector.detect(new ByteArrayInputStream(content), content.length);

        assertThat(detection.mediaType()).isEqualTo(expectedType);
        assertThat(FileTypePolicy.check(detection.mediaType(), file)).isEqualTo(expectedType);
        // La tete rendue est rejouee en tete du flux : le contenu entier doit pouvoir etre reconstitue
        assertThat(Arrays.equals(detection.head(), Arrays.copyOf(content, detection.head().length))).isTrue();
    }

    /**
     * {@code [Content_Types].xml} est la premiere entree de l'archive (Word et Excel le placent en tete) et ses donnees
     * tiennent dans les 1 024 premiers octets : le classificateur le lit bien avant la limite de
     * {@value OoxmlClassifier#MAX_PREFIX_BYTES} octets, sans qu'aucun reglage soit necessaire.
     */
    @ParameterizedTest
    @CsvSource({"test-word.docx, " + DOCX, "test-excel.xlsx, " + XLSX})
    void theContentTypesPartIsTheFirstEntryAndFitsInTheFirstKibibyte(String file, String expectedType)
            throws IOException {
        byte[] content = resource(file);

        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(content))) {
            ZipEntry first = zip.getNextEntry();
            assertThat(first).isNotNull();
            assertThat(first.getName()).isEqualTo("[Content_Types].xml");
        }
        assertThat(new OoxmlClassifier().classify(Arrays.copyOf(content, 1024))).isEqualTo(expectedType);
        assertThat(content.length).isLessThan(OoxmlClassifier.MAX_PREFIX_BYTES);
    }

    @Test
    void aRealOfficeFileUnderAnotherExtensionOrTheOtherOfficeTypeIsRefused() throws IOException {
        for (String[] wrong : new String[][] {{"test-word.docx", "test-word.xlsx"}, {"test-word.docx", "test-word.pdf"},
            {"test-excel.xlsx", "test-excel.docx"}, {"test-excel.xlsx", "test-excel.csv"}}) {
            byte[] content = resource(wrong[0]);
            String type = detector.detect(new ByteArrayInputStream(content), content.length).mediaType();

            assertThatThrownBy(() -> FileTypePolicy.check(type, wrong[1])).as(wrong[0] + " sous " + wrong[1])
                    .isInstanceOfSatisfying(TypeRejected.class,
                            e -> assertThat(e.getReason()).isEqualTo(TypeRejection.EXTENSION_MISMATCH));
        }
    }

    @Test
    void theTwoRealFilesAreOfDifferentTypes() throws IOException {
        byte[] word = resource("test-word.docx");
        byte[] excel = resource("test-excel.xlsx");

        assertThat(detector.detect(new ByteArrayInputStream(word), word.length).mediaType()).isEqualTo(DOCX);
        assertThat(detector.detect(new ByteArrayInputStream(excel), excel.length).mediaType()).isEqualTo(XLSX);
    }

    /**
     * Garde de confidentialite : les ressources versionnees ne portent ni propriete du document ({@code docProps}),
     * ni chemin local, ni adresse e-mail, ni lettre de lecteur Windows, et leur plan de contenu ne cite plus
     * {@code docProps}.
     */
    @ParameterizedTest
    @CsvSource({"test-word.docx", "test-excel.xlsx"})
    void theVersionedSamplesCarryNoDocumentPropertiesAndNoLocalPath(String file) throws IOException {
        List<String> names = new ArrayList<>();
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(resource(file)))) {
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                names.add(entry.getName());
                String text = new String(zip.readAllBytes(), StandardCharsets.UTF_8);
                assertThat(text).as(entry.getName()).doesNotContain("docProps").doesNotContain("absPath")
                        .doesNotContain("core-properties").doesNotContain("lastModifiedBy").doesNotContain("@")
                        .doesNotContainPattern("[A-Za-z]:\\\\").doesNotContain("\\Users\\");
            }
        }

        assertThat(names).noneMatch(name -> name.startsWith("docProps/"));
        assertThat(names).contains("[Content_Types].xml", "_rels/.rels");
    }
}
