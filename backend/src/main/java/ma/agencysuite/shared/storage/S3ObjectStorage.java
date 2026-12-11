package ma.agencysuite.shared.storage;

import java.io.InputStream;
import java.time.Duration;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import software.amazon.awssdk.core.exception.SdkException;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadBucketRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.S3Exception;

/**
 * {@link ObjectStorage} sur le SDK AWS pour Java v2 (client synchrone).
 *
 * <p>Deux clients S3 : celui des lectures, suppressions et verifications reessaie les erreurs passageres
 * (strategie par defaut du SDK) ; celui des envois ne reessaie jamais. Un flux d'envoi ne se relit pas
 * (le SDK ne sait rejouer que les 128 premiers Kio) : sans cela, une erreur passagere au premier essai
 * ressortirait en {@code IllegalStateException} opaque au lieu de l'erreur reelle. Rejouer un envoi est
 * l'affaire de l'appelant, qui peut refournir le contenu.
 *
 * <p>Journalisation des erreurs : operation, statut HTTP, code d'erreur S3 et identifiant de requete
 * seulement. Jamais la cle d'acces, ni le contenu, ni la cle d'objet.
 */
class S3ObjectStorage implements ObjectStorage, AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(S3ObjectStorage.class);

    /** Delai total de la verification de sante : un stockage muet ne retient pas l'endpoint de sante. */
    private static final Duration HEALTH_TIMEOUT = Duration.ofSeconds(3);

    private final S3Client client;
    private final S3Client uploadClient;
    private final String bucket;

    S3ObjectStorage(S3Client client, S3Client uploadClient, String bucket) {
        this.client = Objects.requireNonNull(client, "client");
        this.uploadClient = Objects.requireNonNull(uploadClient, "uploadClient");
        this.bucket = Objects.requireNonNull(bucket, "bucket");
    }

    @Override
    public void close() {
        client.close();
        if (uploadClient != client) {
            uploadClient.close();
        }
    }

    /**
     * Verifie que le compartiment existe et que l'identite configuree y a acces. Le compartiment est
     * cree par l'initialisation de l'environnement (deploy/), pas par l'application.
     *
     * @throws StorageException avec un message sans secret
     */
    void verifyBucket() {
        try {
            client.headBucket(HeadBucketRequest.builder().bucket(bucket).build());
        } catch (S3Exception e) {
            LOG.error("Compartiment S3 inaccessible : statut={}, code={}", e.statusCode(), errorCode(e));
            throw new StorageException("Le compartiment S3 \"" + bucket + "\" est inaccessible (statut HTTP "
                    + e.statusCode() + "). Verifiez qu'il a ete cree par l'initialisation de l'environnement "
                    + "(deploy/README.md) et que STORAGE_S3_ACCESS_KEY / STORAGE_S3_SECRET_KEY correspondent a "
                    + "l'identite S3 du serveur.");
        } catch (SdkException e) {
            LOG.error("Stockage S3 injoignable : {}", e.getClass().getSimpleName());
            throw new StorageException("Le stockage S3 est injoignable. Verifiez STORAGE_S3_ENDPOINT et que le "
                    + "service SeaweedFS est demarre.", e);
        }
    }

    @Override
    public void put(String key, InputStream content, long contentLength) {
        ObjectKeys.requireValid(key);
        Objects.requireNonNull(content, "content");
        if (contentLength < 0) {
            throw new IllegalArgumentException("Longueur du contenu negative");
        }
        try {
            uploadClient.putObject(PutObjectRequest.builder().bucket(bucket).key(key).contentLength(contentLength).build(),
                    RequestBody.fromInputStream(content, contentLength));
        } catch (SdkException e) {
            throw failure("put", e);
        }
    }

    @Override
    public InputStream get(String key) {
        ObjectKeys.requireValid(key);
        try {
            return client.getObject(GetObjectRequest.builder().bucket(bucket).key(key).build());
        } catch (NoSuchKeyException e) {
            throw new ObjectNotFoundException();
        } catch (SdkException e) {
            throw failure("get", e);
        }
    }

    @Override
    public void delete(String key) {
        ObjectKeys.requireValid(key);
        try {
            client.deleteObject(DeleteObjectRequest.builder().bucket(bucket).key(key).build());
        } catch (SdkException e) {
            throw failure("delete", e);
        }
    }

    @Override
    public boolean exists(String key) {
        ObjectKeys.requireValid(key);
        try {
            client.headObject(HeadObjectRequest.builder().bucket(bucket).key(key).build());
            return true;
        } catch (NoSuchKeyException e) {
            return false;
        } catch (S3Exception e) {
            if (e.statusCode() == 404) {
                return false;
            }
            throw failure("exists", e);
        } catch (SdkException e) {
            throw failure("exists", e);
        }
    }

    /**
     * Compartiment accessible ? Un {@code HeadBucket} par le client <b>sans reessai</b>, avec un delai total de
     * {@link #HEALTH_TIMEOUT} (un stockage qui ne repond pas ne doit pas bloquer l'endpoint de sante). Erreur ou delai :
     * {@code false}, journalise en {@code DEBUG} (classe et statut seulement).
     */
    @Override
    public boolean isAvailable() {
        try {
            uploadClient.headBucket(HeadBucketRequest.builder().bucket(bucket)
                    .overrideConfiguration(override -> override.apiCallTimeout(HEALTH_TIMEOUT)).build());
            return true;
        } catch (S3Exception e) {
            LOG.debug("Sante du stockage : statut={}", e.statusCode());
            return false;
        } catch (RuntimeException e) {
            LOG.debug("Sante du stockage : {}", e.getClass().getSimpleName());
            return false;
        }
    }

    private static StorageException failure(String operation, SdkException e) {
        if (e instanceof S3Exception s3) {
            LOG.warn("Erreur de stockage S3 : operation={}, statut={}, code={}, requete={}", operation,
                    s3.statusCode(), errorCode(s3), s3.requestId());
            return new StorageException("Erreur de stockage (operation " + operation + ", statut HTTP "
                    + s3.statusCode() + ")", e);
        }
        LOG.warn("Erreur de stockage S3 : operation={}, type={}", operation, e.getClass().getSimpleName());
        return new StorageException("Erreur de stockage (operation " + operation + ")", e);
    }

    private static String errorCode(S3Exception e) {
        return e.awsErrorDetails() == null ? "?" : e.awsErrorDetails().errorCode();
    }
}
