/**
 * Module CRM (etape 5) : clients particuliers et entreprises, contacts des entreprises (US-401),
 * voyageurs et leur rattachement a zero, un ou plusieurs clients (lot 2), demandes des clients avec
 * leurs transitions de statut controlees (lot 4, US-701). Fait partie du socle :
 * pas de {@code @RequiresModule}.
 *
 * <p>Dependances autorisees : shared, files et iam. Vers iam, seulement {@code IamApi}, pour savoir si un membre
 * peut etre choisi comme responsable. La permission vient de {@code @RequiresPermission} (shared), l'auteur de
 * {@code ActorContext}, et l'audit passe par l'evenement generique {@code AuditableEvent}. La permission
 * {@code identity.read} (date de naissance des voyageurs) est lue dans {@code UserContext} (shared), meme source
 * que {@code @RequiresPermission}.
 *
 * <p>Dependance vers files (etape 6, lot 2) : crm implemente {@code FileWorkspaceGuard} pour les espaces de fichiers
 * {@code CUSTOMER} et {@code TRAVELER} (existence et archivage d'une fiche), pour que files n'ait jamais a lire les
 * tables de crm. La dependance va de crm vers files, jamais l'inverse.
 *
 * <p>Visibilite : tous les utilisateurs de l'agence voient tous ses clients et toutes ses demandes ;
 * le responsable ({@code owner_user_id}) sert a l'affichage et au filtrage, jamais a restreindre l'acces.
 */
@ApplicationModule(displayName = "CRM", allowedDependencies = {"shared", "files", "iam"})
package ma.agencysuite.crm;

import org.springframework.modulith.ApplicationModule;
