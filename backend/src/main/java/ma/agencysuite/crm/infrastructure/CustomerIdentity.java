package ma.agencysuite.crm.infrastructure;

import java.util.UUID;

/**
 * Identifiant et nom d'un client. Une projection, et non l'entite : la recherche de doublons de milliers de lignes
 * d'import ne doit rien accumuler dans le contexte de persistance.
 */
public record CustomerIdentity(UUID id, String name) {
}
