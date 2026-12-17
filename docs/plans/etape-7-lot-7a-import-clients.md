# Étape 7, lot 7a — Moteur d'import Excel et CSV, fiches clients (serveur)

Date : 15 décembre 2026. Références : US-301, US-302, US-303 ; CDC § 5.15 ; ADR-06 (multi-tenant), ADR-10 (file de tâches), ADR-12 (antivirus, types vérifiés sur le contenu), ADR-14 (import/export Excel, à valider ici), ADR-23 (chiffrement par agence), ADR-38 (journal), ADR-40 (erreurs par champ), ADR-41 (doublons signalés, non bloqués) ; modèle de données § 8 (`import_job`, `import_mapping`).

**Décisions du 15/12/2026** :
- nouveau module `dataexchange` ; étape en 4 lots (7a moteur et clients, 7b voyageurs et fournisseurs, 7c export, 7d écrans) ;
- **importer** : nouvelle permission `data.import`, **Gérant seulement** ;
- **doublons probables** : non importés par défaut ; l'aperçu les montre avec la fiche existante ; l'utilisateur peut forcer ligne par ligne ;
- **exporter** (lot 7c) : quiconque voit la liste, avec les mêmes droits ; chaque export journalisé ;
- hors étape : tarifs (US-306), annulation d'un import (US-304) — mais chaque fiche créée garde le lien avec son import pour la rendre possible plus tard.

Serveur seulement. Règles inchangées : outil d'édition seulement, jamais de script qui réécrit un fichier ; aucune donnée réelle (fichiers de test **construits en mémoire**, noms et numéros fictifs, `@example.test`) ; jamais EICAR sur le disque ; aucun secret ; **journaux sans donnée personnelle ni nom de fichier** ; pas de commit sans mon accord. Si le diff dépasse ce qu'une revue peut lire, **proposer un découpage avant de coder** (par exemple 7a1 : dépôt, analyse, lecture, colonnes ; 7a2 : validation, doublons, application, purge).

## 0. À vérifier avant de coder (et me dire en quelques lignes)

1. **Apache POI** : dernière version stable compatible Java 25 ; API de lecture **en flux** des `.xlsx` (sans charger tout le classeur) ; réglages contre les archives piégées (taux de compression minimal, taille maximale d'une entrée, taille maximale d'un tableau d'octets) ; comportement face à un fichier chiffré ou à macros. **Ne rien affirmer de mémoire** : vérifier dans la documentation ou le code de la version retenue. Si POI ne convient pas (mémoire), proposer FastExcel avec les mêmes garanties.
2. **Apache Commons CSV** : version stable.
3. **Module `crm`** : ce qu'il expose déjà pour valider une fiche client, chercher les doublons probables (e-mail, téléphone, ICE) et créer une fiche (avec `confirmDuplicate`). `dataexchange` ne doit utiliser **que** son API publique (Spring Modulith). Si `crm` doit exposer quelque chose de nouveau, le proposer (interface étroite, par exemple `CustomerImportApi`) ; **ne jamais ouvrir ses classes internes**.
4. Services réutilisables de `shared` : `EncryptedObjectStore`, `VirusScanner`, `TaskQueue`, `ApiProblemHandler`, normalisation des téléphones et e-mails.

Si l'un de ces points contredit le plan, s'arrêter et proposer.

## 1. Données (migration V18)

- Permission `data.import` (gérant seulement, sur le modèle de `settings.manage`, V17) et valeur dans `PermissionCode`.
- `import_job` : id, agency_id, entity_type (`CUSTOMER` ; `TRAVELER`, `SUPPLIER` au lot 7b), status (`UPLOADED`, `SCANNING`, `ANALYZING`, `MAPPING`, `VALIDATING`, `READY`, `APPLYING`, `DONE`, `REJECTED`, `FAILED`, `CANCELLED`, `EXPIRED`), format (`XLSX`, `CSV`), original_name (affiché à l'écran, **jamais journalisé**), size, sha256, storage_key, rejection_code, header (JSONB : titres des colonnes, sans valeurs), mapping (JSONB), rows_total, rows_valid, rows_error, rows_duplicate, rows_imported, expires_at, created/updated_at/by, version. RLS `tenant_isolation`.
- `import_row` : id, agency_id, job_id (FK composée), row_number, status (`VALID`, `WARNING`, `ERROR`, `DUPLICATE`, `IMPORTED`, `SKIPPED`), values (JSONB des valeurs lues après correspondance — **effacé à la purge**), errors (JSONB `[{field, code}]`, codes d'ADR-40 ou propres à l'import), warnings (JSONB), duplicate_of (JSONB : identifiants des fiches existantes ou numéros de ligne du fichier), force (bool), created_entity_id. Index (job_id, status, row_number). RLS.
- `import_mapping` : id, agency_id, entity_type, mapping (JSONB : titre de colonne normalisé → champ), updated_at/by ; unique (agency_id, entity_type). RLS.
- Tests d'isolation sur les trois tables (`TenantIsolationTest` doit les voir).

## 2. Parcours et API (préfixe à aligner sur les conventions existantes)

Toutes les routes exigent `data.import`.

| Appel | Rôle |
|---|---|
| `GET /api/v1/imports/templates/customers` | Modèle `.xlsx` (US-301) : titres dans la langue de l'utilisateur, une feuille « Instructions » (champs obligatoires, formats, valeurs permises), listes déroulantes pour le type et la source, **aucune donnée** |
| `POST /api/v1/imports?entityType=CUSTOMER` | Corps brut (`application/octet-stream`), nom en `X-File-Name` (RFC 5987, comme les fichiers), `Content-Length` obligatoire, **5 Mio au plus** → 202 + tâche |
| `GET /api/v1/imports/{id}` | État, compteurs, titres détectés, correspondance proposée, **3 valeurs d'exemple par colonne** au plus (pour aider à choisir) |
| `PUT /api/v1/imports/{id}/mapping` | Correspondance choisie (colonne → champ, ou « ignorer ») → tâche de validation |
| `GET /api/v1/imports/{id}/rows?status=…&page=…` | Lignes de l'aperçu, paginées ; pour un doublon, la fiche existante (identifiant, nom) |
| `POST /api/v1/imports/{id}/confirm` | `{ forceRows: [n…] }` : lignes en doublon à importer quand même → tâche d'application |
| `DELETE /api/v1/imports/{id}` | Abandon avant application : fichier effacé tout de suite |
| `GET /api/v1/imports` | Historique des imports de l'agence |

Transitions contrôlées (409 sinon). Les erreurs sont des `problem+json` traduits FR/AR/EN, **jamais avec une valeur du fichier**.

## 3. Dépôt, antivirus, lecture

1. Fichier lu en flux, borné à 5 Mio, **jamais écrit en clair sur le disque** ; chiffré avec la clé de l'agence (`agencies/<agency_id>/imports/<job_id>`), hors quota.
2. **Type reconnu sur le contenu** : `.xlsx` ou texte CSV seulement. Refusés avec un code clair : `.xls` ancien format, `.xlsm` et tout classeur à macros, classeur chiffré, autre type.
3. **Antivirus** avant toute lecture (tâche) : infecté → `REJECTED`, objet effacé ; ClamAV indisponible → reste `SCANNING`, nouvel essai (fermé par défaut).
4. **Lecture** (tâche) :
   - `.xlsx` : **première feuille seulement**, lecture en flux ; protections contre les archives piégées réglées explicitement ; **formules jamais calculées** (valeur en cache seulement) ; première ligne non vide = titres ; **10 000 lignes** et **50 colonnes** au plus (refus clair au-delà) ; lignes entièrement vides ignorées.
   - CSV : **UTF-8 seulement** (avec ou sans marque BOM) ; un octet non UTF-8 → refus `csv-encoding-unsupported` avec un message qui explique comment enregistrer en « CSV UTF-8 » depuis Excel ; séparateur `;` ou `,` déterminé sur la ligne de titres (ambiguïté → refus) ; guillemets selon le standard.
   - Valeurs : texte nettoyé (espaces en trop, caractères de contrôle, caractères d'inversion du sens du texte refusés comme pour les noms de fichiers).
5. **Correspondance proposée** : d'abord celle mémorisée par l'agence (`import_mapping`), sinon reconnaissance des titres du modèle **dans les trois langues** et de variantes courantes (comparaison sans accents ni casse ni ponctuation). Une colonne inconnue est proposée « ignorée ». Deux colonnes vers le même champ → refus à l'enregistrement de la correspondance.

## 4. Validation et doublons (aperçu)

- **Mêmes règles que la saisie** : la ligne est transformée en la même requête de création que l'API et validée par les mêmes contraintes (ADR-40). Aucune règle recopiée.
- Champs d'un client : type, nom, ICE, IF, RC, e-mail, téléphone, adresse, ville, pays, langue préférée, secteur, source, responsable, notes. Les **contacts d'entreprise** ne sont pas importés dans ce lot (à noter).
- Valeurs à liste (type, source, langue) : code technique **ou** libellé dans l'une des trois langues.
- Pays : code ISO alpha-2 ou nom du pays en français, anglais ou arabe (noms fournis par Java, à vérifier) ; vide → Maroc, comme l'API.
- Responsable : e-mail d'un membre **actif** de l'équipe de l'agence ; vide → l'auteur de l'import ; inconnu → erreur sur le champ.
- **Téléphone perdu par Excel** : une cellule numérique est relue en chiffres ; un numéro marocain de 9 chiffres commençant par 5, 6 ou 7 reçoit son 0 et la ligne porte un **avertissement** visible (`phone-leading-zero-restored`) ; tout autre cas suit la règle normale de l'API.
- **Doublons** :
  - avec la base : même règle qu'à la saisie (e-mail, téléphone ou ICE), dans l'agence seulement ;
  - **dans le fichier** : deux lignes au même e-mail, téléphone ou ICE normalisé → la seconde est un doublon de la première ;
  - une ligne en doublon n'est importée que si elle est dans `forceRows`.
- Ligne en erreur : jamais importée. Les lignes valides peuvent être importées seules (US-303).

## 5. Application

- Tâche rejouable sans effet double : une ligne qui a déjà un `created_entity_id` est sautée.
- Création par l'API publique de `crm`, par **paquets** (par exemple 100 lignes par transaction ; justifier la taille). Une ligne qui échoue à ce moment (doublon apparu entre-temps, contrainte) passe en `ERROR` avec son code, sans bloquer les autres.
- Chaque fiche créée garde le lien vers son import (`import_row.created_entity_id`), pour l'annulation future (US-304).
- Le journal garde ses entrées de création habituelles, plus les actions de l'import (§ 7). Dire dans le compte rendu combien d'entrées un import de 10 000 lignes produit, et si c'est raisonnable.
- Correspondance mémorisée pour l'agence à la confirmation.

## 6. Purge

- À la création d'un import, une tâche de purge est programmée pour `expires_at` (**7 jours**) : objet chiffré effacé, `import_row.values` effacées, statut `EXPIRED` si l'import n'a pas été appliqué. Les compteurs, statuts de lignes et `created_entity_id` restent.
- Abandon (`DELETE`) : effacement immédiat.
- Pas de nouvelle fonction SQL qui traverse les agences.

## 7. Journal d'activité

`IMPORT_STARTED`, `IMPORT_REJECTED`, `IMPORT_APPLIED` (détails : type de fiche, compteurs), `IMPORT_CANCELLED`, `IMPORT_EXPIRED`. **Jamais** le nom du fichier ni une valeur.

## 8. Tests

- **Isolation** : l'agence B ne voit, ne lit, ne confirme, n'abandonne aucun import de A (404) ; ne lit pas sa correspondance mémorisée ; un doublon n'est jamais cherché chez une autre agence.
- **Droits** : sans `data.import` → 403 partout (Commercial, Opérations, Comptable).
- **Fichiers piégés ou refusés**, tous construits en mémoire : archive piégée (taux de compression extrême), `.xlsm`, `.xls`, classeur chiffré, faux `.xlsx` (texte), fichier vide, titres seuls, 10 001 lignes, 51 colonnes, plus de 5 Mio, formules (valeur en cache seulement, jamais calculée).
- **CSV** : UTF-8 avec et sans marque BOM, séparateurs `;` et `,`, guillemets et retours à la ligne dans une cellule, Windows-1256 et UTF-16 refusés.
- **Validation** : chaque champ en erreur avec son code, sans valeur renvoyée ; libellés en trois langues ; pays par code et par nom ; responsable inconnu ; téléphone numérique avec 0 restauré et avertissement.
- **Doublons** : base, fichier, les deux ; ligne forcée importée ; ligne non forcée sautée.
- **Application** : paquets ; tâche rejouée sans doublon ; échec d'une ligne sans bloquer les autres ; correspondance mémorisée.
- **Purge** et abandon : objet effacé, valeurs effacées, compteurs gardés.
- **Antivirus** : infecté rejeté (sans EICAR sur le disque : chaîne construite en mémoire comme aux lots précédents) ; ClamAV indisponible.
- **Journaux** : aucun nom de fichier, aucune valeur de cellule, aucun e-mail.
- `ModularityTests` vert : `dataexchange` dépend de `shared` et de l'API publique de `crm` seulement.

## 9. Contrôles avant le compte rendu

- Tests ciblés puis la CI pour la suite complète si la mémoire du poste ne suffit pas (comme au lot 2a).
- **Pas de parcours à la main sur la pile réelle dans ce lot** : il se fera au lot 7d, avec les écrans (vrai ClamAV, mes comptes fictifs).
- `git status` : `backend/`, le plan, `pom.xml`.

## 10. Compte rendu et commit

`revue/etape7-lot7a-compte-rendu.md` et `revue/etape7-lot7a.diff`, avec : versions et réglages de sécurité retenus pour POI et Commons CSV (et leur source), contrats de l'API pour le lot 7d, codes d'erreur, nombre d'entrées de journal par import, écarts au plan.

Commit proposé, sans ligne d'attribution : `feat(dataexchange): Excel and CSV import engine for customers (US-301, US-302, US-303)`.

## 11. Corrections du 16/12/2026

En cas de contradiction avec les sections précédentes, cette section l'emporte.

**Découpage** :
- **7a1** : migration, permission, dépôt, antivirus, lecture, colonnes (correspondance proposée), modèle, abandon, purge. Commit : `feat(dataexchange): upload, scan and read import files (US-301, US-302)`. Compte rendu : `revue/etape7-lot7a1-compte-rendu.md` et `revue/etape7-lot7a1.diff`.
- **7a2** : API d'import de `crm`, validation, doublons, application.

**Bibliothèques** :
- Apache POI `poi-ooxml` 6.0.1 (repli : 5.5.1) ; Apache Commons CSV 1.14.1.
- Contrôle préalable de l'archive : 60 Mio décompressés au total, 100 entrées, 50 Mio par entrée ; **aucun fichier temporaire**.
- Un test prouve qu'un fichier de 10 000 lignes × 50 colonnes passe sous ces limites ; sinon, s'arrêter.

**Architecture** :
- Responsable : petite interface publique dans `iam` (trouver un membre actif de l'agence par e-mail) ; `dataexchange` dépend de `iam` (dépendance vers un module socle autorisée par l'ADR). Rien de métier dans `shared`.
- `OoxmlClassifier` et `FileNames` passent dans `shared`, sans changer leur comportement ; les tests de `files` restent verts.
- `TaskQueue.enqueueAt` (tâche programmée), avec tests.
- Application : une tâche par paquet de 100 lignes. Elle agit au nom de l'auteur de l'import, qui devient responsable si la cellule est vide.
- Au début de chaque paquet : l'auteur est toujours actif et a toujours `data.import` ; sinon `FAILED` (code `importer-not-allowed`) et rien de plus n'est créé. Test dédié.
- La création d'un client n'est pas journalisée : un import réussi donne 2 entrées (`IMPORT_STARTED`, `IMPORT_APPLIED`).
