package ma.agencysuite;

import static ma.agencysuite.ResponseEcho.assertNotEchoed;
import static ma.agencysuite.ResponseEcho.assertNotEchoedIgnoringCase;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** Aide {@link ResponseEcho} : parties aleatoires ignorees, tout le reste du corps examine. */
class ResponseEchoTest {

    /** Cas de la CI : « 1e3 » present par hasard dans l'UUID du chemin, pas dans la reponse elle-meme. */
    private static final String PROBLEM = """
            {"type": "urn:agencysuite:problem:validation-failed", "title": "Donnees invalides", "status": 400,
             "detail": "Un ou plusieurs champs sont manquants ou invalides.",
             "instance": "/api/v1/products/019abf52-7c3e-7d10-8f2a-cebccf1e3b20/rates",
             "errors": [{"field": "purchase.amount", "code": "INVALID_FORMAT"}]}
            """;

    @Test
    void ignoresTheInstancePath() {
        assertNotEchoed(PROBLEM, "1e3", "cebccf");
        assertThat(ResponseEcho.withoutRandomParts(PROBLEM)).doesNotContain("instance").contains("INVALID_FORMAT");
    }

    @Test
    void stillFindsAValueEchoedAnywhereElse() {
        String inDetail = PROBLEM.replace("Un ou plusieurs", "Valeur 1e3 :");
        String inErrors = PROBLEM.replace("\"code\"", "\"rejected\": \"1e3\", \"code\"");
        String inAnotherProperty = PROBLEM.replace("\"status\": 400", "\"status\": 400, \"value\": \"SENTINEL\"");

        assertThatThrownBy(() -> assertNotEchoed(inDetail, "1e3")).isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> assertNotEchoed(inErrors, "1e3")).isInstanceOf(AssertionError.class);
        assertThatThrownBy(() -> assertNotEchoedIgnoringCase(inAnotherProperty, "sentinel"))
                .isInstanceOf(AssertionError.class);
    }

    @Test
    void ignoresIdentifiersAndTimestampsButNotPlainDates() {
        String traveler = """
                {"id": "019abf52-7c3e-7d10-8f2a-19901e3b2000", "birthDate": null,
                 "customers": [{"id": "019abf52-7c3e-7d10-8f2a-000000001990"}],
                 "createdAt": "2026-11-30T10:15:19.199012Z", "updatedAt": "2026-11-30T10:15:19.9Z"}
                """;
        assertNotEchoed(traveler, "1990", "1e3");

        String leaked = traveler.replace("\"birthDate\": null", "\"birthDate\": \"1990-05-14\"");
        assertThatThrownBy(() -> assertNotEchoed(leaked, "1990")).isInstanceOf(AssertionError.class);
    }
}
