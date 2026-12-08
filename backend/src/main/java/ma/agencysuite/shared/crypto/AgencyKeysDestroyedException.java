package ma.agencysuite.shared.crypto;

/**
 * Les clés de l'agence ont été détruites (crypto-destruction, ADR-33) : ses contenus chiffrés sont
 * définitivement illisibles et aucune nouvelle clé n'est créée pour elle.
 */
public class AgencyKeysDestroyedException extends RuntimeException {

    public AgencyKeysDestroyedException() {
        super("Les cles de chiffrement de l'agence ont ete detruites");
    }
}
