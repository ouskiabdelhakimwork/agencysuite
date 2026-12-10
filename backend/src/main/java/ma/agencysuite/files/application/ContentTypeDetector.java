package ma.agencysuite.files.application;

import java.io.IOException;
import java.io.InputStream;

/**
 * Detecte le type reel d'un contenu sur ses <b>premiers octets</b> (jamais d'apres le nom ou le type annonce par le
 * client). Les octets lus pour detecter sont rendus avec le resultat : l'appelant les rejoue en tete du flux, car un
 * flux de requete ne se relit pas.
 *
 * <p>Tout reste en memoire : aucun fichier temporaire, aucune ecriture en clair sur disque.
 */
public interface ContentTypeDetector {

    /**
     * @param body flux du contenu, que l'appelant ferme et qu'il a borne a {@code declaredLength} octets
     * @param declaredLength taille annoncee du contenu : jamais plus d'octets ne sont lus
     * @throws IOException si la lecture du flux echoue
     */
    Detection detect(InputStream body, long declaredLength) throws IOException;

    /**
     * @param mediaType type detecte, en minuscules, sans parametre ; un type generique ({@code application/octet-stream},
     *        {@code application/zip}) quand le contenu n'est pas reconnu ou est refuse par une borne de securite
     * @param head octets deja lus, a rejouer en tete du flux
     */
    record Detection(String mediaType, byte[] head) {
    }
}
