# Étape 6, lot 2b — Fichiers : gestion, corbeille, maintenance et santé

Date : 11 décembre 2026. Suite du lot 2a (commit `a4752a6`, V14). Plan de référence : `docs/plans/etape-6-lot-2-fichiers-backend.md` (§ 7, 8, 10 à 13) ; ce document précise ce qui reste et les décisions prises depuis.

Règles inchangées : outil d'édition seulement, jamais de script qui réécrit un fichier ; sources officielles citées ; aucun fichier en clair sur disque ; piles de test jetables, ma pile locale jamais touchée ; pas de commit sans mon accord.

## 1. Dossiers utilisateur

- Créer, renommer, déplacer (dans le même espace), supprimer.
- Règles :
  - profondeur maximale 5, pas de cycle ;
  - nom unique parmi les frères (contrainte de V14, reconnue par son nom → 409) ;
  - mêmes règles de nom que les fichiers ;
  - un nom identique à une clé de dossier type est refusé à la racine.
- Un dossier créé dans un dossier sensible est **sensible** ; un dossier sensible ne peut pas sortir de l'arborescence sensible.
- Dossiers types : ni renommés, ni déplacés, ni supprimés (409).
- Suppression d'un dossier : seulement s'il ne contient **ni sous-dossier ni fichier hors corbeille**. Les fichiers de la corbeille qui y étaient rattachés seront restaurés à la racine de l'espace (§ 3).
- Fiche archivée : aucune modification (409, comme le dépôt).
- Audit : `FOLDER_CREATED`, `FOLDER_RENAMED`, `FOLDER_MOVED`, `FOLDER_DELETED` (codes et identifiants, jamais de nom).

## 2. Fichiers : renommer et déplacer

- Renommer : mêmes règles de nom qu'au dépôt ; l'extension doit rester cohérente avec le type détecté (sinon 415 `EXTENSION_MISMATCH`).
- Déplacer : dans le même espace. Un fichier sensible ne sort pas d'un dossier sensible. Un fichier qui entre dans un dossier sensible devient sensible, et le déplacement demande `identity.read`.
- Droits : tout utilisateur qui voit le fichier peut le renommer ou le déplacer. **Hypothèse à confirmer dans le compte rendu** si cela te paraît trop large.
- Audit : `FILE_RENAMED`, `FILE_MOVED`.

## 3. Corbeille

- Supprimer (`DELETE /files/{id}`) : `deleted_at`, `deleted_by`. Réservé à l'auteur ou à `files.manage`.
- Liste de la corbeille par espace, en respectant `identity.read`.
- Restaurer (`POST /files/{id}/restore`), réservé à l'auteur ou à `files.manage` :
  - dans le dossier d'origine s'il existe encore, sinon à la racine de l'espace ;
  - en cas de conflit de nom, suffixe ` (2)`, ` (3)`… avant l'extension.
- Le quota compte la corbeille jusqu'à la purge.
- Un fichier en corbeille n'est ni téléchargeable ni analysable.
- Audit : `FILE_DELETED`, `FILE_RESTORED`, `FILE_PURGED` (ce dernier par l'acteur `SYSTEM`).

## 4. Maintenance périodique (toutes agences)

**Fonction SQL dédiée (migration V15)**, décidée le 10/12, sur le modèle de V13. Elle ne fait **que dire quelles agences ont du travail**, sans rien modifier :
- `SECURITY DEFINER`, `search_path` figé, `REVOKE ALL ... FROM PUBLIC`, `EXECUTE` au seul `agencysuite_app` ;
- paramètres bornés et vérifiés dans la fonction (heure proche de `now()`, seuils dans des intervalles raisonnables, nombre maximal d'agences rendues) ;
- rend **uniquement des identifiants d'agences**.

Ensuite, chaque agence est traitée **dans son propre périmètre** (`runAsAgency`, acteur `SYSTEM`), par lots bornés, avec Hibernate et la RLS. Les travaux sont rejouables sans effet double et sûrs avec plusieurs instances (verrous de ligne ou `SKIP LOCKED`).

Travaux :
1. **Envois interrompus** : fiches `UPLOADING` de plus d'une heure → objet supprimé s'il existe, fiche supprimée, réservation libérée.
2. **Analyses perdues** : fiches `PENDING` plus anciennes que la durée totale des reprises de `FILE_SCAN` (plus une marge), sans tâche vivante. C'est le cas d'une tâche mise en échec par la fonction SQL (`LEASE_EXPIRED`), sans rappel. Elles passent en `SCAN_FAILED`.
3. **Purge de la corbeille** : fichiers supprimés depuis plus de 30 jours (paramétrable) → objet effacé, fiche supprimée, usage libéré, audit `FILE_PURGED`.
4. **Objets restés après un `INFECTED`**, si l'effacement a pu échouer sans annuler la transaction. Sinon, expliquer pourquoi ce cas ne peut pas se produire.

Planification : une boucle `@Scheduled` (par exemple toutes les 15 minutes, paramétrable), coupée en test par une propriété comme l'exécuteur de tâches ; une méthode pour la lancer à la main dans les tests (horloge injectée).

## 5. Quota et santé

- `GET /api/v1/files/usage` : octets utilisés (corbeille comprise) et quota du palier.
- **Indicateurs de santé** (décision du 10/12) :
  - stockage : le compartiment répond ;
  - ClamAV : `ping()` ; arrêté → statut **`DEGRADED`**, hors de l'ordre de l'agrégateur, pour que **`/actuator/health` reste `UP`**.
  - Test qui le prouve, avec la source Spring Boot 4.1 citée.
  - `/actuator/health/readiness`, la sonde de Compose en recette, ne doit pas dépendre de ClamAV.
  - **Stockage indisponible** : dire dans le compte rendu s'il doit faire passer l'état à `DOWN`, et proposer.

## 6. Recette : limite de Caddy

`deploy/recette/Caddyfile` limite aujourd'hui tout corps de requête à 10 Mo, alors que le dépôt accepte 25 Mio.
- Autoriser **26 Mio** (25 Mio + marge) **seulement** sur la route de dépôt (`POST /api/v1/files/folders/*/files`), avec un matcher nommé. Garder 10 Mo partout ailleurs.
- Vérifier la syntaxe et les unités (`MB` / `MiB`) de `request_body` dans la documentation de **Caddy 2.11** et citer la source.
- Vérifier aussi que les délais du proxy (`reverse_proxy`) ne coupent pas un envoi de 25 Mio sur une connexion lente.
- Test sur la pile de recette jetable : dépôt de 25 Mio accepté de bout en bout ; 30 Mio refusés **par Caddy** (413) sur la route de dépôt ; 11 Mo refusés sur une autre route.

## 7. Audit de la relance

`POST /files/{id}/rescan` → `FILE_RESCAN_REQUESTED` (identifiant, jamais le nom).

## 8. Vrais fichiers Office

Je te fournis un `.docx` et un `.xlsx` créés sur mon poste (contenu fictif « Document de test »), et peut-être un fichier exporté par LibreOffice ou Google Docs. Demande-moi où ils sont.
1. Ouvre-les comme des ZIP **sans les modifier** et dis-moi à quelle position se trouve `[Content_Types].xml`, et si `OoxmlClassifier` les accepte.
2. Avant de les versionner dans `src/test/resources` : **retire `docProps/core.xml` et `docProps/app.xml`**, et leurs références dans `[Content_Types].xml` et `_rels/.rels`, ou remplace leur contenu par des valeurs neutres. **Montre-moi le résultat** (liste des entrées, contenu XML de ce qui reste dans `docProps` s'il en reste) et attends mon accord.
3. Ajoute un test qui classe ces fichiers. Si un générateur courant place `[Content_Types].xml` au-delà de la partie lue, **arrête-toi** et propose un réglage (par exemple une partie lue plus grande), sans affaiblir les protections contre les bombes.

## 9. Traductions

Toujours au lot 3 (interface) : nouvelles actions d'audit, statuts, raisons de refus, dossiers types, `files.manage`. Les erreurs problem+json de ce lot sont traduites côté serveur (FR, AR, EN).

## 10. Tests

- **Dossiers** : création, renommage, déplacement, suppression ; profondeur, cycles, doublons, noms réservés, dossiers types intouchables, sensibilité héritée, fiche archivée.
- **Fichiers** : renommage (extension incohérente refusée), déplacements entre dossiers sensibles et normaux, `identity.read`.
- **Corbeille** : suppression par l'auteur, par le gérant, refus pour un tiers ; restauration (dossier d'origine, racine, conflit de nom) ; téléchargement refusé en corbeille ; quota.
- **Maintenance** : V15 bornée (un test par borne refusée, `PUBLIC` sans `EXECUTE`, seuls des identifiants rendus, RLS intacte en SQL direct) ; les quatre travaux avec horloge injectée ; deux instances en parallèle sans double traitement ; aucune agence ne touche les fichiers d'une autre.
- **Santé** : ClamAV arrêté → `/actuator/health` `UP`, détail `DEGRADED` ; readiness inchangée.
- **Office** : les échantillons réels (§ 8).
- **Journaux** : aucun nom de fichier ni de dossier.
- Isolation : `FilesIsolationTest` étendu aux nouveaux endpoints (404 pour une autre agence).

## 11. Contrôles avant le compte rendu

- **Mémoire du poste** : je fermerai ma pile Docker avant le `verify`. Si la mémoire manque, rejoue les classes du module `files` et les classes modifiées, puis dis-le ; la CI fera le build complet.
- Parcours à la main sur une pile jetable : créer un dossier, déplacer un fichier, le mettre en corbeille, le restaurer, purge forcée (horloge ou réglage), `/files/usage`, santé avec ClamAV arrêté.
- Pile de recette jetable : V15 jouée par `agencysuite_owner` ; backend `healthy` avec ClamAV arrêté ; limites de Caddy (§ 6).
- `git status` : aucun secret, aucun `.env`, aucun fichier Office non nettoyé, aucun EICAR.

## 12. Compte rendu et commit

`revue/etape6-lot2b-compte-rendu.md` et `revue/etape6-lot2b.diff`, avec :
- les sources (Caddy, Spring Boot) ;
- la position de `[Content_Types].xml` dans les vrais fichiers ;
- les réponses aux hypothèses (§ 2, § 5) ;
- les écarts par rapport au plan.

Commit proposé, sans ligne d'attribution : `feat(files): folders, trash, maintenance and health (V15)`.
