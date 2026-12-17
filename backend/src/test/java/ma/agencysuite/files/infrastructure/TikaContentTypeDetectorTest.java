package ma.agencysuite.files.infrastructure;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.stream.Stream;
import ma.agencysuite.files.FileSamples;
import ma.agencysuite.files.application.ContentTypeDetector.Detection;
import ma.agencysuite.shared.document.OoxmlClassifier;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/**
 * Detection du type sur le contenu (Apache Tika, tika-core 3.4.0, et le classificateur OOXML) : le type rendu pour
 * chaque contenu de test, les octets lus rendus a l'appelant, et la borne de lecture.
 */
class TikaContentTypeDetectorTest {

    private final TikaContentTypeDetector detector = new TikaContentTypeDetector();

    static Stream<Arguments> detections() {
        return Stream.of(
                Arguments.of("PDF", FileSamples.pdf(), "application/pdf"),
                Arguments.of("JPEG", FileSamples.jpeg(), "image/jpeg"),
                Arguments.of("PNG", FileSamples.png(), "image/png"),
                Arguments.of("HEIC", FileSamples.heic(), "image/heic"),
                Arguments.of("HEIF", FileSamples.heif(), "image/heif"),
                Arguments.of("DOCX", FileSamples.docx(), OoxmlClassifier.DOCX),
                Arguments.of("XLSX", FileSamples.xlsx(), OoxmlClassifier.XLSX),
                Arguments.of("DOCM", FileSamples.docm(), OoxmlClassifier.DOCM),
                Arguments.of("XLSM", FileSamples.xlsm(), OoxmlClassifier.XLSM),
                Arguments.of("PPTX", FileSamples.pptx(), OoxmlClassifier.GENERIC_ZIP),
                Arguments.of("ZIP", FileSamples.plainZip(), OoxmlClassifier.GENERIC_ZIP),
                Arguments.of("CSV", FileSamples.csv(), "text/plain"),
                Arguments.of("texte", FileSamples.text(), "text/plain"),
                Arguments.of("SVG", FileSamples.svg(), "image/svg+xml"),
                Arguments.of("HTML", FileSamples.html(), "text/html"),
                Arguments.of("EXE", FileSamples.exe(), "application/x-msdownload"),
                Arguments.of("ELF", FileSamples.elf(), "application/x-elf"),
                Arguments.of("OLE", FileSamples.oleDocument(), "application/x-tika-msoffice"),
                Arguments.of("vide", new byte[0], "application/octet-stream"));
    }

    @ParameterizedTest(name = "{0} -> {2}")
    @MethodSource("detections")
    void theTypeIsDetectedOnTheContent(String label, byte[] content, String expected) throws IOException {
        Detection detection = detector.detect(new ByteArrayInputStream(content), content.length);

        assertThat(detection.mediaType()).isEqualTo(expected);
    }

    @Test
    void theBytesReadAreReturnedSoThatTheCallerCanReplayThem() throws IOException {
        byte[] content = FileSamples.pdf(200 * 1024);
        ByteArrayInputStream body = new ByteArrayInputStream(content);

        Detection detection = detector.detect(body, content.length);

        assertThat(detection.head()).hasSize(TikaContentTypeDetector.HEAD_BYTES);
        assertThat(detection.head()).isEqualTo(java.util.Arrays.copyOf(content, detection.head().length));
        assertThat(body.available()).isEqualTo(content.length - detection.head().length);
    }

    @Test
    void neverMoreThanTheDeclaredLengthIsRead() throws IOException {
        byte[] content = FileSamples.pdf(1000);
        ByteArrayInputStream body = new ByteArrayInputStream(FileSamples.pdf(5000));

        Detection detection = detector.detect(body, content.length);

        assertThat(detection.head()).hasSize(1000);
    }

    @Test
    void anArchiveExtendsTheReadPartUpToTheClassifierLimitAndNoFurther() throws IOException {
        byte[] content = FileSamples.docx(2 * 1024 * 1024);
        ByteArrayInputStream body = new ByteArrayInputStream(content);

        Detection detection = detector.detect(body, content.length);

        assertThat(detection.mediaType()).isEqualTo(OoxmlClassifier.DOCX);
        assertThat(detection.head()).hasSize(OoxmlClassifier.MAX_PREFIX_BYTES);
        assertThat(body.available()).isEqualTo(content.length - OoxmlClassifier.MAX_PREFIX_BYTES);
    }

    @Test
    void aSmallFileIsReadEntirelyIntoTheHead() throws IOException {
        byte[] content = FileSamples.docx();

        Detection detection = detector.detect(new ByteArrayInputStream(content), content.length);

        assertThat(detection.head()).isEqualTo(content);
    }
}
