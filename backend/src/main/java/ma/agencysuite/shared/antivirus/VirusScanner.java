package ma.agencysuite.shared.antivirus;

import java.io.InputStream;
import java.io.UncheckedIOException;

/**
 * Analyse antivirus d'un contenu (ADR-12, étape 6 lot 1b). Aucun type du protocole ni de la bibliothèque
 * dans la signature : l'implémentation actuelle parle au démon clamd de ClamAV ({@link ClamdScanner}).
 *
 * <p><b>Fermé par défaut</b> : le seul résultat « sain » est la réponse explicite {@code OK} de l'antivirus.
 * Toute coupure, tout délai dépassé, toute réponse inattendue ou toute erreur de l'antivirus lève
 * {@link AntivirusUnavailableException} ; jamais {@link ScanResult.Clean} par défaut. Un fichier dont
 * l'analyse n'a pas abouti reste donc en quarantaine.
 *
 * <p>Les contenus passent en flux, jamais en entier en mémoire. Rien du contenu ni d'un nom de fichier n'est
 * journalisé.
 */
public interface VirusScanner {

    /**
     * Analyse le contenu jusqu'à sa fin. Le flux appartient à l'appelant, qui le ferme.
     *
     * @throws AntivirusUnavailableException si l'antivirus est injoignable, trop lent, refuse le contenu
     *         (taille limite dépassée) ou répond autre chose qu'un verdict clair
     * @throws UncheckedIOException si la <b>lecture du contenu</b> échoue : l'analyse est alors abandonnée
     *         sans que clamd reçoive la fin du flux (un contenu tronqué ne doit jamais être déclaré sain)
     */
    ScanResult scan(InputStream content);

    /**
     * Vrai si l'antivirus répond à la commande {@code PING} (réponse {@code PONG}). Ne lève jamais
     * d'exception : toute erreur donne {@code false}. Servira à l'indicateur de santé (lot 2).
     */
    boolean ping();
}
