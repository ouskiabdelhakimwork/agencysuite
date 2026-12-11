package ma.agencysuite.shared.storage;

import java.io.InputStream;

/**
 * Acces au stockage objet (compatible S3), sans aucun type du SDK dans sa signature (ADR-09).
 *
 * <p>Les cles sont construites par l'appelant avec {@link ObjectKeys} (prefixe {@code agencies/<agence>/}
 * ou {@code branding/<agence>/}) ; chaque methode refuse une cle invalide avec
 * {@link InvalidObjectKeyException}. Les contenus passent toujours en flux, jamais en entier en
 * memoire. Aucune URL pre-signee : le stockage n'est jamais expose, les fichiers sont servis par le
 * backend (ADR-09, revision du 07/12).
 *
 * <p>Les contenus de fichiers d'agence se lisent et s'ecrivent par {@code EncryptedObjectStore}
 * (shared.crypto), qui chiffre avec la cle de l'agence : cette interface ne chiffre rien.
 *
 * <p>Toute erreur du stockage devient une {@link StorageException}.
 */
public interface ObjectStorage {

    /**
     * Ecrit (ou remplace) l'objet. Exactement {@code contentLength} octets sont lus dans
     * {@code content}, que l'appelant ferme.
     */
    void put(String key, InputStream content, long contentLength);

    /**
     * Flux du contenu de l'objet, a fermer par l'appelant (meme apres une lecture partielle).
     *
     * @throws ObjectNotFoundException si l'objet n'existe pas
     */
    InputStream get(String key);

    /** Supprime l'objet ; sans effet s'il n'existe pas. */
    void delete(String key);

    boolean exists(String key);

    /**
     * Vrai si le stockage repond et que le compartiment est accessible (indicateur de sante, etape 6 lot 2b). Ne leve
     * <b>jamais</b> d'exception : toute erreur ou tout delai (quelques secondes) donne {@code false}. Ne journalise ni
     * secret ni cle d'objet.
     */
    boolean isAvailable();
}
