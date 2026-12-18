package ma.agencysuite.iam;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import ma.agencysuite.shared.security.CurrentUser;
import ma.agencysuite.shared.security.PermissionCode;

/**
 * API publique du module Identite et acces. Lectures dans le perimetre d'agence de l'appelant, qui n'est jamais
 * ouvert ici : un utilisateur d'une autre agence est introuvable.
 */
public interface IamApi {

    /** Membre de l'annuaire de l'equipe : nom affiche et e-mail. */
    record Member(UUID id, String fullName, String email) {
    }

    /**
     * Membres de l'agence courante parmi ces identifiants, tels que l'annuaire de l'equipe les liste (INVITED ou
     * ACTIVE). Un identifiant inconnu, d'une autre agence ou d'un membre DISABLED est absent du resultat.
     */
    Map<UUID, Member> findListedMembers(Collection<UUID> ids);

    /**
     * Identifiant du membre de l'agence courante ayant cet e-mail (casse ignoree) et qui peut etre responsable d'une
     * fiche : INVITED ou ACTIVE, comme dans l'annuaire de l'equipe propose a la saisie. Jamais un membre DISABLED.
     */
    Optional<UUID> findAssignableMemberByEmail(String email);

    /**
     * Vrai si ce membre de l'agence courante peut etre choisi comme responsable : INVITED ou ACTIVE. Faux pour un
     * membre DISABLED, un inconnu ou un membre d'une autre agence.
     */
    boolean isAssignableMember(UUID userId);

    /** Vrai si l'utilisateur est un membre ACTIVE de l'agence courante et que ses roles donnent cette permission. */
    boolean isActiveMemberWithPermission(UUID userId, PermissionCode permission);

    /**
     * Membre ACTIVE de l'agence courante avec l'union des permissions de ses roles, ou vide (inconnu, invite,
     * desactive, autre agence). Pour une tache qui agit au nom d'un utilisateur : elle le lit a chaque execution et
     * ouvre {@link ma.agencysuite.shared.security.UserContext}, pour que les memes regles que pour une requete HTTP
     * s'appliquent.
     */
    Optional<CurrentUser> findActiveMember(UUID userId);
}
