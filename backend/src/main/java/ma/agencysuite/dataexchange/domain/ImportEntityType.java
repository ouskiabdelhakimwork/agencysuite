package ma.agencysuite.dataexchange.domain;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** Type de fiche importee. */
public enum ImportEntityType {
    CUSTOMER(List.of(CustomerImportField.values())),
    TRAVELER(List.of(TravelerImportField.values())),
    SUPPLIER(List.of(SupplierImportField.values()));

    private final List<ImportField> fields;

    ImportEntityType(List<? extends ImportField> fields) {
        this.fields = List.copyOf(fields);
    }

    /** Champs importables, dans l'ordre du modele. */
    public List<ImportField> fields() {
        return fields;
    }

    public Optional<ImportField> field(String name) {
        return fields.stream().filter(field -> field.name().equals(name)).findFirst();
    }

    /** Prefixe des cles de traduction du type ({@code import.customer.}). */
    public String messagePrefix() {
        return "import." + name().toLowerCase(Locale.ROOT) + ".";
    }
}
