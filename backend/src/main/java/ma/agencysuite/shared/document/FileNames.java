package ma.agencysuite.shared.document;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.Collection;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Nom d'un fichier depose : lecture de l'en-tete {@code X-File-Name} et validation.
 *
 * <p>Le nom peut contenir un nom de personne : <b>jamais journalise</b>, jamais dans une cle d'objet, jamais dans un
 * message d'erreur (les exceptions de ce module ne le reprennent pas).
 *
 * <p>Regles : de 1 a 255 caracteres (points de code) apres normalisation NFC ; ni caractere de controle, ni
 * {@code /}, ni {@code \} ; pas seulement des espaces. S'y ajoutent les caracteres Unicode de controle de la
 * direction du texte qui permettent de maquiller une extension ({@code U+202A} a {@code U+202E} et {@code U+2066} a
 * {@code U+2069}) ; les marques gauche-droite et droite-gauche ({@code U+200E}, {@code U+200F}) restent permises (noms
 * en arabe).
 */
public final class FileNames {

    public static final int MAX_LENGTH = 255;

    private FileNames() {
    }

    /**
     * Valeur de l'en-tete {@code X-File-Name} au format de la RFC 5987 : {@code UTF-8''<pourcentage-encode>} (la langue,
     * entre les deux apostrophes, est ignoree). Un nom brut non encode est refuse : un en-tete HTTP ne transporte
     * pas de façon fiable autre chose que de l'ASCII.
     *
     * @return le nom decode, non normalise ni valide (voir {@link #normalize})
     * @throws InvalidFileNameException si l'en-tete est absent, mal forme ou n'est pas de l'UTF-8 valide
     */
    public static String fromHeader(String headerValue) {
        if (headerValue == null || headerValue.isBlank()) {
            throw new InvalidFileNameException("en-tete absent");
        }
        int first = headerValue.indexOf('\'');
        int second = first < 0 ? -1 : headerValue.indexOf('\'', first + 1);
        if (first < 0 || second < 0 || !"UTF-8".equalsIgnoreCase(headerValue.substring(0, first))) {
            throw new InvalidFileNameException("format RFC 5987 UTF-8 attendu");
        }
        String encoded = headerValue.substring(second + 1);
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(encoded.length());
        for (int i = 0; i < encoded.length(); i++) {
            char c = encoded.charAt(i);
            if (c == '%') {
                boolean complete = i + 2 < encoded.length();
                int high = complete ? Character.digit(encoded.charAt(i + 1), 16) : -1;
                int low = complete ? Character.digit(encoded.charAt(i + 2), 16) : -1;
                if (high < 0 || low < 0) {
                    throw new InvalidFileNameException("encodage en pourcentage invalide");
                }
                bytes.write(high * 16 + low);
                i += 2;
            } else if (c > 0x20 && c < 0x7F) {
                bytes.write(c);
            } else {
                throw new InvalidFileNameException("caractere brut non encode");
            }
        }
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(bytes.toByteArray()))
                    .toString();
        } catch (CharacterCodingException e) {
            throw new InvalidFileNameException("UTF-8 invalide");
        }
    }

    /**
     * Nom normalise en NFC, ou refus.
     *
     * @throws InvalidFileNameException si le nom viole l'une des regles de la classe
     */
    public static String normalize(String name) {
        if (name == null) {
            throw new InvalidFileNameException("nom absent");
        }
        String nfc = Normalizer.normalize(name, Normalizer.Form.NFC);
        int length = nfc.codePointCount(0, nfc.length());
        if (length < 1 || length > MAX_LENGTH) {
            throw new InvalidFileNameException("longueur hors de 1 a " + MAX_LENGTH + " caracteres");
        }
        if (nfc.isBlank()) {
            throw new InvalidFileNameException("nom vide");
        }
        for (int i = 0; i < nfc.length(); ) {
            int codePoint = nfc.codePointAt(i);
            if (Character.isISOControl(codePoint) || isBidiSpoofing(codePoint)) {
                throw new InvalidFileNameException("caractere de controle");
            }
            if (codePoint == '/' || codePoint == '\\') {
                throw new InvalidFileNameException("separateur de chemin");
            }
            i += Character.charCount(codePoint);
        }
        return nfc;
    }

    /**
     * Nom a donner a un fichier qu'on remet dans un dossier ou {@code existing} contient deja des noms : {@code name} tel
     * quel s'il est libre, sinon {@code name} avec le suffixe {@code " (2)"}, {@code " (3)"}... avant l'extension
     * (par exemple {@code rapport.pdf} puis {@code rapport (2).pdf}). La comparaison ignore la casse (un poste
     * Windows ou macOS confondrait {@code A.pdf} et {@code a.pdf}). Le resultat reste dans la limite de
     * {@value #MAX_LENGTH} caracteres : c'est le nom sans extension qui est raccourci.
     */
    public static String uniqueName(String name, Collection<String> existing) {
        Set<String> taken = new HashSet<>();
        for (String other : existing) {
            taken.add(other.toLowerCase(Locale.ROOT));
        }
        if (!taken.contains(name.toLowerCase(Locale.ROOT))) {
            return name;
        }
        int dot = name.lastIndexOf('.');
        String extension = dot > 0 && dot < name.length() - 1 ? name.substring(dot) : "";
        String base = extension.isEmpty() ? name : name.substring(0, dot);
        // Une extension demesuree (pathologique) ne laisse pas de place pour le suffixe : elle n'est alors plus separee
        if (extension.codePointCount(0, extension.length()) > MAX_LENGTH - 16) {
            base = name;
            extension = "";
        }
        for (int number = 2; ; number++) {
            String suffix = " (" + number + ")";
            int room = MAX_LENGTH - suffix.length() - extension.codePointCount(0, extension.length());
            int keep = Math.min(room, base.codePointCount(0, base.length()));
            String candidate = base.substring(0, base.offsetByCodePoints(0, keep)) + suffix + extension;
            if (!taken.contains(candidate.toLowerCase(Locale.ROOT))) {
                return candidate;
            }
        }
    }

    /** Extension en minuscules (apres le dernier point), vide si le nom n'en a pas. */
    public static String extension(String name) {
        int dot = name.lastIndexOf('.');
        return dot < 0 || dot == name.length() - 1 ? "" : name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    /** Vrai pour un caractere qui inverse ou isole le sens du texte et peut maquiller une valeur affichee. */
    public static boolean isBidiSpoofing(int codePoint) {
        return (codePoint >= 0x202A && codePoint <= 0x202E) || (codePoint >= 0x2066 && codePoint <= 0x2069);
    }
}
