/**
 * Module Fichiers (etape 6, lot 2, US-1001) : dossiers et fichiers des agences, rattaches a un espace (fiche client,
 * fiche voyageur, ou espace interne de l'agence), stockes chiffres (lot 1a), analyses par l'antivirus avant tout
 * telechargement (lot 1b, ADR-12) et comptes dans le quota du palier. Fait partie du socle : pas de
 * {@code @RequiresModule}.
 *
 * <p>Dependances autorisees : shared (stockage chiffre, file de taches, antivirus, audit, permissions) et platform
 * (quota de stockage du palier, par {@code PlatformApi}). Aucune dependance vers crm : {@code files} ne lit jamais
 * les tables d'un autre module. Pour savoir si un client ou un voyageur existe, ou s'il est archive, il appelle
 * l'interface {@link ma.agencysuite.files.FileWorkspaceGuard}, que chaque module proprietaire d'un type d'espace
 * implemente (crm pour {@code CUSTOMER} et {@code TRAVELER} ; l'espace {@code INTERNAL} est gere ici). La dependance
 * va donc de crm vers files, jamais l'inverse.
 *
 * <p>Droits : tout utilisateur de l'agence depose, liste et telecharge ; les dossiers sensibles (Identite) et leur
 * contenu demandent {@code identity.read} et sont introuvables (404) sans elle ; supprimer, restaurer et relancer
 * l'analyse d'un fichier d'autrui demandent {@code files.manage}.
 *
 * <p>Lot 2b : dossiers des utilisateurs ({@code FolderManagement}), renommage, deplacement, corbeille et restauration
 * des fichiers ({@code FileManagement}), usage du quota ({@code FileUsages}) et maintenance periodique de toutes les
 * agences ({@code FileMaintenance} : envois interrompus, analyses perdues, purge de la corbeille). La maintenance ne
 * connait les agences qui ont du travail que par la fonction SQL {@code agencies_with_file_maintenance} (V15), qui ne
 * modifie rien et ne rend que des identifiants ; chaque agence est ensuite traitee dans son propre perimetre.
 */
@ApplicationModule(displayName = "Files", allowedDependencies = {"shared", "platform"})
package ma.agencysuite.files;

import org.springframework.modulith.ApplicationModule;
