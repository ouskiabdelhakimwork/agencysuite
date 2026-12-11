package ma.agencysuite.shared.storage;

import java.net.URI;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.awscore.retry.AwsRetryStrategy;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.http.apache5.Apache5HttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

/**
 * Client S3 et {@link ObjectStorage} de l'application.
 *
 * <ul>
 *   <li>Acces « path-style » ({@code http://hote:port/compartiment/cle}), requis par SeaweedFS ;</li>
 *   <li>sommes de controle {@code WHEN_REQUIRED} : le SDK n'ajoute plus par defaut (depuis 2.30) de somme
 *       CRC32 en bande-annonce aux requetes, que les stockages compatibles S3 tiers gerent mal (guide du
 *       SDK, « Data integrity protection with checksums ») ;</li>
 *   <li>identifiants statiques fournis par la configuration : jamais de chaine de recherche d'identifiants
 *       du SDK (variables AWS_*, fichiers du poste) qui ferait dependre l'application de la machine.</li>
 * </ul>
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(StorageProperties.class)
class StorageConfiguration {

    @Bean(destroyMethod = "close")
    ObjectStorage objectStorage(StorageProperties properties) {
        S3ObjectStorage storage = create(properties);
        if (properties.verifyBucketOnStartup()) {
            try {
                storage.verifyBucket();
            } catch (RuntimeException e) {
                storage.close();
                throw e;
            }
        }
        return storage;
    }

    /** Contributeur « storage » de {@code /actuator/health} (nom du bean sans le suffixe {@code HealthIndicator}). */
    @Bean
    StorageHealthIndicator storageHealthIndicator(ObjectStorage storage) {
        return new StorageHealthIndicator(storage);
    }

    /** Stockage S3 de ces proprietes : un client avec reessais (lectures) et un sans reessai (envois). */
    static S3ObjectStorage create(StorageProperties properties) {
        properties.requireConfigured();
        S3Client client = builder(properties).build();
        S3Client uploadClient = builder(properties)
                .overrideConfiguration(override -> override.retryStrategy(AwsRetryStrategy.doNotRetry()))
                .build();
        return new S3ObjectStorage(client, uploadClient, properties.bucket());
    }

    private static S3ClientBuilder builder(StorageProperties properties) {
        return S3Client.builder()
                .endpointOverride(URI.create(properties.endpoint()))
                .region(Region.of(properties.region()))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(properties.accessKey(), properties.secretKey())))
                .forcePathStyle(true)
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED)
                .httpClientBuilder(Apache5HttpClient.builder()
                        .connectionTimeout(properties.connectTimeout())
                        .socketTimeout(properties.socketTimeout()));
    }
}
