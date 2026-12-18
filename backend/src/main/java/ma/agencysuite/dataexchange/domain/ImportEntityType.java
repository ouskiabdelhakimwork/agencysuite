package ma.agencysuite.dataexchange.domain;

import java.util.List;
import java.util.Locale;
import java.util.Optional;
import ma.agencysuite.shared.security.PermissionCode;

/** Type de fiche importee. */
public enum ImportEntityType {
    CUSTOMER(List.of(CustomerImportField.values()), PermissionCode.CRM_WRITE),
    TRAVELER(List.of(TravelerImportField.values()), PermissionCode.CRM_WRITE),
    SUPPLIER(List.of(SupplierImportField.values()), PermissionCode.SUPPLIER_WRITE);

    private final List<ImportField> fields;
    private final PermissionCode writePermission;

    ImportEntityType(List<? extends ImportField> fields, PermissionCode writePermission) {
        this.fields = List.copyOf(fields);
        this.writePermission = writePermission;
    }

    /** Droit d'ecriture de la fiche : importer exige aussi ce que la saisie exige (en plus de data.import). */
    public PermissionCode writePermission() {
        return writePermission;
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
