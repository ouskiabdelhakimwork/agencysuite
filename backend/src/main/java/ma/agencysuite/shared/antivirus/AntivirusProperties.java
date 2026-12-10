package ma.agencysuite.shared.antivirus;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Accès au démon clamd de ClamAV (aucun secret : le port de clamd n'est jamais publié, seul le réseau
 * interne le joint).
 *
 * <p>Variables d'environnement : {@code CLAMAV_HOST} (défaut {@code localhost}), {@code CLAMAV_PORT} (défaut
 * {@code 3310}). Le délai de lecture couvre l'attente du verdict après l'envoi du contenu : il dépasse le
 * {@code MaxScanTime} de clamd (120 s par défaut) pour que clamd réponde lui-même avant notre abandon.
 *
 * @param host nom ou adresse de clamd
 * @param port port TCP de clamd
 * @param connectTimeout délai d'établissement de la connexion
 * @param readTimeout délai maximal d'attente d'une réponse
 * @param chunkSize taille des morceaux envoyés à clamd, en octets (64 Kio par défaut ; doit rester très
 *        inférieure à {@code StreamMaxLength})
 */
@ConfigurationProperties("agencysuite.antivirus")
record AntivirusProperties(
        @DefaultValue("localhost") String host,
        @DefaultValue("3310") int port,
        @DefaultValue("5s") Duration connectTimeout,
        @DefaultValue("130s") Duration readTimeout,
        @DefaultValue("65536") int chunkSize) {

    AntivirusProperties {
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("CLAMAV_HOST ne peut pas etre vide");
        }
        if (port < 1 || port > 65535) {
            throw new IllegalArgumentException("CLAMAV_PORT doit etre un port TCP (1 a 65535)");
        }
        if (connectTimeout.isNegative() || connectTimeout.isZero() || readTimeout.isNegative() || readTimeout.isZero()) {
            throw new IllegalArgumentException("Les delais de l'antivirus doivent etre positifs");
        }
        if (chunkSize < 1024 || chunkSize > 8 * 1024 * 1024) {
            throw new IllegalArgumentException("La taille des morceaux envoyes a clamd doit etre de 1 Kio a 8 Mio");
        }
    }
}
