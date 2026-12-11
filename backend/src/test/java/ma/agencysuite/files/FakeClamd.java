package ma.agencysuite.files;

import java.io.IOException;
import ma.agencysuite.shared.antivirus.FakeClamdServer;
import ma.agencysuite.shared.antivirus.FakeClamdServer.Behavior;

/**
 * Faux serveur clamd (lot 1b) partage par les tests du module Fichiers : un seul par JVM, sur un port libre, auquel
 * tous les contextes Spring de test se connectent (meme configuration pour tous, donc contextes reutilises). Chaque
 * test fixe le comportement voulu au debut ({@link #behaving}) ; les tests ne tournent jamais en parallele.
 */
public final class FakeClamd {

    private static FakeClamdServer server;

    private FakeClamd() {
    }

    private static synchronized FakeClamdServer server() {
        if (server == null) {
            try {
                server = new FakeClamdServer();
            } catch (IOException e) {
                throw new IllegalStateException("Faux clamd impossible a demarrer", e);
            }
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                try {
                    server.close();
                } catch (IOException ignored) {
                    // arret de la JVM
                }
            }));
        }
        return server;
    }

    public static int port() {
        return server().port();
    }

    /** Fixe la reponse du faux antivirus aux prochaines analyses ; il repond a {@code PING} (sante, lot 2b). */
    public static void behaving(Behavior behavior) {
        server().behaving(behavior).pingBehaving(new Behavior.Raw("PONG", true));
    }

    /** Antivirus sain : repond {@code OK}. */
    public static void clean() {
        behaving(new Behavior.Ok());
    }

    /** Antivirus qui trouve cette signature. */
    public static void finding(String signature) {
        behaving(new Behavior.Found(signature));
    }

    /** Antivirus indisponible : coupe la connexion sans repondre, aux analyses comme a {@code PING}. */
    public static void down() {
        behaving(new Behavior.CutBeforeReply());
        server().pingBehaving(new Behavior.CutBeforeReply());
    }
}
