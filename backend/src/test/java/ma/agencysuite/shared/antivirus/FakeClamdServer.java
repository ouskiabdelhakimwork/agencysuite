package ma.agencysuite.shared.antivirus;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Faux serveur clamd pour les tests : un petit serveur TCP qui suit le protocole {@code INSTREAM} (commande
 * {@code zINSTREAM\0}, morceaux précédés de leur longueur sur 4 octets gros-boutiste, morceau vide final) et
 * répond selon un {@link Behavior}. Il enregistre ce qu'il reçoit (taille des morceaux, octets de longueur
 * bruts, fin du flux reçue ou non) pour que les tests vérifient le client.
 */
public final class FakeClamdServer implements AutoCloseable {

    /** Ce que le faux clamd répond après avoir reçu le flux. */
    public sealed interface Behavior {
        /** {@code stream: OK}. */
        record Ok() implements Behavior {
        }

        /** {@code stream: <signature> FOUND}. */
        record Found(String signature) implements Behavior {
        }

        /** {@code stream: <message> ERROR}. */
        record Error(String message) implements Behavior {
        }

        /** Réponse brute (sans terminateur ajouté si {@code terminated} est faux). */
        record Raw(String reply, boolean terminated) implements Behavior {
        }

        /** Dépassement : à la réception d'un morceau qui dépasse {@code maxBytes}, répond l'erreur et ferme. */
        record SizeLimit(long maxBytes) implements Behavior {
        }

        /** Ferme la connexion après avoir lu {@code afterBytes} octets de données, sans rien répondre. */
        record CutMidway(long afterBytes) implements Behavior {
        }

        /** Lit tout le flux puis ferme sans répondre. */
        record CutBeforeReply() implements Behavior {
        }

        /** Lit tout le flux puis ne répond jamais (le client doit expirer). */
        record Silent() implements Behavior {
        }

        /** Signale l'arrivée, attend le feu vert du test, puis répond {@code stream: OK}. */
        record Gate(CountDownLatch arrived, CountDownLatch release) implements Behavior {
        }
    }

    /** Une connexion reçue. */
    static final class Session {
        final CountDownLatch finished = new CountDownLatch(1);
        volatile String command = "";
        final List<Integer> chunkSizes = new CopyOnWriteArrayList<>();
        /** Les 4 octets de longueur du premier morceau, tels que reçus. */
        volatile byte[] firstLengthBytes;
        volatile boolean endOfStreamReceived;
        final ByteArrayOutputStream content = new ByteArrayOutputStream();

        byte[] content() {
            synchronized (content) {
                return content.toByteArray();
            }
        }

        boolean awaitFinished() throws InterruptedException {
            return finished.await(10, TimeUnit.SECONDS);
        }
    }

    private final ServerSocket server;
    private final List<Session> sessions = new CopyOnWriteArrayList<>();
    private volatile Behavior behavior = new Behavior.Ok();
    private volatile Behavior ping = new Behavior.Raw("PONG", true);
    private final Thread acceptor;

    public FakeClamdServer() throws IOException {
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        acceptor = Thread.ofVirtual().name("fake-clamd").start(this::acceptLoop);
    }

    public int port() {
        return server.getLocalPort();
    }

    public FakeClamdServer behaving(Behavior behavior) {
        this.behavior = behavior;
        return this;
    }

    /** Réponse à {@code zPING} : {@code Raw} pour répondre ce texte, {@code Silent} pour ne rien répondre. */
    public FakeClamdServer pingBehaving(Behavior ping) {
        this.ping = ping;
        return this;
    }

    List<Session> sessions() {
        return new ArrayList<>(sessions);
    }

    Session onlySession() throws InterruptedException {
        for (int i = 0; i < 100 && sessions.isEmpty(); i++) {
            Thread.sleep(50);
        }
        Session session = sessions.get(0);
        if (!session.awaitFinished()) {
            throw new IllegalStateException("La session du faux clamd ne s'est pas terminee");
        }
        return session;
    }

    @Override
    public void close() throws IOException {
        server.close();
    }

    private void acceptLoop() {
        while (!server.isClosed()) {
            try {
                Socket socket = server.accept();
                Session session = new Session();
                sessions.add(session);
                Thread.ofVirtual().start(() -> handle(socket, session));
            } catch (IOException e) {
                return;
            }
        }
    }

    private void handle(Socket socket, Session session) {
        try (socket) {
            socket.setSoTimeout(15_000);
            DataInputStream in = new DataInputStream(socket.getInputStream());
            OutputStream out = socket.getOutputStream();
            String command = readCommand(in);
            session.command = command;
            if ("zPING".equals(command)) {
                reply(out, ping);
                return;
            }
            if (!"zINSTREAM".equals(command)) {
                reply(out, new Behavior.Raw("UNKNOWN COMMAND", true));
                return;
            }
            long total = 0;
            while (true) {
                byte[] header = new byte[4];
                in.readFully(header);
                if (session.firstLengthBytes == null) {
                    session.firstLengthBytes = header.clone();
                }
                long length = ((header[0] & 0xFFL) << 24) | ((header[1] & 0xFFL) << 16) | ((header[2] & 0xFFL) << 8)
                        | (header[3] & 0xFFL);
                if (length == 0) {
                    session.endOfStreamReceived = true;
                    break;
                }
                if (behavior instanceof Behavior.SizeLimit limit && total + length > limit.maxBytes()) {
                    reply(out, new Behavior.Raw("INSTREAM size limit exceeded. ERROR", true));
                    // Comme clamd : on ferme, mais on vide d'abord ce que le client envoie encore pour que la
                    // reponse ne soit pas perdue par une reinitialisation de la connexion
                    socket.shutdownOutput();
                    drain(in);
                    return;
                }
                byte[] data = new byte[(int) length];
                in.readFully(data);
                session.chunkSizes.add((int) length);
                synchronized (session.content) {
                    session.content.write(data);
                }
                total += length;
                if (behavior instanceof Behavior.CutMidway cut && total >= cut.afterBytes()) {
                    return;
                }
            }
            reply(out, behavior);
        } catch (EOFException e) {
            // le client a ferme sans terminer le flux : session.endOfStreamReceived reste faux
        } catch (IOException e) {
            // connexion coupee ou expiree : idem
        } finally {
            session.finished.countDown();
        }
    }

    private static String readCommand(DataInputStream in) throws IOException {
        ByteArrayOutputStream command = new ByteArrayOutputStream();
        int b;
        while ((b = in.read()) > 0) {
            command.write(b);
        }
        return command.toString(StandardCharsets.US_ASCII);
    }

    private static void drain(DataInputStream in) {
        byte[] sink = new byte[8192];
        try {
            while (in.read(sink) >= 0) {
                // on jette
            }
        } catch (IOException e) {
            // fin de la connexion
        }
    }

    private static void reply(OutputStream out, Behavior behavior) throws IOException {
        switch (behavior) {
            case Behavior.Ok ok -> write(out, "stream: OK", true);
            case Behavior.Found found -> write(out, "stream: " + found.signature() + " FOUND", true);
            case Behavior.Error error -> write(out, "stream: " + error.message() + " ERROR", true);
            case Behavior.Raw raw -> write(out, raw.reply(), raw.terminated());
            case Behavior.SizeLimit limit -> write(out, "stream: OK", true);
            case Behavior.CutMidway cut -> {
                // la connexion est deja fermee par l'appelant
            }
            case Behavior.CutBeforeReply cut -> {
                // ferme sans repondre (fin de la methode appelante)
            }
            case Behavior.Gate gate -> {
                gate.arrived().countDown();
                try {
                    gate.release().await(20, java.util.concurrent.TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                write(out, "stream: OK", true);
            }
            case Behavior.Silent silent -> {
                try {
                    Thread.sleep(30_000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
        }
    }

    private static void write(OutputStream out, String text, boolean terminated) throws IOException {
        out.write(text.getBytes(StandardCharsets.UTF_8));
        if (terminated) {
            out.write(0);
        }
        out.flush();
    }
}
