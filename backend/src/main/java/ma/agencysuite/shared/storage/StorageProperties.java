package ma.agencysuite.shared.storage;

import java.net.URI;
import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Acces au stockage objet S3 (SeaweedFS en local et en recette, offre S3 de l'hebergeur en production).
 *
 * <p>Variables d'environnement : {@code STORAGE_S3_ENDPOINT}, {@code STORAGE_S3_REGION},
 * {@code STORAGE_S3_BUCKET}, {@code STORAGE_S3_ACCESS_KEY}, {@code STORAGE_S3_SECRET_KEY}. Les deux
 * cles n'ont aucune valeur par defaut et ne sont jamais dans le depot (en local : deploy/.env). Toujours
 * des identifiants, y compris en local. {@link #toString()} ne les affiche jamais.
 *
 * @param endpoint adresse du service S3 (acces par chemin, « path-style »)
 * @param verifyBucketOnStartup verifie au demarrage que le compartiment existe (il est cree par
 *        l'initialisation de l'environnement, jamais par l'application) ; desactive seulement par les
 *        tests qui n'utilisent pas le stockage
 */
@ConfigurationProperties("agencysuite.storage")
record StorageProperties(
        @DefaultValue("http://localhost:8333") String endpoint,
        @DefaultValue("us-east-1") String region,
        @DefaultValue("agencysuite") String bucket,
        String accessKey,
        String secretKey,
        @DefaultValue("true") boolean verifyBucketOnStartup,
        @DefaultValue("5s") Duration connectTimeout,
        @DefaultValue("60s") Duration socketTimeout) {

    /**
     * @throws IllegalStateException avec un message sans valeur secrete si la configuration est
     *         incomplete ou mal formee
     */
    void requireConfigured() {
        if (isBlank(accessKey) || isBlank(secretKey)) {
            throw new IllegalStateException("Stockage S3 : STORAGE_S3_ACCESS_KEY et STORAGE_S3_SECRET_KEY sont "
                    + "obligatoires (aucune valeur par defaut). En local, les definir dans deploy/.env "
                    + "(voir deploy/.env.example).");
        }
        if (isBlank(bucket) || isBlank(region) || isBlank(endpoint)) {
            throw new IllegalStateException("Stockage S3 : STORAGE_S3_ENDPOINT, STORAGE_S3_REGION et "
                    + "STORAGE_S3_BUCKET ne peuvent pas etre vides.");
        }
        try {
            URI uri = URI.create(endpoint);
            if (uri.getScheme() == null || uri.getHost() == null) {
                throw new IllegalArgumentException();
            }
        } catch (IllegalArgumentException e) {
            throw new IllegalStateException("Stockage S3 : STORAGE_S3_ENDPOINT n'est pas une adresse valide "
                    + "(attendu : http(s)://hote:port).");
        }
    }

    @Override
    public String toString() {
        return "StorageProperties[endpoint=" + endpoint + ", region=" + region + ", bucket=" + bucket
                + ", accessKey=" + (isBlank(accessKey) ? "<absente>" : "<definie>") + ", secretKey="
                + (isBlank(secretKey) ? "<absente>" : "<definie>") + ", verifyBucketOnStartup="
                + verifyBucketOnStartup + "]";
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }
}
