package ma.agencysuite.dataexchange.infrastructure;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Reglages de l'export Excel des listes (US-305). {@code maxRows} : lignes au plus par export (le classeur est construit
 * en memoire, sans objet par cellule : une dizaine de Mio de tas en plus des lignes lues, mesure pour 10 000
 * voyageurs de 15 colonnes, voir le compte rendu du lot 7c). {@code waitTimeout} : attente au plus d'un export qui trouve
 * un autre en cours, avant la reponse 503 {@code export-busy}. {@code retryAfter} : valeur de {@code Retry-After}.
 */
@ConfigurationProperties("agencysuite.exports")
public record ExportProperties(
        @DefaultValue("10000") int maxRows,
        @DefaultValue("10s") Duration waitTimeout,
        @DefaultValue("10s") Duration retryAfter) {

    public ExportProperties {
        if (maxRows < 1 || maxRows > 10_000) {
            throw new IllegalArgumentException("agencysuite.exports.max-rows doit etre de 1 a 10000");
        }
        if (waitTimeout.isNegative() || waitTimeout.compareTo(Duration.ofSeconds(10)) > 0) {
            throw new IllegalArgumentException("agencysuite.exports.wait-timeout doit etre de 0 a 10 secondes");
        }
        if (retryAfter.isNegative() || retryAfter.isZero()) {
            throw new IllegalArgumentException("agencysuite.exports.retry-after doit etre positif");
        }
    }
}
