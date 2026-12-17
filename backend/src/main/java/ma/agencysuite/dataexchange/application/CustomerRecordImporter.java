package ma.agencysuite.dataexchange.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import ma.agencysuite.crm.CustomerImportApi;
import ma.agencysuite.crm.CustomerImportApi.CustomerImport;
import ma.agencysuite.crm.CustomerImportApi.Identifiers;
import ma.agencysuite.dataexchange.domain.CustomerCodes;
import ma.agencysuite.dataexchange.domain.CustomerImportField;
import ma.agencysuite.dataexchange.domain.ImportEntityType;
import ma.agencysuite.dataexchange.domain.ImportField;
import ma.agencysuite.dataexchange.domain.RowIssue;
import ma.agencysuite.iam.IamApi;
import ma.agencysuite.shared.i18n.SupportedLocale;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/**
 * Une ligne du fichier vers un client a creer : libelles des listes et noms de pays vers leurs codes, zero de tete du
 * telephone, responsable. Les regles des champs sont celles de crm.
 */
@Component
class CustomerRecordImporter implements RecordImporter {

    static final String UNKNOWN_OWNER = "unknown-owner";

    /** Champs de la requete de creation de crm vers les champs de l'import. */
    private static final Map<String, CustomerImportField> CRM_FIELDS = Map.ofEntries(
            Map.entry("type", CustomerImportField.TYPE), Map.entry("name", CustomerImportField.NAME),
            Map.entry("ice", CustomerImportField.ICE), Map.entry("ifNumber", CustomerImportField.IF_NUMBER),
            Map.entry("rc", CustomerImportField.RC), Map.entry("email", CustomerImportField.EMAIL),
            Map.entry("phone", CustomerImportField.PHONE), Map.entry("addressLine", CustomerImportField.ADDRESS),
            Map.entry("city", CustomerImportField.CITY), Map.entry("country", CustomerImportField.COUNTRY),
            Map.entry("preferredLocale", CustomerImportField.PREFERRED_LOCALE),
            Map.entry("sector", CustomerImportField.SECTOR), Map.entry("source", CustomerImportField.SOURCE),
            Map.entry("ownerUserId", CustomerImportField.OWNER_EMAIL), Map.entry("notes", CustomerImportField.NOTES));

    private final CustomerImportApi customers;
    private final IamApi iam;
    private final Map<String, String> types;
    private final Map<String, String> sources;
    private final Map<String, String> languages = new HashMap<>();
    private final Map<String, String> countries = RowValues.countries();

    CustomerRecordImporter(CustomerImportApi customers, IamApi iam, MessageSource messages) {
        this.customers = customers;
        this.iam = iam;
        this.types = RowValues.labels(messages, "import.customer.type.", CustomerCodes.TYPES);
        this.sources = RowValues.labels(messages, "import.customer.source.", CustomerCodes.SOURCES);
        for (SupportedLocale language : SupportedLocale.values()) {
            for (SupportedLocale named : SupportedLocale.values()) {
                String code = named.locale().getLanguage();
                RowValues.label(languages, Locale.of(code).getDisplayLanguage(language.locale()), code);
            }
        }
        for (SupportedLocale language : SupportedLocale.values()) {
            RowValues.label(languages, language.locale().getLanguage(), language.locale().getLanguage());
        }
    }

    @Override
    public ImportEntityType type() {
        return ImportEntityType.CUSTOMER;
    }

    @Override
    public Prepared prepare(Map<String, String> values, UUID importer, List<RowIssue> cellErrors) {
        List<RowIssue> errors = new ArrayList<>(cellErrors);
        List<RowIssue> warnings = new ArrayList<>();
        String type = RowValues.code(values, CustomerImportField.TYPE, types, RowValues.UNKNOWN_VALUE, errors);
        String source = RowValues.code(values, CustomerImportField.SOURCE, sources, RowValues.UNKNOWN_VALUE, errors);
        String language = RowValues.code(values, CustomerImportField.PREFERRED_LOCALE, languages,
                RowValues.UNKNOWN_VALUE, errors);
        String country = RowValues.code(values, CustomerImportField.COUNTRY, countries, "INVALID_COUNTRY", errors);
        String phone = RowValues.phone(values, CustomerImportField.PHONE, warnings);

        UUID owner = importer;
        String ownerEmail = RowValues.value(values, CustomerImportField.OWNER_EMAIL);
        if (ownerEmail != null) {
            owner = iam.findAssignableMemberByEmail(ownerEmail).orElse(null);
            if (owner == null) {
                errors.add(new RowIssue(CustomerImportField.OWNER_EMAIL.name(), UNKNOWN_OWNER));
            }
        }

        CustomerImport customer = new CustomerImport(type, RowValues.value(values, CustomerImportField.NAME),
                RowValues.value(values, CustomerImportField.ICE),
                RowValues.value(values, CustomerImportField.IF_NUMBER),
                RowValues.value(values, CustomerImportField.RC), RowValues.value(values, CustomerImportField.EMAIL),
                phone, RowValues.value(values, CustomerImportField.ADDRESS),
                RowValues.value(values, CustomerImportField.CITY), country, language,
                RowValues.value(values, CustomerImportField.SECTOR), source, owner,
                RowValues.value(values, CustomerImportField.NOTES));

        CustomerImportApi.Check check = customers.validate(customer);
        check.errors().forEach(error -> RowValues.add(errors, fieldOf(error.field()), error.code()));
        Identifiers identifiers = check.identifiers();
        List<String> keys = errors.isEmpty()
                ? RowValues.keys("email", identifiers.email(), "phone", identifiers.phone(), "ice", identifiers.ice())
                : List.of();
        return new Prepared(errors, warnings, keys,
                () -> customers.findDuplicates(identifiers).stream().map(CustomerImportApi.Match::id).toList(),
                force -> create(customer, force));
    }

    private Outcome create(CustomerImport customer, boolean force) {
        return switch (customers.create(customer, force)) {
            case CustomerImportApi.Created created -> new Imported(created.id());
            case CustomerImportApi.Duplicate duplicate ->
                new Refused(List.of(new RowIssue(null, POSSIBLE_DUPLICATE)));
            case CustomerImportApi.Rejected rejected -> new Refused(rejected.errors().stream()
                    .map(error -> {
                        ImportField field = fieldOf(error.field());
                        return new RowIssue(field == null ? null : field.name(), error.code());
                    })
                    .toList());
        };
    }

    @Override
    public List<ExistingRecord> records(Collection<UUID> ids) {
        return customers.findByIds(ids).stream().map(match -> new ExistingRecord(match.id(), match.name())).toList();
    }

    @Override
    public Map<ImportField, List<String>> dropDowns() {
        return Map.of(
                CustomerImportField.TYPE, CustomerCodes.TYPES.stream().map(c -> "import.customer.type." + c).toList(),
                CustomerImportField.SOURCE,
                CustomerCodes.SOURCES.stream().map(c -> "import.customer.source." + c).toList());
    }

    private static CustomerImportField fieldOf(String crmField) {
        return crmField == null ? null : CRM_FIELDS.get(crmField);
    }
}
