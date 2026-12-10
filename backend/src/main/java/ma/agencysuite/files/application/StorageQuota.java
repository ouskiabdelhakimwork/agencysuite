package ma.agencysuite.files.application;

import ma.agencysuite.platform.PlatformApi;
import ma.agencysuite.shared.tenant.AgencyId;
import org.springframework.stereotype.Service;

/**
 * Quota de stockage de l'agence : celui de son palier (champ {@code plan.storage_quota_gb}), lu par l'API interne
 * du module platform dans le perimetre de l'appelant. <b>Ferme par defaut</b> : sans abonnement actif (ou sans droit de
 * lecture), le quota est zero et aucun depot n'est accepte.
 */
@Service
public class StorageQuota {

    private final PlatformApi platform;

    StorageQuota(PlatformApi platform) {
        this.platform = platform;
    }

    /** Quota de l'agence, en octets ; zero sans abonnement actif. */
    public long bytesFor(AgencyId agencyId) {
        return platform.storageQuotaBytes(agencyId).orElse(0L);
    }
}
