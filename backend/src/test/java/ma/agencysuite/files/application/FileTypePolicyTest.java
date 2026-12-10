package ma.agencysuite.files.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ma.agencysuite.files.application.FilesException.TypeRejected;
import ma.agencysuite.files.application.FilesException.TypeRejection;
import ma.agencysuite.files.infrastructure.OoxmlClassifier;
import org.junit.jupiter.api.Test;

/** Liste blanche des types de fichiers : types acceptes, refus et raison, correspondance de l'extension. */
class FileTypePolicyTest {

    @Test
    void theAcceptedTypesAreExactlyTheWhiteList() {
        assertThat(FileTypePolicy.acceptedTypes()).containsExactlyInAnyOrder("application/pdf", "image/jpeg",
                "image/png", "image/heic", "image/heif", OoxmlClassifier.DOCX, OoxmlClassifier.XLSX, "text/plain",
                "text/csv");
    }

    @Test
    void anAcceptedTypeWithAMatchingExtensionIsReturnedAsIs() {
        assertThat(FileTypePolicy.check("application/pdf", "a.pdf")).isEqualTo("application/pdf");
        assertThat(FileTypePolicy.check("image/jpeg", "a.jpg")).isEqualTo("image/jpeg");
        assertThat(FileTypePolicy.check("image/jpeg", "a.JPEG")).isEqualTo("image/jpeg");
        assertThat(FileTypePolicy.check("text/plain", "a.csv")).isEqualTo("text/plain");
        assertThat(FileTypePolicy.check("text/plain", "a.txt")).isEqualTo("text/plain");
    }

    @Test
    void macroEnabledAndVbaTypesAreRefusedAsMacros() {
        for (String type : new String[] {OoxmlClassifier.DOCM, OoxmlClassifier.XLSM, OoxmlClassifier.VBA_PROJECT}) {
            assertThatThrownBy(() -> FileTypePolicy.check(type, "a.docx")).isInstanceOfSatisfying(TypeRejected.class,
                    e -> assertThat(e.getReason()).isEqualTo(TypeRejection.MACROS));
        }
    }

    @Test
    void everythingElseIsNotAllowed() {
        for (String type : new String[] {"image/svg+xml", "text/html", "application/x-msdownload", "application/zip",
                "application/octet-stream", "application/x-tika-ooxml", "application/x-tika-msoffice",
                "application/rtf", "application/x-sh", "video/quicktime", "image/avif", "application/json"}) {
            assertThatThrownBy(() -> FileTypePolicy.check(type, "a.pdf")).as(type)
                    .isInstanceOfSatisfying(TypeRejected.class,
                            e -> assertThat(e.getReason()).isEqualTo(TypeRejection.NOT_ALLOWED));
        }
    }

    @Test
    void anExtensionThatDoesNotMatchTheDetectedTypeIsRefused() {
        assertThatThrownBy(() -> FileTypePolicy.check("image/jpeg", "a.png")).isInstanceOfSatisfying(
                TypeRejected.class, e -> assertThat(e.getReason()).isEqualTo(TypeRejection.EXTENSION_MISMATCH));
        assertThatThrownBy(() -> FileTypePolicy.check("application/pdf", "sans-extension")).isInstanceOfSatisfying(
                TypeRejected.class, e -> assertThat(e.getReason()).isEqualTo(TypeRejection.EXTENSION_MISMATCH));
        assertThatThrownBy(() -> FileTypePolicy.check("text/plain", "script.sh")).isInstanceOf(TypeRejected.class);
    }
}
