package ma.agencysuite;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import tools.jackson.databind.json.JsonMapper;

/**
 * Verifie qu'une valeur envoyee n'est pas renvoyee dans une reponse JSON, sans faux positif venu des
 * parties aleatoires que le serveur y ecrit lui-meme : le champ {@code instance} d'un probleme RFC 9457
 * (chemin de la requete, avec ses UUID) et toute chaine qui est entierement un UUID (identifiants) ou un
 * horodatage (createdAt...). Chercher dans le corps brut rend un test instable : une valeur courte faite
 * de chiffres et de lettres a-f (« 1e3 », « 101 », « 1990 ») apparait de temps en temps dans un UUID
 * aleatoire.
 *
 * <p>Le reste du corps est garde tel quel (title, detail, errors, autres proprietes, dates sans heure) :
 * une valeur renvoyee dans une propriete inattendue reste detectee.
 */
public final class ResponseEcho {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Pattern RANDOM_PART = Pattern.compile(
            "\\p{XDigit}{8}-\\p{XDigit}{4}-\\p{XDigit}{4}-\\p{XDigit}{4}-\\p{XDigit}{12}"
                    + "|\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}(:\\d{2}(\\.\\d{1,9})?)?(Z|[+-]\\d{2}:\\d{2})");
    private static final String DESCRIPTION = "reponse sans instance, UUID ni horodatages";

    private ResponseEcho() {
    }

    /** Aucune de ces valeurs n'apparait dans la reponse, hors parties aleatoires (casse respectee). */
    public static void assertNotEchoed(String body, String... sentValues) {
        assertThat(withoutRandomParts(body)).as(DESCRIPTION).doesNotContain(sentValues);
    }

    /** Idem, sans tenir compte de la casse. */
    public static void assertNotEchoedIgnoringCase(String body, String... sentValues) {
        assertThat(withoutRandomParts(body)).as(DESCRIPTION).doesNotContainIgnoringCase(sentValues);
    }

    /** Corps JSON sans {@code instance}, chaque UUID ou horodatage remplace par une chaine vide. */
    public static String withoutRandomParts(String body) {
        Object masked = mask(JSON.readValue(body, Object.class));
        if (masked instanceof Map<?, ?> problem) {
            problem.remove("instance");
        }
        return JSON.writeValueAsString(masked);
    }

    private static Object mask(Object value) {
        return switch (value) {
            case Map<?, ?> map -> {
                Map<Object, Object> copy = new LinkedHashMap<>();
                map.forEach((key, item) -> copy.put(key, mask(item)));
                yield copy;
            }
            case List<?> list -> list.stream().map(ResponseEcho::mask).toList();
            case String text when RANDOM_PART.matcher(text).matches() -> "";
            case null, default -> value;
        };
    }
}
