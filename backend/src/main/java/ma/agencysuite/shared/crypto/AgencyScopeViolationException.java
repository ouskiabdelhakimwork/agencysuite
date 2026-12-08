package ma.agencysuite.shared.crypto;

/**
 * Appel pour une autre agence que celle du périmètre courant (ou sans périmètre d'agence) : refusé.
 * Erreur de programmation de l'appelant, jamais une erreur de l'utilisateur.
 */
public class AgencyScopeViolationException extends RuntimeException {

    public AgencyScopeViolationException() {
        super("L'agence demandee n'est pas celle du perimetre courant");
    }

    AgencyScopeViolationException(String message) {
        super(message);
    }
}
