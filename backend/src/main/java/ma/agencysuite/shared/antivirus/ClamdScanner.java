package ma.agencysuite.shared.antivirus;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Client du démon clamd de ClamAV par le protocole {@code INSTREAM} sur TCP (aucune bibliothèque tierce).
 *
 * <p><b>Protocole</b> (ClamAV 1.5.5, sources {@code clamd/session.c}, {@code clamd/server-th.c} et
 * {@code clamd/scanner.c}, relues le 8 décembre 2026) :
 * <ol>
 *   <li>commande {@code zINSTREAM} suivie d'un octet nul (préfixe {@code z} : la commande et les réponses sont
 *       terminées par {@code \0} ; le préfixe {@code n} utiliserait {@code \n}) ;</li>
 *   <li>le contenu en morceaux : 4 octets de longueur (entier non signé, <b>gros-boutiste</b>, « network byte
 *       order ») puis les données ; un morceau de longueur 0 termine le flux ;</li>
 *   <li>réponse unique, terminée par {@code \0} : {@code stream: OK}, {@code stream: <signature> FOUND} ou
 *       {@code stream: <message> ERROR} ;</li>
 *   <li>si le total dépasse {@code StreamMaxLength} de {@code clamd.conf}, clamd répond
 *       {@code INSTREAM size limit exceeded. ERROR} (sans le préfixe {@code stream:}) et <b>ferme la connexion</b> :
 *       jamais un verdict sain ;</li>
 *   <li>{@code zPING} répond {@code PONG}.</li>
 * </ol>
 *
 * <p><b>Fermé par défaut</b> ({@link VirusScanner}) : seule la réponse exacte {@code stream: OK} donne
 * {@link ScanResult.Clean}. Si la lecture du contenu à analyser échoue, la fin du flux n'est <b>jamais</b> envoyée
 * (clamd analyserait un contenu tronqué et répondrait {@code OK}) : la connexion est fermée et l'erreur remontée.
 *
 * <p>Une connexion par analyse, sans partage entre fils. Le délai de lecture ({@code SO_TIMEOUT}) couvre l'attente
 * de la réponse ; Java n'offre pas de délai d'écriture sur un socket : si clamd cesse de lire, son propre
 * {@code ReadTimeout} (120 s par défaut) ferme la connexion et l'écriture échoue.
 *
 * <p>Journal : verdict, nom de signature et nombre d'octets ; jamais le contenu, jamais un nom de fichier.
 */
final class ClamdScanner implements VirusScanner {

    private static final Logger LOG = LoggerFactory.getLogger(ClamdScanner.class);

    private static final byte[] INSTREAM = "zINSTREAM\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] PING = "zPING\0".getBytes(StandardCharsets.US_ASCII);
    private static final byte[] END_OF_STREAM = {0, 0, 0, 0};

    private static final String REPLY_OK = "stream: OK";
    private static final String REPLY_PREFIX = "stream: ";
    private static final String FOUND_SUFFIX = " FOUND";
    private static final String ERROR_SUFFIX = " ERROR";
    private static final String SIZE_LIMIT_MESSAGE = "size limit exceeded";

    /** Une réponse de clamd tient en quelques dizaines d'octets : au-delà, ce n'est pas clamd. */
    private static final int MAX_REPLY_BYTES = 4096;
    private static final int MAX_SIGNATURE_LENGTH = 200;

    private final String host;
    private final int port;
    private final int connectTimeoutMillis;
    private final int readTimeoutMillis;
    private final int chunkSize;

    ClamdScanner(AntivirusProperties properties) {
        this.host = properties.host();
        this.port = properties.port();
        this.connectTimeoutMillis = Math.toIntExact(properties.connectTimeout().toMillis());
        this.readTimeoutMillis = Math.toIntExact(properties.readTimeout().toMillis());
        this.chunkSize = properties.chunkSize();
    }

    @Override
    public ScanResult scan(InputStream content) {
        Objects.requireNonNull(content, "content");
        try (Socket socket = connect()) {
            OutputStream out = socket.getOutputStream();
            boolean sendFailed = false;
            long total = 0;
            try {
                out.write(INSTREAM);
            } catch (IOException e) {
                throw new AntivirusUnavailableException(AntivirusUnavailableException.CONNECTION_LOST, e);
            }
            // Un seul tampon par analyse : 4 octets de longueur puis les données du morceau
            byte[] frame = new byte[4 + chunkSize];
            while (true) {
                int read;
                try {
                    // readNBytes : 0 seulement en fin de flux (jamais un morceau vide, qui terminerait le flux)
                    read = content.readNBytes(frame, 4, chunkSize);
                } catch (IOException e) {
                    // Pas de morceau final : la connexion se ferme, clamd abandonne (voir la Javadoc de la classe)
                    throw new UncheckedIOException("Lecture du contenu a analyser impossible", e);
                }
                if (read == 0) {
                    break;
                }
                frame[0] = (byte) (read >>> 24);
                frame[1] = (byte) (read >>> 16);
                frame[2] = (byte) (read >>> 8);
                frame[3] = (byte) read;
                try {
                    out.write(frame, 0, 4 + read);
                } catch (IOException e) {
                    // clamd a pu fermer apres « size limit exceeded » : on lit quand meme sa reponse
                    sendFailed = true;
                    break;
                }
                total += read;
            }
            if (!sendFailed) {
                try {
                    out.write(END_OF_STREAM);
                    out.flush();
                } catch (IOException e) {
                    sendFailed = true;
                }
            }
            String reply = readReply(socket);
            ScanResult result = interpret(reply);
            if (sendFailed) {
                // Un verdict apres une ecriture interrompue ne peut pas porter sur tout le contenu
                throw new AntivirusUnavailableException(AntivirusUnavailableException.CONNECTION_LOST);
            }
            if (result instanceof ScanResult.Infected infected) {
                LOG.warn("Antivirus : contenu infecte, signature={}, octets={}", infected.signature(), total);
            } else {
                LOG.debug("Antivirus : contenu sain, octets={}", total);
            }
            return result;
        } catch (IOException e) {
            // Fermeture de la connexion : sans effet sur le verdict deja obtenu ou sur l'erreur deja levee
            throw new AntivirusUnavailableException(AntivirusUnavailableException.CONNECTION_LOST, e);
        }
    }

    @Override
    public boolean ping() {
        try (Socket socket = connect()) {
            socket.getOutputStream().write(PING);
            socket.getOutputStream().flush();
            return "PONG".equals(readReply(socket));
        } catch (IOException | RuntimeException e) {
            LOG.debug("Antivirus : PING sans reponse ({})", e.getClass().getSimpleName());
            return false;
        }
    }

    private Socket connect() {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), connectTimeoutMillis);
            socket.setSoTimeout(readTimeoutMillis);
            return socket;
        } catch (SocketTimeoutException e) {
            closeQuietly(socket);
            throw new AntivirusUnavailableException(AntivirusUnavailableException.TIMEOUT, e);
        } catch (IOException e) {
            closeQuietly(socket);
            throw new AntivirusUnavailableException(AntivirusUnavailableException.CONNECT_FAILED, e);
        }
    }

    /** Lit jusqu'au {@code \0} qui termine la réponse ; une coupure ou un délai dépassé est une erreur. */
    private String readReply(Socket socket) {
        ByteArrayOutputStream reply = new ByteArrayOutputStream();
        try (InputStream in = new BufferedInputStream(socket.getInputStream(), 512)) {
            int b;
            while ((b = in.read()) != -1) {
                if (b == 0) {
                    return reply.toString(StandardCharsets.UTF_8).strip();
                }
                if (reply.size() >= MAX_REPLY_BYTES) {
                    throw new AntivirusUnavailableException(AntivirusUnavailableException.PROTOCOL_ERROR);
                }
                reply.write(b);
            }
        } catch (SocketTimeoutException e) {
            throw new AntivirusUnavailableException(AntivirusUnavailableException.TIMEOUT, e);
        } catch (IOException e) {
            throw new AntivirusUnavailableException(AntivirusUnavailableException.CONNECTION_LOST, e);
        }
        // Fin de connexion sans terminateur : rien recu (coupure) ou reponse tronquee
        throw new AntivirusUnavailableException(reply.size() == 0 ? AntivirusUnavailableException.CONNECTION_LOST
                : AntivirusUnavailableException.PROTOCOL_ERROR);
    }

    /** Interprète la réponse ; tout ce qui n'est pas exactement prévu est une erreur, jamais « sain ». */
    static ScanResult interpret(String reply) {
        if (REPLY_OK.equals(reply)) {
            return ScanResult.CLEAN;
        }
        if (reply.startsWith(REPLY_PREFIX) && reply.endsWith(FOUND_SUFFIX)
                && reply.length() > REPLY_PREFIX.length() + FOUND_SUFFIX.length()) {
            String signature = sanitize(reply.substring(REPLY_PREFIX.length(), reply.length() - FOUND_SUFFIX.length()));
            if (signature.isEmpty()) {
                throw new AntivirusUnavailableException(AntivirusUnavailableException.PROTOCOL_ERROR);
            }
            return new ScanResult.Infected(signature);
        }
        if (reply.endsWith(ERROR_SUFFIX)) {
            if (reply.contains(SIZE_LIMIT_MESSAGE)) {
                throw new AntivirusUnavailableException(AntivirusUnavailableException.SIZE_LIMIT_EXCEEDED);
            }
            throw new AntivirusUnavailableException(AntivirusUnavailableException.SCAN_ERROR);
        }
        throw new AntivirusUnavailableException(AntivirusUnavailableException.PROTOCOL_ERROR);
    }

    /** Garde les caractères ASCII imprimables, 200 au plus : le nom vient du réseau, il est journalisé. */
    private static String sanitize(String signature) {
        StringBuilder clean = new StringBuilder();
        for (int i = 0; i < signature.length() && clean.length() < MAX_SIGNATURE_LENGTH; i++) {
            char c = signature.charAt(i);
            if (c >= 0x20 && c <= 0x7E) {
                clean.append(c);
            }
        }
        return clean.toString().strip();
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
            // rien a faire de plus
        }
    }
}
