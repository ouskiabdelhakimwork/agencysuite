package ma.agencysuite.dataexchange.domain;

import java.util.List;

/** Champs d'un fournisseur qu'une colonne peut alimenter, dans l'ordre du modele. */
public enum SupplierImportField implements ImportField {
    TYPE(true, "type fournisseur", "type de fournisseur", "supplier type", "categorie"),
    NAME(true, "nom", "nom du fournisseur", "raison sociale", "societe", "fournisseur", "company", "supplier"),
    ICE(false),
    EMAIL(false, "e-mail", "mail", "courriel", "adresse e-mail", "adresse mail", "email address"),
    PHONE(false, "telephone", "tel", "gsm", "mobile", "portable", "numero de telephone", "phone number"),
    CONTACT_NAME(false, "contact", "nom du contact", "interlocuteur", "contact person"),
    ADDRESS(false, "adresse", "adresse postale"),
    CITY(false, "ville"),
    COUNTRY(false, "pays"),
    DEFAULT_CURRENCY(false, "devise", "monnaie", "currency"),
    PAYMENT_TERMS(false, "conditions de paiement", "paiement", "reglement", "payment terms"),
    NOTES(false, "note", "remarques", "observations", "commentaires");

    private final boolean required;
    private final List<String> aliases;

    SupplierImportField(boolean required, String... aliases) {
        this.required = required;
        this.aliases = List.of(aliases);
    }

    @Override
    public boolean required() {
        return required;
    }

    @Override
    public List<String> aliases() {
        return aliases;
    }

    @Override
    public boolean multiline() {
        return this == NOTES;
    }
}
