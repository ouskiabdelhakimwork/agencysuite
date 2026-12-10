package ma.agencysuite.files.application;

import java.io.IOException;
import java.io.InputStream;
import ma.agencysuite.files.application.FilesException.TooLarge;

/**
 * Compte les octets lus dans le corps d'une requete et coupe au-dela de la taille annoncee ({@code Content-Length}) :
 * ne livre jamais plus que {@code declaredLength} octets. Si le flux en contient encore apres la longueur annoncee (un
 * client qui ment sur la taille, ou un conteneur qui ne borne pas lui-meme le corps), la lecture echoue avec
 * {@link TooLarge} (413) au lieu de laisser passer des octets non comptes dans le quota.
 *
 * <p>Un flux <b>plus court</b> que l'annonce n'est pas detecte ici : c'est le chiffrement, qui attend exactement la
 * longueur annoncee, qui echoue (rien n'est stocke). Ne ferme pas le flux d'origine, qui appartient a l'appelant.
 */
final class DeclaredLengthInputStream extends InputStream {

    private final InputStream delegate;
    private final long declaredLength;
    private final long maxBytes;
    private long delivered;

    /**
     * @param declaredLength taille annoncee, en octets
     * @param maxBytes limite de taille du produit, reprise dans l'erreur 413
     */
    DeclaredLengthInputStream(InputStream delegate, long declaredLength, long maxBytes) {
        this.delegate = delegate;
        this.declaredLength = declaredLength;
        this.maxBytes = maxBytes;
    }

    @Override
    public int read() throws IOException {
        if (delivered >= declaredLength) {
            return probeEnd();
        }
        int value = delegate.read();
        if (value >= 0) {
            delivered++;
        }
        return value;
    }

    @Override
    public int read(byte[] target, int offset, int length) throws IOException {
        if (length == 0) {
            return 0;
        }
        if (delivered >= declaredLength) {
            return probeEnd();
        }
        int read = delegate.read(target, offset, (int) Math.min(length, declaredLength - delivered));
        if (read > 0) {
            delivered += read;
        }
        return read;
    }

    /** La longueur annoncee est atteinte : le flux doit etre fini ; un octet de plus est une taille mensongere. */
    private int probeEnd() throws IOException {
        if (delegate.read() != -1) {
            throw new TooLarge(maxBytes);
        }
        return -1;
    }

    /** Octets livres jusqu'ici. */
    long delivered() {
        return delivered;
    }
}
