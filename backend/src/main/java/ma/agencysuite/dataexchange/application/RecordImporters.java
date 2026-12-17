package ma.agencysuite.dataexchange.application;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import ma.agencysuite.dataexchange.domain.ImportEntityType;
import org.springframework.stereotype.Component;

/** Le {@link RecordImporter} de chaque type de fiche. */
@Component
class RecordImporters {

    private final Map<ImportEntityType, RecordImporter> byType = new EnumMap<>(ImportEntityType.class);

    RecordImporters(List<RecordImporter> importers) {
        importers.forEach(importer -> byType.put(importer.type(), importer));
        for (ImportEntityType type : ImportEntityType.values()) {
            if (!byType.containsKey(type)) {
                throw new IllegalStateException("Aucun importeur pour " + type);
            }
        }
    }

    RecordImporter of(ImportEntityType type) {
        return byType.get(type);
    }
}
