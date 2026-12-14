# Étape 6, lot 3 — Écrans « Documents » (frontend)

Date : 13 décembre 2026. Références : US-1001, CDC § 6.2 et 6.3, lots 2a et 2b (API `/api/v1/files/...`, commits `a4752a6`, `8f25921`), correctif V16 (`7e765a1`), habillage de l'interface (jetons de couleur, composants), ADR-03, ADR-16 (i18n), ADR-37.

**Décisions du 13/12/2026** :
- affichage **chemin + liste** (fil de navigation, pas d'arbre latéral) ;
- **mise à jour automatique** des fichiers « En analyse » ;
- documents internes dans une entrée **« Documents »** du menu, section métier, visible de tous.

Frontend seulement. **Aucune modification du backend** : si un endpoint manque ou ne convient pas, s'arrêter et le dire dans le compte rendu. Lot volumineux : si le diff dépasse ce qu'une revue peut lire, proposer un découpage (par exemple 3a navigation, dépôt et téléchargement ; 3b gestion, corbeille et traductions du journal) **avant** de coder.

Règles inchangées : outil d'édition seulement ; aucune donnée réelle ; captures avec le compte fictif fourni par moi (je saisis le mot de passe, il n'est écrit nulle part) ; pas de commit sans mon accord.

## 1. Où sont les documents

- **Fiche client** et **fiche voyageur** : un onglet « Documents » qui ouvre l'espace de la fiche (`/workspaces/customer/{id}/folders`, `/workspaces/traveler/{id}/folders`).
- **Menu latéral, section métier** : entrée « Documents » → espace interne de l'agence (`/workspaces/internal/folders`). Pas de module activable : c'est le socle.
- Routes Angular chargées à la demande, comme les autres écrans.
- **Un seul composant d'espace** réutilisé dans les trois cas, paramétré par le type d'espace et son identifiant.

## 2. Navigation (chemin + liste)

- À l'ouverture : les dossiers racine de l'espace (dossiers types traduits par leur `systemKey`, puis dossiers des utilisateurs).
- Ouvrir un dossier : sous-dossiers puis fichiers (`GET /folders/{id}/files`, pagination comme les autres listes). Fil de navigation « Espace > Dossier > Sous-dossier », chaque élément cliquable.
- L'emplacement courant est dans l'URL (identifiant du dossier en paramètre), pour que « précédent » et un rechargement gardent la position. **Jamais de nom de fichier ni de dossier dans l'URL.**
- Colonnes d'un fichier : nom, taille (unités lisibles, chiffres latins en arabe comme ailleurs), date, auteur (annuaire de l'équipe existant), état.
- **Noms saisis par les utilisateurs** (fichiers, dossiers) affichés comme du texte uniquement, jamais `innerHTML`, isolés pour le bidirectionnel (`<bdi>` ou `dir="auto"`) : un nom arabe dans l'interface française ou un nom latin dans l'interface arabe ne doit pas casser l'ordre de la ligne.
- États vides explicites (dossier vide, corbeille vide).
- Dossier **Identité** : le serveur ne le renvoie pas sans `identity.read` ; l'écran n'a rien de particulier à faire, mais ne doit pas planter sur un 404 (lien ancien, droits retirés) : message « introuvable » et retour à la racine.

## 3. Dépôt

- Bouton « Déposer » et **glisser-déposer** sur la liste ; plusieurs fichiers à la fois ; sur téléphone, le sélecteur de fichiers standard (photo comprise).
- **Contrôles avant envoi**, pour un message immédiat (le serveur reste la référence) :
  - taille ≤ `maxFileBytes` de `GET /files/usage` ;
  - extension dans la liste acceptée (une seule liste TypeScript, commentée comme copie de `FileTypePolicy`) ;
  - espace restant suffisant (`quotaBytes - usedBytes`).
- **Envoi** : corps brut (`application/octet-stream`), nom dans `X-File-Name` au format RFC 5987 (`UTF-8''` + encodage pour URL), `HttpClient` avec suivi de progression. Jamais de `FormData` multipart. Envois **un par un** ou deux à la fois au plus ; **Annuler** possible pour un envoi en cours.
- Une ligne par fichier dans un panneau d'envois : progression, puis « En analyse », ou l'erreur traduite du serveur (type refusé avec sa raison, trop gros, quota, nom invalide, fiche archivée…).
- Le jeton n'est envoyé qu'aux appels `/api/` par l'intercepteur existant : vérifier qu'il s'applique aussi à ces requêtes.

## 4. Suivi de l'analyse

- Pastilles d'état : **En analyse** (`PENDING`), **Prêt** (`CLEAN`), **Infecté** (`INFECTED`, avec le message que le fichier a été supprimé par sécurité ; signature non affichée), **Analyse impossible** (`SCAN_FAILED`, bouton **Relancer** pour l'auteur ou un gérant). `UPLOADING` n'apparaît pas dans les listes (le serveur ne le renvoie pas ; sinon, le traiter comme « En cours d'envoi »).
- **Mise à jour automatique** : tant qu'au moins un fichier affiché est « En analyse », relire l'état toutes les **3 secondes**, arrêt au plus tard après **2 minutes** (bouton « Actualiser » ensuite), arrêt quand l'utilisateur quitte l'écran ou que l'onglet du navigateur est caché. Pas de requête si rien n'est en analyse.
- Changement d'état annoncé aux lecteurs d'écran (`aria-live` poli).

## 5. Télécharger

- Seulement pour un fichier « Prêt ».
- Le jeton étant dans un en-tête, un lien simple ne suffit pas : télécharger par `HttpClient` (`responseType: 'blob'`), puis lien temporaire (`URL.createObjectURL`) avec l'attribut `download` et le nom du fichier, puis `revokeObjectURL`.
- **Vérifier sur la pile de recette locale** que la CSP de Caddy (`default-src 'self'`…) laisse passer ce téléchargement dans Chrome et Firefox ; si elle le bloque, **s'arrêter et proposer** (ne pas affaiblir la CSP sans mon accord).
- Erreur réseau en cours de route (contenu altéré : le serveur coupe la connexion) : message d'erreur, jamais de fichier tronqué enregistré.

## 6. Gérer

- **Fichiers** : renommer (même contrôle d'extension que le serveur), déplacer (dialogue de choix de dossier, même navigation chemin + liste, limité à l'espace courant), mettre à la corbeille, relancer l'analyse.
- **Dossiers** : créer, renommer, déplacer, supprimer (seulement vide ; message du serveur sinon). Dossiers types : aucun de ces boutons.
- **Corbeille** de l'espace : liste, **Restaurer** avec le message « remis dans le dossier X » (champ `folder` de la réponse) et « renommé » si un suffixe a été ajouté (`renamed`).
- **Droits dans l'interface** (confort, le serveur décide) :
  - supprimer, restaurer, relancer : auteur ou permission `files.manage` ;
  - toute modification : masquée si la fiche est archivée.
- Confirmations par la boîte de dialogue de l'application (pas `confirm()` du navigateur), en particulier avant la corbeille et la suppression d'un dossier.

## 7. Espace utilisé

Jauge « X utilisés sur Y » (`/files/usage`), corbeille comprise, dans l'en-tête de l'écran Documents. Couleur d'alerte au-delà de 90 % (jetons existants, contraste AA). Le texte dit que la corbeille compte jusqu'à sa purge (30 jours).

## 8. Traductions (FR, AR, EN, test de parité)

- Écrans, boutons, états, messages, dossiers types (`IDENTITY`, `CONTRACTS`, `INVOICES`, `MISC`, `VISAS`, `AGENCY`, `TEMPLATES`), raisons de refus (`NOT_ALLOWED`, `MACROS`, `EXTENSION_MISMATCH`), permission `files.manage`.
- **Journal d'activité** : traduire toutes les nouvelles actions des lots 1a à 2b (`AGENCY_KEYS_DESTROYED`, `FILE_UPLOADED`, `FILE_DOWNLOADED`, `FILE_INFECTED`, `FILE_RENAMED`, `FILE_MOVED`, `FILE_DELETED`, `FILE_RESTORED`, `FILE_PURGED`, `FILE_RESCAN_REQUESTED`, `FOLDER_CREATED`, `FOLDER_RENAMED`, `FOLDER_MOVED`, `FOLDER_DELETED`) et les ajouter à la liste maintenue à la main (`AUDIT_ACTIONS`, dette connue).
- Vocabulaire arabe : rester simple et cohérent avec l'existant ; liste des nouveaux termes arabes dans le compte rendu (relecture par un arabophone, comme d'habitude).

## 9. Tests (Vitest)

- Service d'API : en-têtes du dépôt (type, `X-File-Name` encodé, noms arabes, espaces, guillemets), progression, annulation, téléchargement en blob.
- Contrôles avant envoi : taille, extension, quota.
- Mise à jour automatique : démarre seulement avec un fichier « En analyse », s'arrête à 2 minutes, à la sortie de l'écran, onglet caché (horloge simulée).
- Composants : navigation par le chemin, états vides, pastilles, boutons masqués selon l'auteur, `files.manage` et la fiche archivée, restauration avec dossier indiqué, erreurs du serveur traduites.
- Aucun nom de fichier dans l'URL ni dans la console.
- Parité des traductions ; `prettier --check` et lint propres.

## 10. Contrôles avant le compte rendu

- `npm test`, `npm run build` (taille des chunks : l'écran Documents chargé à la demande).
- **Parcours à la main** sur la pile locale **avec le profil `full`** (ClamAV), avec mon compte fictif : je fermerai d'autres applications pour la mémoire. Déposer un PDF et une photo → « En analyse » puis « Prêt » sans recharger ; télécharger et comparer ; refuser un `.svg` et un fichier trop gros avant l'envoi ; renommer, déplacer, créer un sous-dossier, corbeille, restaurer ; Identité invisible avec un compte sans `identity.read` ; arabe en miroir.
- **Captures** FR et AR à 1366 px et sur téléphone (360 px) des écrans principaux, dans `revue/etape6-lot3/`.
- Pile de recette locale : téléchargement avec la CSP de Caddy (§ 5).
- `git status` : rien d'autre que `frontend/` et le plan.

## 11. Compte rendu et commit

`revue/etape6-lot3-compte-rendu.md` et `revue/etape6-lot3.diff`, avec : captures, nouveaux termes arabes, comportement de la CSP au téléchargement, écarts par rapport au plan, ce qui manque côté API s'il y a lieu.

Commit proposé, sans ligne d'attribution : `feat(frontend): documents screens for customers, travelers and the agency (US-1001)`.

## 12. Additif du 14/12/2026 (lot 3b)

Deux décisions prises le 14/12/2026, à appliquer dans le lot 3b (gestion, corbeille et traductions du journal). Frontend seulement, comme le reste du lot.

### 12.1 Envoi en cours : avertir avant de quitter

- **Navigation dans l'application** : un garde de sortie (`CanDeactivate`) sur l'écran Documents. Il demande une confirmation par la boîte de dialogue de l'application (pas `confirm()` du navigateur). Si l'utilisateur confirme, les envois en cours sont **annulés proprement** (requête interrompue, pas de ligne laissée « en cours »).
- **Fermeture ou rechargement de l'onglet** : un écouteur `beforeunload`, **actif uniquement pendant un envoi** et retiré ensuite. Le texte affiché est celui du navigateur : on ne le personnalise pas.
- **Rien ne s'affiche** s'il n'y a pas d'envoi en cours, ni quand seule l'analyse est en attente (fichier « En analyse » : le serveur continue sans le navigateur).
- **Tests** : garde avec et sans envoi en cours ; écouteur ajouté au début d'un envoi et retiré à la fin (réussite, erreur, annulation).

### 12.2 Extension affichée à part

- Partout où un nom de fichier apparaît (liste, panneau d'envois, corbeille, dialogue de déplacement, messages), le **nom sans extension** va dans un `<bdi>` et l'**extension** dans un élément séparé en `dir="ltr"` (petite étiquette). Un nom arabe ne doit plus s'afficher « pdf.عقد ».
- Le **nom complet** reste dans `aria-label` et dans l'infobulle.
- Un fichier **sans extension** s'affiche avec son nom seul (pas d'étiquette vide).
- **Renommer** : le champ ne modifie que le nom sans extension ; l'extension reste affichée à côté, fixe. Le serveur refuse de toute façon une extension qui ne correspond pas au contenu. Toute raison de faire autrement est signalée dans le compte rendu.
- **Tests** avec des noms arabes, latins, mixtes, sans extension et à double point (« contrat.v2.pdf » : nom « contrat.v2 », extension « pdf »).
