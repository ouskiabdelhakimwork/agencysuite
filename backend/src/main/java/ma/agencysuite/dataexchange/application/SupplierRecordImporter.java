package ma.agencysuite.dataexchange.application;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ma.agencysuite.dataexchange.domain.ImportEntityType;
import ma.agencysuite.dataexchange.domain.ImportField;
import ma.agencysuite.dataexchange.domain.RowIssue;
import ma.agencysuite.dataexchange.domain.SupplierCodes;
import ma.agencysuite.dataexchange.domain.SupplierImportField;
import ma.agencysuite.supplier.SupplierImportApi;
import ma.agencysuite.supplier.SupplierImportApi.Identifiers;
import ma.agencysuite.supplier.SupplierImportApi.SupplierImport;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/**
 * Une ligne du fichier vers un fournisseur a creer : libelles du type et noms de pays vers leurs codes, zero de tete du
 * telephone. Les regles des champs, dont la devise (code ISO 4217 seulement), sont celles de supplier.
 */
@Component
class SupplierRecordImporter implements RecordImporter {

    /** Champs de la requete de creation de supplier vers les champs de l'import. */
    private static final Map<String, SupplierImportField> SUPPLIER_FIELDS = Map.ofEntries(
            Map.entry("type", SupplierImportField.TYPE), Map.entry("name", SupplierImportField.NAME),
            Map.entry("ice", SupplierImportField.ICE), Map.entry("email", SupplierImportField.EMAIL),
            Map.entry("phone", SupplierImportField.PHONE),
            Map.entry("contactName", SupplierImportField.CONTACT_NAME),
            Map.entry("addressLine", SupplierImportField.ADDRESS), Map.entry("city", SupplierImportField.CITY),
            Map.entry("country", SupplierImportField.COUNTRY),
            Map.entry("defaultCurrency", SupplierImportField.DEFAULT_CURRENCY),
            Map.entry("paymentTerms", SupplierImportField.PAYMENT_TERMS),
            Map.entry("notes", SupplierImportField.NOTES));

    private final SupplierImportApi suppliers;
    private final Map<String, String> types;
    private final Map<String, String> countries = RowValues.countries();

    SupplierRecordImporter(SupplierImportApi suppliers, MessageSource messages) {
        this.suppliers = suppliers;
        this.types = RowValues.labels(messages, "import.supplier.type.", SupplierCodes.TYPES);
    }

    @Override
    public ImportEntityType type() {
        return ImportEntityType.SUPPLIER;
    }

    @Override
    public Prepared prepare(Map<String, String> values, UUID importer, List<RowIssue> cellErrors) {
        List<RowIssue> errors = new ArrayList<>(cellErrors);
        List<RowIssue> warnings = new ArrayList<>();
        String type = RowValues.code(values, SupplierImportField.TYPE, types, RowValues.UNKNOWN_VALUE, errors);
        String country = RowValues.code(values, SupplierImportField.COUNTRY, countries, "INVALID_COUNTRY", errors);

        SupplierImport supplier = new SupplierImport(type, value(values, SupplierImportField.NAME),
                value(values, SupplierImportField.ICE), value(values, SupplierImportField.EMAIL),
                RowValues.phone(values, SupplierImportField.PHONE, warnings),
                value(values, SupplierImportField.CONTACT_NAME), value(values, SupplierImportField.ADDRESS),
                value(values, SupplierImportField.CITY), country,
                value(values, SupplierImportField.DEFAULT_CURRENCY),
                value(values, SupplierImportField.PAYMENT_TERMS), value(values, SupplierImportField.NOTES));

        SupplierImportApi.Check check = suppliers.validate(supplier);
        check.errors().forEach(error -> RowValues.add(errors, fieldOf(error.field()), error.code()));
        Identifiers identifiers = check.identifiers();
        List<String> keys = errors.isEmpty()
                ? RowValues.keys("email", identifiers.email(), "phone", identifiers.phone(), "ice", identifiers.ice())
                : List.of();
        return new Prepared(errors, warnings, keys,
                () -> suppliers.findDuplicates(identifiers).stream().map(SupplierImportApi.Match::id).toList(),
                force -> create(supplier, force));
    }

    private Outcome create(SupplierImport supplier, boolean force) {
        return switch (suppliers.create(supplier, force)) {
            case SupplierImportApi.Created created -> new Imported(created.id());
            case SupplierImportApi.Duplicate duplicate ->
                new Refused(List.of(new RowIssue(null, POSSIBLE_DUPLICATE)));
            case SupplierImportApi.Rejected rejected -> new Refused(rejected.errors().stream()
                    .map(error -> {
                        ImportField field = fieldOf(error.field());
                        return new RowIssue(field == null ? null : field.name(), error.code());
                    })
                    .toList());
        };
    }

    @Override
    public List<ExistingRecord> records(Collection<UUID> ids) {
        return suppliers.findByIds(ids).stream().map(match -> new ExistingRecord(match.id(), match.name())).toList();
    }

    @Override
    public Map<ImportField, List<String>> dropDowns() {
        return Map.of(SupplierImportField.TYPE,
                SupplierCodes.TYPES.stream().map(code -> "import.supplier.type." + code).toList());
    }

    private static String value(Map<String, String> values, SupplierImportField field) {
        return RowValues.value(values, field);
    }

    private static SupplierImportField fieldOf(String supplierField) {
        return supplierField == null ? null : SUPPLIER_FIELDS.get(supplierField);
    }
}
