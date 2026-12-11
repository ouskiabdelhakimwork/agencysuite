package ma.agencysuite.files.application;

import ma.agencysuite.files.domain.FileStorageUsage;
import ma.agencysuite.files.infrastructure.FileStorageUsageRepository;
import ma.agencysuite.files.infrastructure.FilesProperties;
import ma.agencysuite.shared.tenant.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Espace utilise par l'agence courante et quota de son palier ({@code GET /api/v1/files/usage}). L'espace utilise compte
 * <b>la corbeille</b> jusqu'a sa purge, les fichiers en quarantaine et les envois en cours ; il ne compte pas un fichier
 * infecte (son contenu est efface). Lecture sans verrou : un compteur lu pendant un depot est a jour a un depot pres.
 */
@Service
public class FileUsages {

    /**
     * @param usedBytes octets utilises, corbeille comprise
     * @param quotaBytes quota du palier en octets ; zero sans abonnement actif (aucun depot n'est alors accepte)
     * @param maxFileBytes taille maximale d'un fichier, que l'interface peut verifier avant l'envoi
     */
    public record Usage(long usedBytes, long quotaBytes, long maxFileBytes) {
    }

    private final FileStorageUsageRepository usages;
    private final StorageQuota quota;
    private final FilesProperties properties;

    FileUsages(FileStorageUsageRepository usages, StorageQuota quota, FilesProperties properties) {
        this.usages = usages;
        this.quota = quota;
        this.properties = properties;
    }

    @Transactional(readOnly = true)
    public Usage current() {
        var agency = TenantContext.requireAgency();
        long used = usages.current().map(FileStorageUsage::getUsedBytes).orElse(0L);
        return new Usage(used, quota.bytesFor(agency), properties.maxFileSize().toBytes());
    }
}
