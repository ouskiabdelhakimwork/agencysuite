package ma.agencysuite.files.infrastructure;

import java.util.Locale;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Reconnaissance des contraintes des tables du module (migration V14) dans les erreurs de la base. Seule une
 * contrainte nommee est reconnue : toute autre violation reste une erreur imprevue.
 */
public final class FilesConstraints {

    /** Un dossier type par cle et par espace (index unique partiel). */
    public static final String SYSTEM_FOLDER_KEY = "uk_folder_system_key";

    /** Un seul dossier de chaque nom parmi les freres (index unique, racine et espace interne compris). */
    public static final String SIBLING_NAME = "uk_folder_sibling_name";

    /** Une seule ligne de compteur d'espace par agence. */
    public static final String USAGE_PER_AGENCY = "uk_file_storage_usage_agency";

    private FilesConstraints() {
    }

    /**
     * Vrai si l'erreur est la violation de {@value #SYSTEM_FOLDER_KEY} ou de {@value #SIBLING_NAME} : une autre
     * transaction a cree le meme dossier type entre la lecture et l'ecriture (ouvertures simultanees d'un meme
     * espace). Un dossier type est a la racine et porte sa cle pour nom : le meme doublon viole les deux index, et
     * PostgreSQL signale celui qu'il verifie en premier. L'appelant doit donc relire l'espace et refuser si le dossier
     * type manque toujours (un autre dossier de meme nom l'en empeche).
     */
    public static boolean isSystemFolderAlreadyCreated(DataIntegrityViolationException error) {
        return violates(error, SYSTEM_FOLDER_KEY) || violates(error, SIBLING_NAME);
    }

    /** Vrai si l'erreur est la violation de {@value #USAGE_PER_AGENCY} : le compteur de l'agence vient d'etre cree. */
    public static boolean isUsageAlreadyCreated(DataIntegrityViolationException error) {
        return violates(error, USAGE_PER_AGENCY);
    }

    private static boolean violates(DataIntegrityViolationException error, String constraint) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation) {
                String name = violation.getConstraintName();
                return name != null && constraint.equals(name.toLowerCase(Locale.ROOT));
            }
        }
        return false;
    }
}
