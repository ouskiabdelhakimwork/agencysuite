package ma.agencysuite.files.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import ma.agencysuite.files.FilesApi;
import ma.agencysuite.files.application.FilesException.InvalidFileName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Lecture de l'en-tete X-File-Name (RFC 5987) et validation du nom. */
class FileNamesTest {

    @Test
    void aRfc5987HeaderIsDecodedAsUtf8() {
        assertThat(FileNames.fromHeader("UTF-8''rapport%20final.pdf")).isEqualTo("rapport final.pdf");
        assertThat(FileNames.fromHeader("utf-8''caf%C3%A9.pdf")).isEqualTo("café.pdf");
        assertThat(FileNames.fromHeader("UTF-8'fr'caf%C3%A9.pdf")).isEqualTo("café.pdf");
    }

    @Test
    void theTestHelperAndTheServerAgreeOnTheEncoding() {
        String name = "جواز départ (1).pdf";

        assertThat(FileNames.fromHeader(FilesApi.encodeName(name))).isEqualTo(name);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   ", "rapport.pdf", "UTF-8'rapport.pdf", "ISO-8859-1''rapport.pdf",
            "UTF-8''rapport%2", "UTF-8''rapport%", "UTF-8''rapport%GG.pdf", "UTF-8''%FF.pdf", "UTF-8''%C3.pdf",
            "UTF-8''a b.pdf", "UTF-8''café.pdf"})
    void aMalformedHeaderIsRefused(String header) {
        assertThatThrownBy(() -> FileNames.fromHeader(header)).isInstanceOf(InvalidFileName.class);
    }

    @Test
    void anAbsentHeaderIsRefused() {
        assertThatThrownBy(() -> FileNames.fromHeader(null)).isInstanceOf(InvalidFileName.class);
    }

    @Test
    void aValidNameIsNormalizedToNfc() {
        assertThat(FileNames.normalize("é.pdf")).isEqualTo("é.pdf");
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " ", "a/b.pdf", "a\\b.pdf", "a\u0000.pdf", "a\u001f.pdf", "a\u007f.pdf",
            "a\u0085.pdf", "a\n.pdf", "a‮.pdf", "a⁦.pdf"})
    void anInvalidNameIsRefused(String name) {
        assertThatThrownBy(() -> FileNames.normalize(name)).isInstanceOf(InvalidFileName.class);
    }

    @Test
    void theLengthIsCountedInCharactersNotUnits() {
        String emojis = "😀".repeat(FileNames.MAX_LENGTH);

        assertThat(FileNames.normalize(emojis)).isEqualTo(emojis);
        assertThatThrownBy(() -> FileNames.normalize(emojis + "x")).isInstanceOf(InvalidFileName.class);
    }

    @Test
    void directionMarksOfArabicTextArePermitted() {
        assertThat(FileNames.normalize("‏جواز‎.pdf")).isNotEmpty();
    }

    @Test
    void theErrorNeverRepeatsTheName() {
        assertThatThrownBy(() -> FileNames.normalize("nom-secret/de-passager.pdf"))
                .isInstanceOf(InvalidFileName.class)
                .hasMessageNotContaining("secret")
                .hasMessageNotContaining("passager");
    }

    // ---- nom a la restauration (lot 2b)

    @Test
    void aFreeNameIsKeptAsIs() {
        assertThat(FileNames.uniqueName("rapport.pdf", java.util.List.of())).isEqualTo("rapport.pdf");
        assertThat(FileNames.uniqueName("rapport.pdf", java.util.List.of("autre.pdf", "rapport.docx")))
                .isEqualTo("rapport.pdf");
    }

    @Test
    void aTakenNameGetsTheFirstFreeNumberedSuffixBeforeTheExtension() {
        assertThat(FileNames.uniqueName("rapport.pdf", java.util.List.of("rapport.pdf")))
                .isEqualTo("rapport (2).pdf");
        assertThat(FileNames.uniqueName("rapport.pdf", java.util.List.of("rapport.pdf", "rapport (2).pdf")))
                .isEqualTo("rapport (3).pdf");
        // Un trou dans la numerotation est comble
        assertThat(FileNames.uniqueName("rapport.pdf", java.util.List.of("rapport.pdf", "rapport (3).pdf")))
                .isEqualTo("rapport (2).pdf");
    }

    @Test
    void theConflictIgnoresTheCaseAndKeepsTheOriginalCaseOfTheName() {
        assertThat(FileNames.uniqueName("Rapport.PDF", java.util.List.of("rapport.pdf"))).isEqualTo("Rapport (2).PDF");
    }

    @Test
    void aNameWithoutExtensionOrWithOnlyALeadingDotGetsTheSuffixAtTheEnd() {
        assertThat(FileNames.uniqueName("notes", java.util.List.of("notes"))).isEqualTo("notes (2)");
        assertThat(FileNames.uniqueName(".cache", java.util.List.of(".cache"))).isEqualTo(".cache (2)");
        assertThat(FileNames.uniqueName("a.tar.gz", java.util.List.of("a.tar.gz"))).isEqualTo("a.tar (2).gz");
    }

    @Test
    void theSuffixedNameStaysWithinTheMaximumLengthByShorteningTheBase() {
        String base = "n".repeat(FileNames.MAX_LENGTH - 4);
        String name = base + ".pdf";

        String unique = FileNames.uniqueName(name, java.util.List.of(name));

        assertThat(unique.codePointCount(0, unique.length())).isEqualTo(FileNames.MAX_LENGTH);
        assertThat(unique).endsWith(" (2).pdf");
        assertThat(FileNames.normalize(unique)).isEqualTo(unique);
    }

    @Test
    void theExtensionIsTheLowercasedTextAfterTheLastDot() {
        assertThat(FileNames.extension("Photo.JPG")).isEqualTo("jpg");
        assertThat(FileNames.extension("archive.tar.gz")).isEqualTo("gz");
        assertThat(FileNames.extension("sans-extension")).isEmpty();
        assertThat(FileNames.extension("point-final.")).isEmpty();
        assertThat(FileNames.extension(".cache")).isEqualTo("cache");
    }
}
