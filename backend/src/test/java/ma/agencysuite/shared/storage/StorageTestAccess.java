package ma.agencysuite.shared.storage;

import java.time.Duration;
import ma.agencysuite.SeaweedFs;

/** Acces des tests d'autres paquets a l'implementation S3 (interne a shared.storage). */
public final class StorageTestAccess {

    private StorageTestAccess() {
    }

    /** Stockage S3 du SeaweedFS de test avec ces cles (valides ou non), construit comme en production. */
    public static ObjectStorage s3(String accessKey, String secretKey) {
        return s3(SeaweedFs.BUCKET, accessKey, secretKey);
    }

    public static ObjectStorage s3(String bucket, String accessKey, String secretKey) {
        return StorageConfiguration.create(new StorageProperties(SeaweedFs.endpoint(), "us-east-1", bucket, accessKey,
                secretKey, false, Duration.ofSeconds(5), Duration.ofSeconds(60)));
    }
}
