package ma.agencysuite.dataexchange.application;

import java.util.Map;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.shared.audit.AuditableEvent;
import ma.agencysuite.shared.tenant.TenantContext;

/** Types de taches, charge utile et journal des imports. */
final class ImportTasks {

    static final String SCAN = "IMPORT_SCAN";
    static final String ANALYZE = "IMPORT_ANALYZE";
    static final String VALIDATE = "IMPORT_VALIDATE";
    static final String APPLY = "IMPORT_APPLY";
    static final String PURGE = "IMPORT_PURGE";
    static final String JOB_ID = "jobId";
    /** Une purge doit survivre a plusieurs jours d'indisponibilite du stockage. */
    static final int PURGE_MAX_ATTEMPTS = 100;

    private ImportTasks() {
    }

    static Map<String, Object> payload(ImportJob job) {
        return Map.of(JOB_ID, job.getId().toString());
    }

    /** Entree de journal : type de fiche et codes seulement, jamais le nom du fichier ni une valeur. */
    static AuditableEvent audit(String action, ImportJob job, Map<String, Object> details) {
        Map<String, Object> all = new java.util.LinkedHashMap<>(details);
        all.put("entityType", job.getEntityType().name());
        return new AuditableEvent(TenantContext.requireAgency(), action, "IMPORT", job.getId().toString(), all);
    }
}
