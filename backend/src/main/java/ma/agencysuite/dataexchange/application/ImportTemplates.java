package ma.agencysuite.dataexchange.application;

import ma.agencysuite.dataexchange.domain.ImportEntityType;
import ma.agencysuite.dataexchange.infrastructure.ImportTemplateWriter;
import ma.agencysuite.shared.i18n.SupportedLocale;
import org.springframework.stereotype.Service;

/** Modeles d'import. */
@Service
public class ImportTemplates {

    private final ImportTemplateWriter writer;
    private final RecordImporters importers;

    ImportTemplates(ImportTemplateWriter writer, RecordImporters importers) {
        this.writer = writer;
        this.importers = importers;
    }

    public byte[] template(ImportEntityType type, SupportedLocale language) {
        return writer.write(type, importers.of(type).dropDowns(), language);
    }
}
