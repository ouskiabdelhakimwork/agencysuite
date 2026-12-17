package ma.agencysuite.files.application;

import java.util.Map;
import java.util.Set;
import ma.agencysuite.files.application.FilesException.TypeRejected;
import ma.agencysuite.files.application.FilesException.TypeRejection;
import ma.agencysuite.shared.document.FileNames;
import ma.agencysuite.shared.document.OoxmlClassifier;

/**
 * Liste blanche des types de fichiers acceptes au depot (CDC 6.2). Le type est celui <b>detecte sur le contenu</b>
 * ({@link ContentTypeDetector}) ; l'extension du nom doit lui correspondre.
 *
 * <p>Acceptes : PDF, JPEG, PNG, HEIC et HEIF, Word {@code .docx}, Excel {@code .xlsx}, texte brut et CSV. Tout le reste
 * est refuse (415), notamment SVG, HTML, executables, archives, documents avec macros ({@code .docm}, {@code .xlsm},
 * ou tout document declarant un projet VBA), anciens formats Office binaires ({@code .doc}, {@code .xls}...) et
 * tout contenu non reconnu. Le CSV n'a pas de signature : il est detecte comme texte brut ({@code text/plain}), et
 * {@code .csv} comme {@code .txt} sont acceptes pour ce type.
 */
public final class FileTypePolicy {

    private static final Map<String, Set<String>> ALLOWED = Map.of(
            "application/pdf", Set.of("pdf"),
            "image/jpeg", Set.of("jpg", "jpeg"),
            "image/png", Set.of("png"),
            "image/heic", Set.of("heic", "heif"),
            "image/heif", Set.of("heif", "heic"),
            OoxmlClassifier.DOCX, Set.of("docx"),
            OoxmlClassifier.XLSX, Set.of("xlsx"),
            "text/plain", Set.of("txt", "csv"),
            "text/csv", Set.of("csv"));

    private static final Set<String> MACRO_TYPES = Set.of(OoxmlClassifier.DOCM, OoxmlClassifier.XLSM,
            OoxmlClassifier.VBA_PROJECT);

    private FileTypePolicy() {
    }

    /** Types acceptes (pour les tests et la documentation), dans un ordre quelconque. */
    public static Set<String> acceptedTypes() {
        return ALLOWED.keySet();
    }

    /**
     * Verifie le type detecte et l'extension du nom (deja normalise).
     *
     * @return le type a enregistrer (celui detecte)
     * @throws TypeRejected si le type n'est pas dans la liste blanche (raison {@code NOT_ALLOWED} ou {@code MACROS}), ou
     *         si l'extension ne correspond pas au type detecte (raison {@code EXTENSION_MISMATCH})
     */
    public static String check(String detectedType, String fileName) {
        if (MACRO_TYPES.contains(detectedType)) {
            throw new TypeRejected(TypeRejection.MACROS);
        }
        Set<String> extensions = ALLOWED.get(detectedType);
        if (extensions == null) {
            throw new TypeRejected(TypeRejection.NOT_ALLOWED);
        }
        if (!extensions.contains(FileNames.extension(fileName))) {
            throw new TypeRejected(TypeRejection.EXTENSION_MISMATCH);
        }
        return detectedType;
    }
}
