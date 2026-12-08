package ma.agencysuite.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import java.util.stream.Stream;
import ma.agencysuite.shared.tenant.AgencyId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;

/** Regles des cles d'objet (plan etape 6, lot 1a, 2.1) : le stockage ne recoit que des cles sures. */
class ObjectKeysTest {

    private static final AgencyId AGENCY = new AgencyId(UUID.fromString("0192f3c4-0000-7000-8000-000000000001"));
    private static final String ID = AGENCY.toString();

    @Test
    void buildsKeysUnderTheAgencyPrefixes() {
        assertThat(ObjectKeys.agencyKey(AGENCY, "files/abc/v1")).isEqualTo("agencies/" + ID + "/files/abc/v1");
        assertThat(ObjectKeys.brandingKey(AGENCY, "logo")).isEqualTo("branding/" + ID + "/logo");
    }

    @Test
    void readsTheOwningAgencyOfAKey() {
        assertThat(ObjectKeys.agencyOf("agencies/" + ID + "/x")).isEqualTo(AGENCY);
        assertThat(ObjectKeys.agencyOf("branding/" + ID + "/logo.png")).isEqualTo(AGENCY);
    }

    @ParameterizedTest
    @MethodSource("validKeys")
    void acceptsWellFormedKeys(String key) {
        ObjectKeys.requireValid(key);
    }

    static Stream<String> validKeys() {
        return Stream.of(
                "agencies/" + ID + "/a",
                "agencies/" + ID + "/folder/file-0192.bin",
                "branding/" + ID + "/logo",
                "agencies/" + ID + "/accents-\u00e9.pdf",
                "agencies/" + ID + "/a.b.c");
    }

    @ParameterizedTest
    @NullAndEmptySource
    void refusesAnEmptyKey(String key) {
        assertThatThrownBy(() -> ObjectKeys.requireValid(key)).isInstanceOf(InvalidObjectKeyException.class);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("refusedKeys")
    void refusesUnsafeKeys(String why, String key) {
        assertThatThrownBy(() -> ObjectKeys.requireValid(key))
                .as(why)
                .isInstanceOf(InvalidObjectKeyException.class)
                // Le message dit la regle, jamais la cle (qui peut venir d'une donnee externe)
                .satisfies(e -> assertThat(e.getMessage()).doesNotContain(key));
    }

    static Stream<Arguments> refusedKeys() {
        String ok = "agencies/" + ID + "/";
        return Stream.of(
                Arguments.of("cle absolue", "/agencies/" + ID + "/a"),
                Arguments.of("remontee de dossier au milieu", ok + "a/../b"),
                Arguments.of("remontee de dossier au debut", ok + "../" + ID + "/a"),
                Arguments.of("deux points dans un nom", ok + "a..b"),
                Arguments.of("segment point", ok + "a/./b"),
                Arguments.of("caractere de controle NUL", ok + "a\u0000b"),
                Arguments.of("caractere de controle LF", ok + "a\nb"),
                Arguments.of("caractere de controle TAB", ok + "a\tb"),
                Arguments.of("caractere de controle DEL", ok + "a\u007fb"),
                Arguments.of("caractere de controle C1", ok + "a\u0085b"),
                Arguments.of("antislash", ok + "a\b"),
                Arguments.of("segment vide", ok + "a//b"),
                Arguments.of("se termine par un slash", ok + "a/"),
                Arguments.of("prefixe inconnu", "other/" + ID + "/a"),
                Arguments.of("aucun prefixe", "a/b"),
                Arguments.of("prefixe sans agence", "agencies/a"),
                Arguments.of("agence mal formee", "agencies/not-a-uuid/a"),
                Arguments.of("agence en majuscules", "agencies/" + ID.toUpperCase() + "/a"),
                Arguments.of("agence non canonique", "agencies/1-1-1-1-1/aaaaaaaaaaaaaaaaaaaaaaaaaaaa"),
                Arguments.of("rien apres l'agence", "agencies/" + ID),
                Arguments.of("rien apres l'agence et un slash", "agencies/" + ID + "/"),
                Arguments.of("prefixe colle a l'agence", "agencies/" + ID + "x/a"),
                Arguments.of("trop longue", ok + "a".repeat(1100)));
    }

    @Test
    void builderRefusesAnUnsafeRelativePath() {
        assertThatThrownBy(() -> ObjectKeys.agencyKey(AGENCY, "../" + UUID.randomUUID() + "/x"))
                .isInstanceOf(InvalidObjectKeyException.class);
        assertThatThrownBy(() -> ObjectKeys.agencyKey(AGENCY, "")).isInstanceOf(InvalidObjectKeyException.class);
        assertThatThrownBy(() -> ObjectKeys.brandingKey(AGENCY, null)).isInstanceOf(InvalidObjectKeyException.class);
    }

    @Test
    void agencyOfRefusesAnInvalidKey() {
        assertThatThrownBy(() -> ObjectKeys.agencyOf("agencies/x")).isInstanceOf(InvalidObjectKeyException.class);
    }
}
