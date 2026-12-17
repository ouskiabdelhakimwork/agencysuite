package ma.agencysuite.dataexchange.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Map;
import ma.agencysuite.shared.persistence.AuthoredAgencyEntity;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** Correspondance memorisee par l'agence : titre de colonne normalise vers champ. */
@Entity
@Table(name = "import_mapping")
public class ImportMapping extends AuthoredAgencyEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "entity_type", nullable = false, updatable = false, length = 20)
    private ImportEntityType entityType;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, columnDefinition = "jsonb")
    private Map<String, String> mapping;

    protected ImportMapping() {
    }

    public ImportMapping(ImportEntityType entityType, Map<String, String> mapping) {
        this.entityType = entityType;
        this.mapping = Map.copyOf(mapping);
    }

    /** Les titres de ce fichier remplacent les memes titres, ou les font oublier ; les autres restent. */
    public void remember(Map<String, String> columns, java.util.Set<String> forgotten) {
        Map<String, String> merged = new java.util.HashMap<>(mapping);
        merged.keySet().removeAll(forgotten);
        merged.putAll(columns);
        mapping = Map.copyOf(merged);
    }

    public Map<String, String> getMapping() {
        return mapping;
    }
}
