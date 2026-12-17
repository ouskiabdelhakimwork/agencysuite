package ma.agencysuite.dataexchange.domain;

import java.util.List;

/**
 * Champs d'un client qu'une colonne peut alimenter, dans l'ordre du modele. {@code aliases} : variantes courantes de
 * titres, en plus des titres du modele dans les trois langues (comparaison sans accents, casse ni ponctuation).
 */
public enum CustomerImportField implements ImportField {
    TYPE(true, "type client", "type de client", "customer type"),
    NAME(true, "nom", "nom du client", "raison sociale", "societe", "client", "company", "full name"),
    ICE(false),
    IF_NUMBER(false, "if", "identifiant fiscal", "tax id"),
    RC(false, "registre de commerce", "registre du commerce"),
    EMAIL(false, "e-mail", "mail", "courriel", "adresse e-mail", "adresse mail", "email address"),
    PHONE(false, "telephone", "tel", "gsm", "mobile", "portable", "numero de telephone", "phone number"),
    ADDRESS(false, "adresse", "adresse postale"),
    CITY(false, "ville"),
    COUNTRY(false, "pays"),
    PREFERRED_LOCALE(false, "langue", "language"),
    SECTOR(false, "secteur", "secteur d'activite", "activite"),
    SOURCE(false, "origine", "canal"),
    OWNER_EMAIL(false, "responsable", "commercial", "owner"),
    NOTES(false, "note", "remarques", "observations", "commentaires");

    private final boolean required;
    private final List<String> aliases;

    CustomerImportField(boolean required, String... aliases) {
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
