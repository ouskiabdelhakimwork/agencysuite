package ma.agencysuite.dataexchange.domain;

import java.util.List;

/** Champs d'un voyageur qu'une colonne peut alimenter, dans l'ordre du modele. */
public enum TravelerImportField implements ImportField {
    LAST_NAME(true, "nom", "nom de famille", "last name", "surname", "family name"),
    FIRST_NAME(true, "prenom", "first name", "given name"),
    LAST_NAME_AR(false, "nom arabe", "nom en arabe", "arabic last name"),
    FIRST_NAME_AR(false, "prenom arabe", "prenom en arabe", "arabic first name"),
    GENDER(false, "sexe", "genre", "civilite", "gender", "sex"),
    BIRTH_DATE(false, "date de naissance", "ne le", "birth date", "date of birth", "dob"),
    BIRTH_PLACE(false, "lieu de naissance", "birth place", "place of birth"),
    NATIONALITY(false, "nationalite", "nationality"),
    EMAIL(false, "e-mail", "mail", "courriel", "adresse e-mail", "adresse mail", "email address"),
    PHONE(false, "telephone", "tel", "gsm", "mobile", "portable", "numero de telephone", "phone number"),
    DIETARY(false, "regime", "regime alimentaire", "dietary requirements"),
    EMERGENCY_CONTACT_NAME(false, "contact d'urgence", "personne a prevenir", "emergency contact"),
    EMERGENCY_CONTACT_PHONE(false, "telephone d'urgence", "telephone de la personne a prevenir", "emergency phone"),
    NOTES(false, "note", "remarques", "observations", "commentaires"),
    CUSTOMER(false, "client", "client de rattachement", "customer");

    private final boolean required;
    private final List<String> aliases;

    TravelerImportField(boolean required, String... aliases) {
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

    @Override
    public boolean identity() {
        return this == BIRTH_DATE || this == BIRTH_PLACE;
    }
}
