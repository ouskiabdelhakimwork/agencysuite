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

    /** Un dossier a pour parent un dossier de la meme agence (cle etrangere composee). */
    public static final String FOLDER_PARENT = "fk_folder_parent_same_agency";

    /** Un fichier est dans un dossier de la meme agence (cle etrangere composee). */
    public static final String FILE_FOLDER = "fk_stored_file_folder_same_agency";

    private FilesConstraints() {
    }

    /**
     * Vrai si l'erreur est la violation de {@value #SIBLING_NAME} : un dossier de meme nom existe deja parmi les freres
     * (creation, renommage ou deplacement). Pour un dossier d'utilisateur uniquement : la creation de l'arborescence type
     * se sert de {@link #isSystemFolderAlreadyCreated}.
     */
    public static boolean isSiblingNameTaken(DataIntegrityViolationException error) {
        return violates(error, SIBLING_NAME);
    }

    /**
     * Vrai si l'erreur est la violation de {@value #FOLDER_PARENT} ou de {@value #FILE_FOLDER}, deux cles etrangeres
     * entre un dossier et ce qui s'y rattache : l'ecriture d'un fichier ou d'un sous-dossier vers un dossier qui vient
     * d'etre supprime (suppression simultanee : le dossier est introuvable), ou la suppression d'un dossier dans lequel un
     * fichier ou un sous-dossier vient d'arriver (le dossier n'est plus vide).
     */
    public static boolean isFolderReference(DataIntegrityViolationException error) {
        return violates(error, FOLDER_PARENT) || violates(error, FILE_FOLDER);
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
