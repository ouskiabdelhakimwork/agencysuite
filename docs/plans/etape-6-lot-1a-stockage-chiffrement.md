# Étape 6, lot 1a — Stockage S3 et chiffrement par clé d'agence

Date : 7 décembre 2026. Références : ADR-09 (révisé le 07/12 : stockage jamais exposé, fichiers servis par le backend), ADR-23 (révisé : tous les fichiers chiffrés), ADR-06 (multi-tenant), ADR-33 (crypto-destruction), ADR-44 (logo sous `branding/`).

Le lot 1 « Fondations » de l'étape 6 est découpé en deux pour garder des revues lisibles :
- **1a (ce plan)** : accès au stockage S3 et chiffrement des contenus avec la clé de l'agence ;
- **1b (plan suivant)** : file de tâches dans PostgreSQL (ADR-10) et antivirus ClamAV (ADR-12).

Aucun écran, aucun endpoint public dans ce lot : ce sont des briques internes, prouvées par des tests.

## 1. Où ranger le code

Ces briques serviront à plusieurs modules : `files` (étape 6), `platform` (logo, ADR-44), `ocr` et `crm` (numéros d'identité chiffrés, étape 8), devis PDF (étape 9). Elles vont donc dans **`shared`** (module ouvert) :
- `shared/storage` : accès au stockage objet ;
- `shared/crypto` : clés d'agence et chiffrement.

Si Spring Modulith ou une règle de `CLAUDE.md` s'oppose à une table appartenant à `shared` (§ 3.2), **s'arrêter et proposer** une alternative (par exemple un module `keyring` dédié) au lieu de contourner.

## 2. Stockage S3 (`shared/storage`)

### 2.1 Interface

Une interface étroite, sans type du SDK AWS dans sa signature, par exemple `ObjectStorage` :
- `put(key, InputStream, contentLength)` ; `get(key)` → flux ; `delete(key)` ; `exists(key)`.
- Les clés d'objet sont construites par l'appelant selon ADR-09 (`agencies/<agency_id>/…`, `branding/<agency_id>/…`) : l'interface **refuse** une clé vide, absolue, contenant `..`, des caractères de contrôle, ou ne commençant pas par un préfixe connu (test).
- Flux en continu : jamais de fichier entier en mémoire.
- Aucune URL présignée (ADR-09 révisé) : ne pas l'implémenter.

### 2.2 Implémentation

- SDK **AWS pour Java v2** (client S3), version exacte vérifiée et figée dans `pom.xml`. Mode « path-style » (SeaweedFS), point d'accès configurable.
- Configuration par variables d'environnement, sans valeur par défaut pour les secrets :
  `STORAGE_S3_ENDPOINT`, `STORAGE_S3_REGION`, `STORAGE_S3_BUCKET`, `STORAGE_S3_ACCESS_KEY`, `STORAGE_S3_SECRET_KEY`.
- **Toujours avec des identifiants**, y compris en local : configurer SeaweedFS avec une identité S3 (fichier de configuration S3 de SeaweedFS ou mécanisme équivalent : **vérifier dans la documentation de SeaweedFS 4.56** et citer la source), les clés venant de `deploy/.env` (vides dans `.env.example`). Un accès anonyme doit être refusé (test manuel décrit dans le compte rendu).
- Compartiment : créé par une étape d'initialisation de l'environnement (script ou service d'initialisation dans Compose), **pas** par l'application au démarrage. L'application vérifie au démarrage qu'il existe et échoue clairement sinon (message sans secret).
- Erreurs : une erreur de stockage devient une exception de l'application, journalisée **sans** clé d'accès, sans contenu, et sans nom de fichier saisi par un utilisateur.

### 2.3 Environnements

- **Local** (`deploy/docker-compose.yml`) : identité S3 sur le service SeaweedFS existant, initialisation du compartiment, variables dans `deploy/.env.example`.
- **Recette** (`deploy/recette/`) : ajouter SeaweedFS (même version figée, `4.56`) sur le réseau `data` (interne, jamais publié), volume nommé, identité S3, initialisation du compartiment, variables dans `.env.example` ; durcissement comme les autres services (exceptions notées). Mettre à jour le README de recette (premier démarrage, sauvegarde : le volume SeaweedFS fait partie de ce qu'il faudra sauvegarder au lot 5 de la recette).
- **Tests** : SeaweedFS dans Testcontainers (conteneur générique, même image figée), avec identité S3.

## 3. Chiffrement (`shared/crypto`)

### 3.1 Principe (ADR-23)

- **Clé maître** : 32 octets aléatoires, en Base64, dans `AGENCYSUITE_MASTER_KEY` (secret d'environnement, vide dans les `.env.example`), lue au démarrage ; jamais journalisée, jamais renvoyée. Derrière une interface (`MasterKeyProvider` ou équivalent) pour brancher plus tard un coffre (OpenBao ou KMS) sans toucher au reste. Identifiant de version de clé maître dans la configuration, pour la rotation future.
- **Clé de données par agence** : créée à la première utilisation, stockée **chiffrée par la clé maître** dans `agency_encryption_key`. Jamais en clair en base, jamais dans un journal.
- **Contenus** : chiffrement authentifié **par blocs, adapté aux flux** (le déchiffrement ne livre jamais un octet non authentifié), avec des **données associées** qui lient le contenu à son agence et à sa clé d'objet : un objet déplacé ou recopié sous une autre agence ou une autre clé ne se déchiffre pas.
- Bibliothèque : **Google Tink** (chiffrement en flux authentifié et chiffrement d'enveloppe) **si** elle couvre ces besoins ; vérifier la version, l'API exacte et le type de clé (par exemple une clé de flux AES-256-GCM-HKDF) dans sa documentation, et le citer. **Ne pas écrire d'algorithme de chiffrement à la main.** Si Tink ne convient pas, s'arrêter et expliquer.
- Les ciphertexts portent la version de la clé utilisée (rotation possible plus tard sans tout rechiffrer).

### 3.2 Table `agency_encryption_key` (migration V12)

Colonnes indicatives (`04-modele-de-donnees.md`, § 2.3) : `id`, `agency_id`, `key_version`, `wrapped_key` (clé de données chiffrée par la clé maître), `master_key_version`, `created_at`, `retired_at`, `destroyed_at`. `hmac_key_wrapped` (index aveugle, ADR-24) **n'est pas** créée ici : elle viendra avec l'étape 8.
- RLS `tenant_isolation` (test de garde existant), clé étrangère vers `agency`.
- Une seule clé active par agence (index unique partiel).
- Création concurrente de la première clé d'une agence : une seule doit gagner, l'autre réutilise (test de concurrence).

### 3.3 Interface de service

Par exemple `AgencyCipher` (noms à adapter au style du code) :
- `encryptingStream(agencyId, objectKey, OutputStream)` / `decryptingStream(agencyId, objectKey, InputStream)` ;
- `destroyKeys(agencyId)` : **crypto-destruction** (ADR-33) : efface la clé enveloppée, garde la ligne avec `destroyed_at`. Méthode interne, **aucun endpoint** dans ce lot ; journalisée dans `audit_log` (action nouvelle, codes seulement).
- L'agence vient **toujours** du périmètre courant (`TenantContext`) ou est vérifiée contre lui : un appel pour une autre agence que celle du périmètre est refusé (test).

### 3.4 Assemblage stockage + chiffrement

Un service qui écrit et lit un objet **chiffré** (par exemple `EncryptedObjectStore`) : chiffre en flux vers `ObjectStorage.put`, déchiffre en flux depuis `get`. C'est lui que `files` utilisera au lot 2 ; `ObjectStorage` reste utilisable seul pour des besoins non chiffrés (aucun au départ).

## 4. Tests

- **Stockage** (SeaweedFS réel) : écrire, lire, supprimer, objet absent, clé refusée (cas du § 2.1), gros flux (par exemple 30 Mo) sans tout charger en mémoire.
- **Chiffrement** :
  - aller-retour exact pour des tailles variées (vide, 1 octet, limite de bloc, plusieurs Mo) ;
  - le contenu stocké n'est pas le contenu clair (ni en entier ni en partie reconnaissable) ;
  - un octet modifié dans l'objet stocké → échec du déchiffrement, **sans** livrer de données ;
  - même contenu, autre agence ou autre clé d'objet → échec ;
  - après `destroyKeys`, lecture impossible ; les autres agences ne sont pas touchées ;
  - clé maître absente ou mal formée → démarrage refusé avec un message clair et sans secret ;
  - la clé maître n'apparaît dans aucun journal (test sur les journaux capturés).
- **Isolation** : RLS de `agency_encryption_key` en SQL direct ; un périmètre d'agence A ne peut pas obtenir la clé de B.
- `ModularityTests` vert.

## 5. Hors périmètre

Pas de table `folder` ni `stored_file`, pas d'endpoint, pas d'antivirus, pas de file de tâches (lot 1b), pas de coffre de secrets (avant la production), pas d'index aveugle (étape 8), pas de logo (lot 4).

## 6. Contrôles avant le compte rendu

- `.\mvnw.cmd verify` vert (avant / après), `ModularityTests` vert.
- Pile locale : SeaweedFS avec identité, compartiment créé, accès anonyme refusé.
- Pile de recette locale : démarrage complet avec SeaweedFS et la clé maître, backend `healthy`, migration V12 appliquée avec `agencysuite_owner`.
- `git status` : aucun secret, aucun `.env`.

## 7. Compte rendu

`revue/etape6-lot1a-compte-rendu.md` et `revue/etape6-lot1a.diff` (backend, deploy). Préciser : versions (SDK AWS, Tink), type de clé et format retenus, sources de documentation, mécanisme d'identité de SeaweedFS, surcoût de taille d'un objet chiffré, temps de chiffrement d'un fichier de 25 Mo.

Commits proposés (sans ligne d'attribution) :
- `feat(shared): S3 object storage with credentials, SeaweedFS in local and recette stacks` ;
- `feat(shared): per-agency envelope encryption for stored objects (V12)`.
