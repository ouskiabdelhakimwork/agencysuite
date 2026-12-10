package ma.agencysuite.files.api;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** En-tete Content-Disposition : toujours attachment, nom en ASCII et en UTF-8 encode, aucun caractere brut dangereux. */
class ContentDispositionsTest {

    @Test
    void aPlainNameAppearsInBothForms() {
        assertThat(ContentDispositions.attachment("rapport.pdf"))
                .isEqualTo("attachment; filename=\"rapport.pdf\"; filename*=UTF-8''rapport.pdf");
    }

    @Test
    void nonAsciiCharactersAreEncodedAndTheFallbackIsAscii() {
        String header = ContentDispositions.attachment("café départ.pdf");

        assertThat(header).startsWith("attachment; filename=\"caf_ d_part.pdf\"");
        assertThat(header).endsWith("filename*=UTF-8''caf%C3%A9%20d%C3%A9part.pdf");
    }

    @Test
    void anArabicNameIsEncodedInUtf8() {
        String header = ContentDispositions.attachment("جواز.pdf");

        assertThat(header).contains("filename=\"____.pdf\"")
                .contains("filename*=UTF-8''%D8%AC%D9%88%D8%A7%D8%B2.pdf");
    }

    @Test
    void quotesBackslashesAndPercentCannotBreakOutOfTheHeader() {
        String header = ContentDispositions.attachment("a\"b\\c%d.pdf");

        assertThat(header).startsWith("attachment; filename=\"a_b_c_d.pdf\"");
        assertThat(header).endsWith("filename*=UTF-8''a%22b%5Cc%25d.pdf");
        assertThat(header.substring(0, header.indexOf("; filename*"))).doesNotContain("\"b");
    }

    @Test
    void theHeaderNeverContainsALineBreak() {
        assertThat(ContentDispositions.attachment("a\r\nSet-Cookie: x=y.pdf")).doesNotContain("\r").doesNotContain("\n");
    }
}
