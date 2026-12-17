package ma.agencysuite.dataexchange.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import ma.agencysuite.shared.persistence.AuthoredAgencyEntity;
import ma.agencysuite.shared.storage.ObjectKeys;
import ma.agencysuite.shared.tenant.AgencyId;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Un import : le fichier depose et son avancement. {@code originalName} est affiche a l'ecran et n'est jamais
 * journalise ; {@code samples} contient des valeurs du fichier et s'efface avec lui.
 */
@Entity
@Table(name = "import_job")
public class ImportJob extends AuthoredAgencyEntity {

    /** Correspondance d'une colonne non reprise. */
    public static final String IGNORED = "IGNORE";

    @Enumerated(EnumType.STRING)
    @Column(name = "entity_type", nullable = false, updatable = false, length = 20)
    private ImportEntityType entityType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ImportStatus status;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 10)
    private ImportFormat format;

    /** Efface a l'abandon et a la purge, comme {@link #sha256}. */
    @Column(name = "original_name", length = 255)
    private String originalName;

    @Column(nullable = false, updatable = false)
    private long size;

    @Column(length = 64)
    private String sha256;

    @Column(name = "storage_key", nullable = false, updatable = false, length = 300)
    private String storageKey;

    @Column(name = "rejection_code", length = 50)
    private String rejectionCode;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private List<String> header;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private List<List<String>> samples;

    /** Par colonne : nom d'un champ, ou {@link #IGNORED}. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private List<String> mapping;

    @Column(name = "rows_total")
    private Integer rowsTotal;

    @Column(name = "rows_valid")
    private Integer rowsValid;

    @Column(name = "rows_error")
    private Integer rowsError;

    @Column(name = "rows_duplicate")
    private Integer rowsDuplicate;

    @Column(name = "rows_imported")
    private Integer rowsImported;

    @Column(name = "expires_at", nullable = false, updatable = false)
    private Instant expiresAt;

    protected ImportJob() {
    }

    public static ImportJob uploaded(AgencyId agency, ImportEntityType entityType, ImportFormat format,
            String originalName, long size, String sha256, Instant expiresAt) {
        ImportJob job = new ImportJob();
        job.entityType = entityType;
        job.status = ImportStatus.UPLOADED;
        job.format = format;
        job.originalName = originalName;
        job.size = size;
        job.sha256 = sha256;
        job.storageKey = ObjectKeys.agencyKey(agency, "imports/" + job.getId());
        job.expiresAt = expiresAt;
        return job;
    }

    public void stored() {
        status = ImportStatus.SCANNING;
    }

    public void scanned() {
        status = ImportStatus.ANALYZING;
    }

    public void analyzed(List<String> columnTitles, List<List<String>> columnSamples, List<String> proposedMapping,
            int dataRows) {
        header = List.copyOf(columnTitles);
        samples = List.copyOf(columnSamples);
        mapping = List.copyOf(proposedMapping);
        rowsTotal = dataRows;
        status = ImportStatus.MAPPING;
    }

    /** Correspondance choisie : les lignes vont etre validees ; les compteurs precedents ne valent plus. */
    public void validating(List<String> chosenMapping) {
        mapping = List.copyOf(chosenMapping);
        rowsValid = null;
        rowsError = null;
        rowsDuplicate = null;
        status = ImportStatus.VALIDATING;
    }

    public void validated(int valid, int errors, int duplicates) {
        rowsValid = valid;
        rowsError = errors;
        rowsDuplicate = duplicates;
        status = ImportStatus.READY;
    }

    public void applying() {
        status = ImportStatus.APPLYING;
    }

    public void applied(int imported, int errors) {
        rowsImported = imported;
        rowsError = errors;
        status = ImportStatus.DONE;
    }

    /** Echec pendant l'application : ce qui est deja cree est compte. */
    public void failWhileApplying(RejectionReason reason, int imported) {
        rowsImported = imported;
        fail(reason);
    }

    public void reject(RejectionReason reason) {
        end(ImportStatus.REJECTED);
        rejectionCode = reason.code();
    }

    public void fail(RejectionReason reason) {
        end(ImportStatus.FAILED);
        rejectionCode = reason.code();
    }

    /** Abandon : efface les donnees lues et ce qui identifie le fichier. */
    public void cancel() {
        end(ImportStatus.CANCELLED);
        clearFileIdentity();
    }

    /**
     * Purge a l'echeance : efface les donnees lues et ce qui identifie le fichier, quel que soit l'etat. Renvoie vrai
     * si l'import n'avait pas abouti et passe en EXPIRED.
     */
    public boolean expire() {
        boolean expired = !status.isFinal();
        if (expired) {
            status = ImportStatus.EXPIRED;
        }
        clearContent();
        clearFileIdentity();
        return expired;
    }

    /** L'historique garde le type, le format, les dates et les compteurs. */
    private void clearFileIdentity() {
        originalName = null;
        sha256 = null;
    }

    private void end(ImportStatus finalStatus) {
        status = finalStatus;
        clearContent();
    }

    private void clearContent() {
        header = null;
        samples = null;
        mapping = null;
    }

    public ImportEntityType getEntityType() {
        return entityType;
    }

    public ImportStatus getStatus() {
        return status;
    }

    public ImportFormat getFormat() {
        return format;
    }

    public String getOriginalName() {
        return originalName;
    }

    public long getSize() {
        return size;
    }

    public String getSha256() {
        return sha256;
    }

    public String getStorageKey() {
        return storageKey;
    }

    public String getRejectionCode() {
        return rejectionCode;
    }

    public List<String> getHeader() {
        return header;
    }

    public List<List<String>> getSamples() {
        return samples;
    }

    public List<String> getMapping() {
        return mapping;
    }

    public Integer getRowsTotal() {
        return rowsTotal;
    }

    public Integer getRowsValid() {
        return rowsValid;
    }

    public Integer getRowsError() {
        return rowsError;
    }

    public Integer getRowsDuplicate() {
        return rowsDuplicate;
    }

    public Integer getRowsImported() {
        return rowsImported;
    }

    public Instant getExpiresAt() {
        return expiresAt;
    }
}
