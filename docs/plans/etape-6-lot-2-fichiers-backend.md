# Étape 6, lot 2 — Fichiers côté serveur (module `files`)

Date : 10 décembre 2026. Références : US-1001, CDC § 6.2 à 6.4, ADR-09 (fichiers servis par le backend), ADR-10 (file de tâches), ADR-12 (antivirus, quarantaine), ADR-23 (tout chiffré), ADR-06 (multi-tenant), ADR-38 (audit). S'appuie sur les lots 1a (`EncryptedObjectStore`) et 1b (`TaskQueue`, `VirusScanner`).

Décisions du 10/12/2026 :
- **Espaces** : client, voyageur, interne (les dossiers de voyage viendront à l'étape 10).
- **Droits simples** : tout utilisateur de l'agence dépose et télécharge ; dossiers **Identité** réservés à `identity.read` ; suppression par l'auteur du fichier ou par le gérant.
- **Corbeille de 30 jours**, puis effacement définitif.

Backend seulement : les écrans « Documents » viennent au lot 3. Règle de travail inchangée : fichiers modifiés avec l'outil d'édition, jamais par script.

Lot volumineux : si le compte rendu dépasse ce qu'une revue peut lire, **proposer un découpage 2a / 2b avant de coder** (par exemple 2a : modèle, dépôt, analyse, téléchargement ; 2b : corbeille, déplacements, santé, nettoyage).

## 1. Module `files`

- Nouveau module `ma.agencysuite.files`, qui ne dépend que de `shared`.
- **Vérifier qu'un espace existe** (le client, le voyageur) sans que `files` lise les tables de `crm` : `files` expose une interface (par exemple `FileWorkspaceGuard`, un type d'espace par implémentation), que `crm` implémente pour `CUSTOMER` et `TRAVELER`. `crm` dépend donc de `files` (nouvelle dépendance autorisée, à déclarer dans son `package-info.java`). L'espace `INTERNAL` est géré par `files` lui-même. Si Spring Modulith ou une autre structure s'y prête mieux, proposer avant de coder.
- Fiche archivée (client, voyageur) : fichiers lisibles et téléchargeables, **dépôt, renommage, déplacement refusés** (409).

## 2. Modèle (migration V14)

Ajuster le modèle de `04-modele-de-donnees.md` (je mettrai le document à jour après la revue) :

**`folder`** : `id`, `agency_id`, `workspace_type` (`CUSTOMER`, `TRAVELER`, `INTERNAL`), `workspace_id` (nul pour `INTERNAL`), `parent_id`, `name`, `system_key` (code des dossiers types, nul pour un dossier créé par un utilisateur), `sensitive` (dossier Identité), `created_at`, `created_by`, `version`.
- Unicité du nom parmi les frères (`NULLS NOT DISTINCT` pour la racine et l'espace interne) et d'un `system_key` par espace.
- Profondeur maximale 5 ; un dossier ne peut pas devenir son propre descendant.

**`stored_file`** : `id`, `agency_id`, `folder_id`, `name` (nom affiché), `content_type` (détecté sur le contenu), `size`, `sha256` (du contenu en clair), `storage_key`, `key_version`, `status` (`UPLOADING`, `PENDING`, `CLEAN`, `INFECTED`, `SCAN_FAILED`), `scan_signature`, `scanned_at`, `sensitive` (hérité du dossier), `created_at`, `created_by`, `deleted_at`, `deleted_by`, `version`.
- Pas de `file_version` (US-1004 en P2).

**`file_storage_usage`** : `agency_id` (clé), `used_bytes`. Mis à jour **sous verrou de ligne** dans la transaction qui ajoute ou retire un fichier. Le quota vient du palier (`plan.storage_quota_gb`) par l'API interne de `platform`.

**Permission** `files.manage` (gérant seulement) : supprimer, restaurer et relancer l'analyse des fichiers des autres. Libellés FR, AR, EN côté serveur.

RLS `tenant_isolation` sur les trois tables, avec le test de garde existant. Clés étrangères vers `agency`.

## 3. Espaces et arborescence type

Créée **à la première ouverture** de l'espace, de façon idempotente : deux ouvertures simultanées ne doivent pas créer de doublon (test de concurrence).
- **Client** : Identité (sensible), Contrats, Factures, Divers.
- **Voyageur** : Identité (sensible), Visas, Divers.
- **Interne** : Agence, Modèles, Divers.

Les noms des dossiers types sont des **clés de traduction** (`system_key`) : l'interface les affiche dans la langue de l'utilisateur. Un dossier type ne peut être ni renommé, ni déplacé, ni supprimé. Les utilisateurs créent leurs sous-dossiers où ils veulent.

## 4. Dépôt

**Corps brut, pas de multipart** : `POST /api/v1/files/folders/{folderId}/files`, avec `Content-Type: application/octet-stream`, le nom du fichier dans un en-tête (encodé, par exemple `X-File-Name` en RFC 5987) et la taille dans `Content-Length`. Raison : le multipart de Spring écrit les gros fichiers **en clair** dans un dossier temporaire. Le flux de la requête doit aller directement au chiffrement, sans jamais toucher le disque en clair. Vérifier et documenter qu'aucun fichier temporaire n'est créé.

Contrôles, **avant** tout envoi au stockage quand c'est possible :
1. Droits : dossier visible, `identity.read` si le dossier est sensible, fiche non archivée.
2. Taille : `Content-Length` au plus **25 Mo** (paramétrable). Le flux est aussi compté pendant la lecture : au-delà, coupure et refus (413).
3. Nom : 1 à 255 caractères, ni caractère de contrôle, ni `/`, ni `\`, normalisé en NFC. **Jamais journalisé** (un nom de fichier peut contenir un nom de personne).
4. **Type détecté sur les premiers octets du contenu**. Liste blanche : PDF, JPEG, PNG, HEIC/HEIF, Word (`.docx`), Excel (`.xlsx`), CSV et texte brut. Refusés : SVG, HTML, exécutables, archives, documents avec macros (`.docm`, `.xlsm`), anciens formats Office binaires. L'extension doit correspondre au type détecté. Bibliothèque : **Apache Tika** (module de détection seul) si elle reconnaît ces types sans tirer tous les analyseurs ; **vérifier la version, le module exact et ce qu'il détecte pour les fichiers Office**, et citer la source. Sinon, s'arrêter et proposer.
5. **Quota** : usage + taille ≤ quota du palier (refus 413, code `storage-quota-exceeded`).

Déroulé, pour n'avoir jamais d'objet sans fiche ni de fiche sans objet :
1. Transaction 1 : fiche en `UPLOADING` et réservation de la taille dans `file_storage_usage`.
2. Hors transaction : envoi chiffré au stockage, sous la clé `agencies/<agency_id>/files/<file_id>`, avec calcul du SHA-256 au passage.
3. Transaction 2 : fiche en `PENDING`, enregistrement de la tâche `FILE_SCAN`, entrée d'audit `FILE_UPLOADED`.
4. Échec à l'étape 2 ou 3 : suppression de l'objet si besoin, de la fiche, et libération de la réservation.
5. **Tâche périodique de nettoyage** : fiches `UPLOADING` de plus d'une heure (instance arrêtée en cours d'envoi) → objet supprimé s'il existe, fiche supprimée, usage libéré.

Réponse `201` avec la fiche (statut `PENDING`).

## 5. Analyse antivirus (tâche `FILE_SCAN`)

Le gestionnaire s'exécute dans le périmètre de l'agence, comme toute tâche. Il lit l'objet **déchiffré en flux** et l'envoie à `VirusScanner`. Il doit être rejouable sans effet double, comme l'exige la file.
- **Sain** → `CLEAN`, `scanned_at`.
- **Infecté** → `INFECTED`, signature conservée, **objet effacé du stockage**, usage libéré, audit `FILE_INFECTED`. La fiche reste visible avec le motif.
- **Antivirus indisponible** → échec de la tâche, nouvel essai selon la file. Si la tâche finit en `FAILED`, le fichier passe en `SCAN_FAILED`, toujours en quarantaine. Prévoir un nombre d'essais adapté à ce type de tâche (par exemple 10) si la file le permet.
- **Relancer l'analyse** d'un fichier `SCAN_FAILED` : `POST /files/{id}/rescan`, par l'auteur ou avec `files.manage`.
- Un fichier non `CLEAN` n'est **jamais** téléchargeable, quel que soit son statut.

## 6. Téléchargement et consultation

`GET /api/v1/files/{id}/content` :
- fichier `CLEAN` et non supprimé seulement ;
- `identity.read` si le fichier est sensible ;
- déchiffrement en flux.

En-têtes : `Content-Type` = type détecté, `Content-Disposition: attachment` avec le nom encodé (RFC 6266 / 5987), `X-Content-Type-Options: nosniff`, `Cache-Control: no-store`, `Content-Security-Policy: sandbox`.

**Contenu altéré** (dette du lot 1a) : si le déchiffrement échoue en cours de route, la connexion est **coupée**, jamais terminée proprement. Le client doit voir une erreur, pas un fichier tronqué. Écrire le test.

Chaque téléchargement est inscrit au journal d'audit (`FILE_DOWNLOADED`, identifiant du fichier, sans son nom).

Listes : `GET /folders/{id}/files`, `GET /files/{id}`, avec pagination comme le reste de l'API. Sans `identity.read`, un dossier sensible et son contenu ne sont **ni listés ni accessibles** (404, pour ne pas révéler leur existence).

## 7. Dossiers, renommage, déplacement, corbeille

- **Dossiers utilisateur** : créer, renommer, déplacer dans le même espace, supprimer s'il est vide.
- **Fichiers** : renommer, déplacer dans le même espace.
  - Un fichier sensible ne peut pas sortir d'un dossier sensible.
  - Un fichier qui entre dans un dossier sensible devient sensible, et le déplacement demande `identity.read`.
- **Corbeille** : supprimer → `deleted_at` ; le fichier disparaît des listes. Supprimer et restaurer sont réservés à l'auteur ou à `files.manage`.
  - Liste de la corbeille par espace.
  - Restauration dans le dossier d'origine, ou à la racine de l'espace si le dossier n'existe plus.
  - Le quota compte les fichiers de la corbeille.
  - **Purge** par tâche périodique : au-delà de 30 jours (paramétrable), objet effacé, fiche supprimée, usage libéré.
- Audit : `FILE_DELETED`, `FILE_RESTORED`, `FILE_PURGED`, `FOLDER_CREATED`, `FOLDER_DELETED`, avec des codes seulement, jamais de nom.

## 8. Quota et santé

- `GET /api/v1/files/usage` : octets utilisés et quota du palier.
- **`/actuator/health`** : un indicateur pour le stockage (le compartiment existe) et un pour ClamAV (`ping()`).
  - L'état global, et la sonde de santé de Compose en recette, ne doivent **pas** passer à `DOWN` parce que ClamAV est arrêté : l'application tourne, les fichiers attendent. Par exemple, ClamAV dans un groupe à part.
  - Vérifier comment Spring Boot 4.1 gère les groupes et l'agrégation des états, et citer la source.
  - Rien de plus n'est exposé publiquement : `/actuator` reste fermé par Caddy.

## 9. API et traductions

- Endpoints sous `/api/v1/files/…`, documentés dans OpenAPI : espaces (`/workspaces/{type}/{id}/folders`, `/workspaces/internal/folders`), dossiers, fichiers, contenu, corbeille, relance, usage.
- Erreurs au format problem+json traduites FR, AR, EN : type refusé, trop gros, quota, fichier en quarantaine, infecté, dossier non vide, dossier type intouchable, fiche archivée, nom invalide.
- Actions d'audit : traductions **côté interface** au lot 3. À noter dans le compte rendu.

## 10. Tests

- **Isolation** : RLS des trois tables en SQL direct ; un utilisateur de l'agence A ne voit, ne télécharge, ne déplace et ne supprime rien de B (404) ; `TenantIsolationTest` à jour.
- **Dépôt** :
  - types acceptés ;
  - types refusés, dont un faux PDF (HTML renommé), un SVG, un `.docm`, un exécutable renommé en `.jpg` ;
  - taille : limite exacte acceptée, limite + 1 refusée, `Content-Length` menteur coupé en cours de flux ;
  - quota atteint, et deux dépôts simultanés qui ne dépassent pas le quota ensemble ;
  - nom invalide ;
  - fiche archivée ;
  - aucun fichier temporaire en clair créé pendant un dépôt.
- **Cohérence** : échec de la base après l'envoi → objet supprimé ; échec du stockage → fiche supprimée ; nettoyage des `UPLOADING` anciens.
- **Analyse** avec le faux serveur clamd du lot 1b : sain, infecté (objet effacé, usage libéré), indisponible puis rétabli, `SCAN_FAILED` puis relance. Plus **un parcours complet avec le vrai ClamAV** (conteneur du lot 1b) : dépôt d'EICAR construit en mémoire → `INFECTED`.
- **Téléchargement** : seulement `CLEAN` ; en-têtes ; contenu identique octet pour octet ; objet altéré → connexion coupée ; audit.
- **Droits** : sans `identity.read`, dossier Identité invisible (404), dépôt et téléchargement refusés ; suppression par l'auteur et par le gérant oui, par un autre utilisateur non.
- **Arborescence** : création idempotente et concurrente, dossiers types intouchables, profondeur, cycles, déplacements sensibles.
- **Corbeille** : suppression, restauration (dossier d'origine, puis racine), purge à 30 jours (horloge injectée), quota.
- **Journaux** : aucun nom de fichier, aucun contenu (journaux capturés).
- `ModularityTests` vert, avec la nouvelle dépendance `crm` → `files`.

## 11. Hors périmètre

Écrans (lot 3) ; logo de l'agence (lot 4) ; aperçu (US-1002) ; partage externe (US-1003) ; versions (US-1004) ; écran « qui a consulté » (US-1005, mais l'audit des téléchargements est fait ici) ; dépôt par blocs avec reprise ; espaces dossier de voyage et événement ; purge des pièces d'identité après le voyage (étape 8, RG-15).

## 12. Contrôles avant le compte rendu

- `.\mvnw.cmd verify` vert (avant : 799), `ModularityTests` vert.
- **Parcours à la main sur la pile locale avec le profil `full`**, par l'API avec un jeton de test, comme aux lots précédents :
  - dépôt d'un PDF → `PENDING` puis `CLEAN` en quelques secondes → téléchargement identique ;
  - dépôt d'un fichier refusé ;
  - ClamAV arrêté → le fichier reste `PENDING`, puis passe `CLEAN` au redémarrage ;
  - corbeille et restauration.
- Pile de recette locale (projet jetable) : backend `healthy` avec ClamAV arrêté ; V14 appliquée avec `agencysuite_owner`.
- `git status` : aucun secret, aucun `.env`, aucun fichier EICAR, aucun fichier de test volumineux versionné (les générer en mémoire).

## 13. Compte rendu

`revue/etape6-lot2-compte-rendu.md` et `revue/etape6-lot2.diff`. Préciser :
- les sources (Tika, groupes de santé de Spring Boot) ;
- la liste exacte des types détectés et acceptés ;
- les temps mesurés (dépôt et analyse d'un fichier de 25 Mo) ;
- les écarts par rapport au plan ;
- les traductions laissées au lot 3.

Commit proposé (sans ligne d'attribution) : `feat(files): file storage with quarantine, antivirus scan, quota and trash (V14)`.
