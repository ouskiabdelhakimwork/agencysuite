package ma.agencysuite.dataexchange.application;

import ma.agencysuite.dataexchange.infrastructure.CustomerTemplateWriter;
import ma.agencysuite.shared.i18n.SupportedLocale;
import org.springframework.stereotype.Service;

/** Modeles d'import. */
@Service
public class CustomerTemplates {

    private final CustomerTemplateWriter writer;

    CustomerTemplates(CustomerTemplateWriter writer) {
        this.writer = writer;
    }

    public byte[] customers(SupportedLocale language) {
        return writer.write(language);
    }
}
