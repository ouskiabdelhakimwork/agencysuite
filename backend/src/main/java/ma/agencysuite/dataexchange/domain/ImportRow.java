package ma.agencysuite.dataexchange.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ma.agencysuite.shared.persistence.AgencyScopedEntity;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Une ligne du fichier apres correspondance. {@code rowValues} (donnees personnelles) s'efface a l'abandon, a l'echec
 * et a la purge ; le statut, les codes et {@code createdEntityId} restent, pour l'annulation future (US-304).
 */
@Entity
@Table(name = "import_row")
public class ImportRow extends AgencyScopedEntity {

    @Column(name = "job_id", nullable = false, updatable = false)
    private UUID jobId;

    @Column(name = "row_number", nullable = false, updatable = false)
    private int rowNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private ImportRowStatus status;

    /** Nom d'un {@link ImportField} vers le texte lu (date ISO pour une cellule Excel au format date). */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "row_values", columnDefinition = "jsonb")
    private Map<String, String> rowValues;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private List<RowIssue> errors;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(columnDefinition = "jsonb")
    private List<RowIssue> warnings;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "duplicate_of", columnDefinition = "jsonb")
    private DuplicateOf duplicateOf;

    @Column(nullable = false)
    private boolean force;

    @Column(name = "created_entity_id")
    private UUID createdEntityId;

    protected ImportRow() {
    }

    public ImportRow(UUID jobId, int rowNumber, Map<String, String> rowValues, List<RowIssue> errors,
            List<RowIssue> warnings, DuplicateOf duplicateOf) {
        this.jobId = jobId;
        this.rowNumber = rowNumber;
        this.rowValues = Map.copyOf(rowValues);
        this.errors = List.copyOf(errors);
        this.warnings = List.copyOf(warnings);
        this.duplicateOf = duplicateOf;
        if (!errors.isEmpty()) {
            status = ImportRowStatus.ERROR;
        } else if (duplicateOf != null) {
            status = ImportRowStatus.DUPLICATE;
        } else {
            status = warnings.isEmpty() ? ImportRowStatus.VALID : ImportRowStatus.WARNING;
        }
    }

    public void force() {
        force = true;
    }

    /** Vrai si l'application doit encore traiter la ligne. */
    public boolean isToImport() {
        return createdEntityId == null && (status == ImportRowStatus.VALID || status == ImportRowStatus.WARNING
                || status == ImportRowStatus.DUPLICATE && force);
    }

    public void imported(UUID entityId) {
        createdEntityId = entityId;
        status = ImportRowStatus.IMPORTED;
    }

    public void failed(List<RowIssue> issues) {
        errors = List.copyOf(issues);
        status = ImportRowStatus.ERROR;
    }

    public int getRowNumber() {
        return rowNumber;
    }

    public ImportRowStatus getStatus() {
        return status;
    }

    public Map<String, String> getRowValues() {
        return rowValues;
    }

    public List<RowIssue> getErrors() {
        return errors;
    }

    public List<RowIssue> getWarnings() {
        return warnings;
    }

    public DuplicateOf getDuplicateOf() {
        return duplicateOf;
    }

    public boolean isForce() {
        return force;
    }

    public UUID getCreatedEntityId() {
        return createdEntityId;
    }
}
