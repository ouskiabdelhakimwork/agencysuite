package ma.agencysuite.files;

import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.MediaType;
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.JwtRequestPostProcessor;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/** Appels de l'API des fichiers pour les tests (donnees fictives, contenus construits en memoire). */
public final class FilesApi {

    public static final String FILES = "/api/v1/files";

    private final MockMvc mvc;

    public FilesApi(MockMvc mvc) {
        this.mvc = mvc;
    }

    /** Valeur de {@code X-File-Name} (RFC 5987) pour ce nom : tous les octets UTF-8 hors lettres, chiffres, point, tiret et soulignement sont encodes. */
    public static String encodeName(String name) {
        StringBuilder out = new StringBuilder("UTF-8''");
        for (byte value : name.getBytes(StandardCharsets.UTF_8)) {
            int b = value & 0xFF;
            boolean plain = (b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9') || b == '.'
                    || b == '-' || b == '_';
            if (plain) {
                out.append((char) b);
            } else {
                out.append(String.format("%%%02X", b));
            }
        }
        return out.toString();
    }

    public ResultActions workspace(JwtRequestPostProcessor token, String type, UUID workspaceId) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(FILES + "/workspaces/" + type + "/" + workspaceId + "/folders")
                .with(token));
    }

    public ResultActions internalFolders(JwtRequestPostProcessor token) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(FILES + "/workspaces/internal/folders").with(token));
    }

    /** Identifiant du dossier type {@code systemKey} de l'espace (liste l'espace, ce qui cree l'arborescence). */
    public UUID folderId(JwtRequestPostProcessor token, String type, UUID workspaceId, String systemKey)
            throws Exception {
        String json = workspace(token, type, workspaceId).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        List<String> ids = JsonPath.read(json, "$[?(@.systemKey=='" + systemKey + "')].id");
        return UUID.fromString(ids.get(0));
    }

    public UUID internalFolderId(JwtRequestPostProcessor token, String systemKey) throws Exception {
        String json = internalFolders(token).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        List<String> ids = JsonPath.read(json, "$[?(@.systemKey=='" + systemKey + "')].id");
        return UUID.fromString(ids.get(0));
    }

    /**
     * Depose {@code content} sous ce nom. Avec MockMvc, {@code Content-Length} est toujours la taille du contenu : une
     * taille annoncee fausse ou absente ne se teste qu'avec un vrai serveur ({@code FilesOverHttpTest}).
     */
    public ResultActions upload(JwtRequestPostProcessor token, UUID folderId, String name, byte[] content)
            throws Exception {
        return uploadWithHeader(token, folderId, encodeName(name), content);
    }

    /** Depose avec un {@code X-File-Name} brut (pour tester les en-tetes mal formes ou absents si {@code null}). */
    public ResultActions uploadWithHeader(JwtRequestPostProcessor token, UUID folderId, String nameHeader,
            byte[] content) throws Exception {
        var request = MockMvcRequestBuilders.post(FILES + "/folders/" + folderId + "/files").with(token)
                .contentType(MediaType.APPLICATION_OCTET_STREAM).content(content);
        if (nameHeader != null) {
            request.header("X-File-Name", nameHeader);
        }
        return mvc.perform(request);
    }

    /** Depose (201 attendu) et renvoie l'identifiant du fichier. */
    public UUID uploadOk(JwtRequestPostProcessor token, UUID folderId, String name, byte[] content)
            throws Exception {
        String json = upload(token, folderId, name, content).andExpect(status().isCreated()).andReturn().getResponse()
                .getContentAsString();
        return UUID.fromString(JsonPath.read(json, "$.id"));
    }

    public ResultActions list(JwtRequestPostProcessor token, UUID folderId, Map<String, String> params)
            throws Exception {
        var request = MockMvcRequestBuilders.get(FILES + "/folders/" + folderId + "/files").with(token);
        params.forEach(request::param);
        return mvc.perform(request);
    }

    public ResultActions list(JwtRequestPostProcessor token, UUID folderId) throws Exception {
        return list(token, folderId, Map.of());
    }

    public ResultActions get(JwtRequestPostProcessor token, UUID fileId) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(FILES + "/files/" + fileId).with(token));
    }

    public ResultActions content(JwtRequestPostProcessor token, UUID fileId) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.get(FILES + "/files/" + fileId + "/content").with(token));
    }

    public ResultActions rescan(JwtRequestPostProcessor token, UUID fileId) throws Exception {
        return mvc.perform(MockMvcRequestBuilders.post(FILES + "/files/" + fileId + "/rescan").with(token));
    }

    /** Verifie une reponse d'erreur : statut, type {@code urn:agencysuite:problem:<code>} et media type problem+json. */
    public static ResultActions expectProblem(ResultActions result, int httpStatus, String code) throws Exception {
        return result.andExpect(status().is(httpStatus))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .contentTypeCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.type")
                        .value("urn:agencysuite:problem:" + code));
    }

    /** SHA-256 en hexadecimal minuscule. */
    public static String sha256(byte[] content) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Statut du fichier lu par l'API ({@code PENDING}, {@code CLEAN}...). */
    public String statusOf(JwtRequestPostProcessor token, UUID fileId) throws Exception {
        String json = get(token, fileId).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.status");
    }
}
