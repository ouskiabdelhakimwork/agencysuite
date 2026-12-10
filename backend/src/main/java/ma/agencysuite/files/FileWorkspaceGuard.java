package ma.agencysuite.files;

import java.util.UUID;

/**
 * Verifie l'existence d'un espace de fichiers (client, voyageur) sans que le module files lise les tables du module
 * qui le possede : un module proprietaire d'un type d'espace implemente cette interface, un bean par type
 * ({@link #workspaceType()}), et le module files les decouvre.
 *
 * <p>Lit dans le perimetre de l'appelant et n'en ouvre jamais : dans une agence, un identifiant d'une autre agence
 * est {@link Status#UNKNOWN} (jamais une lecture de ses donnees). Une implementation peut etre appelee dans une
 * transaction en cours, en lecture seule ou non.
 */
public interface FileWorkspaceGuard {

    /** Etat d'un espace vu du module files. */
    enum Status {
        /** L'espace existe dans l'agence et accepte depots, renommages et deplacements. */
        ACTIVE,
        /** L'espace existe mais sa fiche est archivee : fichiers lisibles et telechargeables, ecriture refusee (409). */
        ARCHIVED,
        /** Aucun espace de ce type avec cet identifiant dans l'agence courante (404). */
        UNKNOWN
    }

    /** Type d'espace dont cette implementation est responsable. */
    FileWorkspaceType workspaceType();

    /** Etat de l'espace {@code workspaceId} dans l'agence courante. */
    Status status(UUID workspaceId);
}
