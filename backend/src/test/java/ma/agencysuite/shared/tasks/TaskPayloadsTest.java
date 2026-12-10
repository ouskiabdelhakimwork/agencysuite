package ma.agencysuite.shared.tasks;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

/** La charge utile d'une tâche ne contient que des identifiants et des codes (plan, 1.1). */
class TaskPayloadsTest {

    @Test
    void acceptsIdentifiersCodesSmallIntegersAndBooleans() {
        TaskPayloads.validate(Map.of("fileId", UUID.randomUUID().toString()));
        TaskPayloads.validate(Map.of("kind", "PASSPORT_SCAN", "version", 3, "urgent", true, "n", 9_999L));
        TaskPayloads.validate(Map.of());
    }

    static Stream<Arguments> refusedValues() {
        return Stream.of(
                Arguments.of("un nom", "Jean Dupont"),
                Arguments.of("un e-mail", "jean.dupont@example.test"),
                Arguments.of("un nom de fichier", "passeport-jean.pdf"),
                Arguments.of("un code en minuscules", "file_scan"),
                Arguments.of("un UUID en majuscules", UUID.randomUUID().toString().toUpperCase()),
                Arguments.of("un UUID sans tirets", UUID.randomUUID().toString().replace("-", "")),
                Arguments.of("un numero de telephone en chaine", "+212612345678"),
                Arguments.of("un grand nombre (telephone)", 212_612_345_678L),
                Arguments.of("un entier trop grand", 10_000),
                Arguments.of("un entier negatif", -1),
                Arguments.of("un decimal", 1.5),
                Arguments.of("une valeur nulle", null),
                Arguments.of("une structure imbriquee", Map.of("a", "B")),
                Arguments.of("une liste", List.of("A")),
                Arguments.of("un code trop long", "A".repeat(51)),
                Arguments.of("une chaine vide", ""));
    }

    @ParameterizedTest(name = "refuse {0}")
    @MethodSource("refusedValues")
    void refusesAnythingElseAndNeverEchoesTheValue(String what, Object value) {
        Map<String, Object> payload = new HashMap<>();
        payload.put("subject", value);

        assertThatThrownBy(() -> TaskPayloads.validate(payload))
                .as(what)
                .isInstanceOf(InvalidTaskPayloadException.class)
                .satisfies(e -> {
                    // le message nomme la cle (choisie par le developpeur), jamais la valeur refusee
                    assertThat(e.getMessage()).contains("subject");
                    if (value instanceof String text && !text.isEmpty()) {
                        assertThat(e.getMessage()).doesNotContain(text);
                    }
                });
    }

    @ParameterizedTest
    @MethodSource("refusedKeys")
    void refusesKeysThatAreNotCamelCaseWords(String key) {
        Map<String, Object> payload = new HashMap<>();
        payload.put(key, "FILE_SCAN");

        assertThatThrownBy(() -> TaskPayloads.validate(payload)).isInstanceOf(InvalidTaskPayloadException.class);
    }

    static Stream<String> refusedKeys() {
        return Stream.of("File", "file_id", "file id", "1file", "", "a".repeat(41), "jean.dupont@example.test");
    }

    @Test
    void refusesTooManyEntriesAndAMissingPayload() {
        Map<String, Object> many = new HashMap<>();
        for (int i = 0; i <= TaskPayloads.MAX_ENTRIES; i++) {
            many.put("k" + i, "CODE");
        }

        assertThatThrownBy(() -> TaskPayloads.validate(many)).isInstanceOf(InvalidTaskPayloadException.class);
        assertThatThrownBy(() -> TaskPayloads.validate(null)).isInstanceOf(InvalidTaskPayloadException.class);
    }
}
