package ma.agencysuite.shared.crypto;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import ma.agencysuite.shared.tenant.AgencyId;

/**
 * Lit un clair en flux et fournit le contenu chiffré en flux : adapte le chiffrement « on écrit »
 * ({@link AgencyCipher#encryptingStream}) à l'envoi S3 « on lit ». Aucun fil, aucun fichier temporaire :
 * chaque lecture alimente le chiffrement par blocs de 64 Kio, et la mémoire reste bornée à environ deux
 * segments de 1 Mio (le segment en cours de remplissage et le segment chiffré en attente de lecture),
 * quelle que soit la taille du contenu.
 *
 * <p>Le clair doit faire exactement la longueur annoncée : plus court ou plus long est une
 * {@link IOException} (l'envoi échoue, rien n'est enregistré), car la taille chiffrée est annoncée au
 * stockage avant l'envoi. Ne ferme pas le flux du clair, qui appartient à l'appelant.
 */
final class EncryptingInputStream extends InputStream {

    private static final int CHUNK = 64 * 1024;

    private final InputStream plaintext;
    private final OutputStream encrypting;
    private final PendingBytes pending;
    private final byte[] chunk = new byte[CHUNK];
    private long remaining;
    private boolean finished;
    private boolean closed;

    private EncryptingInputStream(InputStream plaintext, long plaintextLength, OutputStream encrypting,
            PendingBytes pending) {
        this.plaintext = plaintext;
        this.remaining = plaintextLength;
        this.encrypting = encrypting;
        this.pending = pending;
    }

    static EncryptingInputStream open(AgencyCipher cipher, AgencyId agency, String objectKey, InputStream plaintext,
            long plaintextLength) throws IOException {
        if (plaintextLength < 0) {
            throw new IllegalArgumentException("Longueur negative");
        }
        PendingBytes pending = new PendingBytes();
        OutputStream encrypting = cipher.encryptingStream(agency, objectKey, pending);
        return new EncryptingInputStream(plaintext, plaintextLength, encrypting, pending);
    }

    @Override
    public int read() throws IOException {
        byte[] one = new byte[1];
        int n = read(one, 0, 1);
        return n < 0 ? -1 : one[0] & 0xFF;
    }

    @Override
    public int read(byte[] target, int offset, int length) throws IOException {
        if (closed) {
            throw new IOException("Flux ferme");
        }
        if (length == 0) {
            return 0;
        }
        while (pending.isEmpty()) {
            if (finished) {
                return -1;
            }
            pump();
        }
        return pending.drainTo(target, offset, length);
    }

    @Override
    public void close() {
        closed = true;
    }

    /** Chiffre le bloc suivant ; à la fin du clair, vérifie la longueur et écrit le dernier segment. */
    private void pump() throws IOException {
        if (remaining == 0) {
            if (plaintext.read() != -1) {
                throw new IOException("Le contenu est plus long que la taille annoncee");
            }
            encrypting.close();
            finished = true;
            return;
        }
        int read = plaintext.read(chunk, 0, (int) Math.min(CHUNK, remaining));
        if (read < 0) {
            throw new IOException("Le contenu est plus court que la taille annoncee");
        }
        encrypting.write(chunk, 0, read);
        remaining -= read;
    }

    /** Octets chiffrés produits et pas encore lus. */
    private static final class PendingBytes extends OutputStream {

        private byte[] data = new byte[8192];
        private int start;
        private int end;

        boolean isEmpty() {
            return start == end;
        }

        int drainTo(byte[] target, int offset, int length) {
            int n = Math.min(length, end - start);
            System.arraycopy(data, start, target, offset, n);
            start += n;
            return n;
        }

        @Override
        public void write(int b) {
            write(new byte[] {(byte) b}, 0, 1);
        }

        @Override
        public void write(byte[] source, int offset, int length) {
            if (start == end) {
                start = 0;
                end = 0;
            }
            if (end + length > data.length) {
                byte[] bigger = new byte[Math.max(data.length * 2, end - start + length)];
                System.arraycopy(data, start, bigger, 0, end - start);
                end -= start;
                start = 0;
                data = bigger;
            }
            System.arraycopy(source, offset, data, end, length);
            end += length;
        }
    }
}
