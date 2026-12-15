package ma.agencysuite.platform.application;

/** L'agence n'a pas de logo (ou son objet est introuvable) : 404, type {@code not-found}. */
public class LogoNotFoundException extends ResourceNotFoundException {

    public LogoNotFoundException() {
        super("Aucun logo pour l'agence courante");
    }
}
