package ma.agencysuite.shared.storage;

import java.nio.charset.StandardCharsets;
import java.util.UUID;
import ma.agencysuite.shared.tenant.AgencyId;

/**
 * Construction et controle des cles d'objet (ADR-09, ADR-44).
 *
 * <p>Une cle valide commence par {@code agencies/<agence>/} ou {@code branding/<agence>/}
 * ({@code <agence>} : identifiant UUID en minuscules), suivi d'un chemin non vide. Elle n'est jamais
 * vide, absolue, plus longue que 1024 octets (limite de S3), ni ne contient {@code ..}, {@code \},
 * un caractere de controle, un segment vide ou un segment {@code .}. Les noms de fichiers saisis par
 * les utilisateurs n'entrent jamais dans une cle : elle est faite d'identifiants.
 */
public final class ObjectKeys {

    public static final String AGENCIES_PREFIX = "agencies/";
    public static final String BRANDING_PREFIX = "branding/";

    /** Longueur maximale d'une cle S3, en octets UTF-8. */
    public static final int MAX_LENGTH_BYTES = 1024;

    private ObjectKeys() {
    }

    /** {@code agencies/<agence>/<chemin>} : fichiers de l'agence. */
    public static String agencyKey(AgencyId agency, String relativePath) {
        return build(AGENCIES_PREFIX, agency, relativePath);
    }

    /** {@code branding/<agence>/<chemin>} : logo et habillage de l'agence (ADR-44). */
    public static String brandingKey(AgencyId agency, String relativePath) {
        return build(BRANDING_PREFIX, agency, relativePath);
    }

    /**
     * Agence a laquelle appartient la cle (segment qui suit le prefixe).
     *
     * @throws InvalidObjectKeyException si la cle est refusee par {@link #requireValid(String)}
     */
    public static AgencyId agencyOf(String key) {
        requireValid(key);
        int start = key.startsWith(AGENCIES_PREFIX) ? AGENCIES_PREFIX.length() : BRANDING_PREFIX.length();
        return new AgencyId(UUID.fromString(key.substring(start, start + 36)));
    }

    /** @throws InvalidObjectKeyException si la cle viole l'une des regles ci-dessus */
    public static void requireValid(String key) {
        if (key == null || key.isEmpty()) {
            throw new InvalidObjectKeyException("cle vide");
        }
        if (key.getBytes(StandardCharsets.UTF_8).length > MAX_LENGTH_BYTES) {
            throw new InvalidObjectKeyException("cle trop longue (plus de " + MAX_LENGTH_BYTES + " octets)");
        }
        if (key.charAt(0) == '/') {
            throw new InvalidObjectKeyException("cle absolue");
        }
        key.codePoints().forEach(codePoint -> {
            if (Character.isISOControl(codePoint)) {
                throw new InvalidObjectKeyException("caractere de controle");
            }
            if (codePoint == '\\') {
                throw new InvalidObjectKeyException("antislash interdit");
            }
        });
        if (key.contains("..")) {
            throw new InvalidObjectKeyException("sequence '..' interdite");
        }
        if (key.contains("//") || key.endsWith("/")) {
            throw new InvalidObjectKeyException("segment vide");
        }
        for (String segment : key.split("/", -1)) {
            if (segment.equals(".")) {
                throw new InvalidObjectKeyException("segment '.' interdit");
            }
        }
        String prefix = key.startsWith(AGENCIES_PREFIX) ? AGENCIES_PREFIX
                : key.startsWith(BRANDING_PREFIX) ? BRANDING_PREFIX : null;
        if (prefix == null) {
            throw new InvalidObjectKeyException("prefixe inconnu (attendu : " + AGENCIES_PREFIX + " ou "
                    + BRANDING_PREFIX + ")");
        }
        int idEnd = prefix.length() + 36;
        if (key.length() <= idEnd + 1 || key.charAt(idEnd) != '/' || !isCanonicalUuid(key.substring(prefix.length(), idEnd))) {
            throw new InvalidObjectKeyException("identifiant d'agence absent ou mal forme apres le prefixe");
        }
    }

    private static String build(String prefix, AgencyId agency, String relativePath) {
        String key = prefix + agency.value() + "/" + (relativePath == null ? "" : relativePath);
        requireValid(key);
        return key;
    }

    private static boolean isCanonicalUuid(String candidate) {
        try {
            return UUID.fromString(candidate).toString().equals(candidate);
        } catch (IllegalArgumentException e) {
            return false;
        }
    }
}
