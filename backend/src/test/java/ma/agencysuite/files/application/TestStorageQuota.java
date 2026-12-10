package ma.agencysuite.files.application;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import ma.agencysuite.platform.PlatformApi;
import ma.agencysuite.shared.tenant.AgencyId;

/**
 * Quota de test : celui du palier (comme en production) sauf pour les agences dont le quota est fixe par
 * {@link #set} (en octets), pour tester le quota avec quelques octets au lieu de gigaoctets. Remplace le bean de
 * production par {@code FilesTestConfiguration} ({@code @Primary}). Tests uniquement.
 */
public class TestStorageQuota extends StorageQuota {

    private static final Map<AgencyId, Long> OVERRIDES = new ConcurrentHashMap<>();

    public TestStorageQuota(PlatformApi platform) {
        super(platform);
    }

    /** Fixe le quota de cette agence (a retirer avec {@link #clear} en fin de test). */
    public static void set(AgencyId agency, long bytes) {
        OVERRIDES.put(agency, bytes);
    }

    public static void clear(AgencyId agency) {
        OVERRIDES.remove(agency);
    }

    @Override
    public long bytesFor(AgencyId agencyId) {
        Long override = OVERRIDES.get(agencyId);
        return override != null ? override : super.bytesFor(agencyId);
    }
}
