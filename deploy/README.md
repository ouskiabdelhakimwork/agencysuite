# Environnement local (docker compose)

Services d'infrastructure pour développer AgencySuite sur un poste. Usage **local uniquement** : ports publiés sur `127.0.0.1`, mots de passe de développement. Le stockage S3 est, lui, protégé par une identité (voir « Stockage objet S3 et clé maître »).

| Service | Rôle | Adresse locale | Profil |
|---|---|---|---|
| PostgreSQL 18 | Bases `agencysuite` et `keycloak` | `localhost:5432` | base |
| Keycloak 26.8.2 | Identité (realms `agencysuite` et `platform`) | http://localhost:8180 | base |
| SeaweedFS 4.56 | Stockage compatible S3 (remplace MinIO), **avec identité S3** | http://localhost:8333 | base |
| `seaweedfs-init` | Crée le compartiment, puis s'arrête (service ponctuel) | — | base |
| RabbitMQ 4 | File de messages | console http://localhost:15672 | base |
| Mailpit | Capture des e-mails envoyés | http://localhost:8025 | base |
| ClamAV 1.5.5 | Antivirus (démon clamd) | `localhost:3310` (sans protection : jamais ailleurs que sur `127.0.0.1`) | full |
| Gotenberg 8 | Rendu PDF par Chromium | http://localhost:3000 | full |

## Démarrer

```powershell
cd deploy
Copy-Item .env.example .env      # une seule fois, puis changer les mots de passe dans .env
                                 # et remplir les 3 valeurs vides du stockage (voir plus bas)
                                 # poste Windows avec Rancher Desktop : DEPLOY_HOST_DIR aussi (voir ci-dessous)
docker compose up -d             # pile de base (~2 à 3 Go de mémoire)
docker compose --profile full up -d   # pile complète (~4 Go), ClamAV : voir « Antivirus ClamAV »
docker compose ps
```

Arrêter : `docker compose stop`. Tout effacer, données comprises : `docker compose down -v`.

### Poste Windows avec Rancher Desktop : `DEPLOY_HOST_DIR`

Si `docker compose up -d` échoue en créant PostgreSQL ou Keycloak avec `invalid volume specification: 'D:\…\deploy\postgres\init:/docker-entrypoint-initdb.d:ro'` : le moteur Docker de Rancher Desktop tourne dans WSL et **n'accepte pas un chemin Windows** (`D:\…`) pour un montage de dossier. Compose résout `./postgres/init` en `D:\…\deploy\postgres\init` et le moteur le refuse, que le montage soit écrit en syntaxe courte ou longue. Il faut lui donner le dossier `deploy/` **tel que WSL le voit** (`/mnt/d/…`), dans `deploy/.env` :

```powershell
# Dans deploy\ : affiche la ligne à ajouter à .env (rien n'est modifié)
$p = (Get-Location).Path
"DEPLOY_HOST_DIR=" + '/mnt/' + $p.Substring(0, 1).ToLower() + ($p.Substring(2) -replace '\\', '/')
```

Par exemple `DEPLOY_HOST_DIR=/mnt/d/ITS/BOL/TEST PARC/Yassir/projet sa/git/deploy`. La variable a une ligne vide dans `.env.example` : **la laisser vide** partout ailleurs (Linux, CI, autre poste) donne les chemins relatifs d'origine, rien ne change. Même principe que `RECETTE_HOST_DIR` pour la pile de recette (`deploy/recette/README.md`). Les montages de volumes nommés (`postgres-data`…) ne sont pas concernés.

## Vérifications du lot 3

1. `docker compose ps` : tous les services à l'état `running` (PostgreSQL `healthy`).
2. **Keycloak** : http://localhost:8180, connexion avec `KC_ADMIN_USER` / `KC_ADMIN_PASSWORD` de `.env`. Les realms `agencysuite` et `platform` existent.
3. **Keycloak en arabe** :
   - dans le realm `agencysuite`, créer un utilisateur de test (onglet Users), lui donner un mot de passe (onglet Credentials) ;
   - ouvrir http://localhost:8180/realms/agencysuite/account, choisir **العربية** dans le sélecteur de langue de la page de connexion ;
   - vérifier : textes en arabe, page affichée de droite à gauche.
4. **E-mails** : sur la page de connexion, « Mot de passe oublié » avec l'e-mail de l'utilisateur de test, puis vérifier que l'e-mail arrive dans Mailpit (http://localhost:8025).
5. **RabbitMQ** : http://localhost:15672 avec `RABBITMQ_USER` / `RABBITMQ_PASSWORD`.
6. **SeaweedFS** : voir « Stockage objet S3 et clé maître » (identité S3, compartiment créé, accès anonyme refusé).
7. **PostgreSQL** : `docker compose exec postgres psql -U agencysuite -c "\l"` liste `agencysuite` et `keycloak`.
8. **Gotenberg** (profil full) : rendu de la facture arabe du banc d'essai :
   ```powershell
   Copy-Item ..\tools\pdf-poc\src\main\resources\invoice-ar.html $env:TEMP\index.html
   curl.exe -s -o $env:TEMP\gotenberg-ar.pdf -F "files=@$env:TEMP\index.html" http://localhost:3000/forms/chromium/convert/html
   Start-Process $env:TEMP\gotenberg-ar.pdf
   ```
   Le PDF doit être identique à `chromium-ar.pdf` du banc d'essai (lettres liées, tableau RTL, montants lisibles).

## Stockage objet S3 et clé maître (étape 6, lot 1a)

Le backend range les fichiers dans SeaweedFS (API S3) et les **chiffre** avec la clé de l'agence ; cette clé est elle-même chiffrée par une **clé maître**. Les trois valeurs ci-dessous sont des **secrets** : elles sont vides dans `.env.example` et ne vont que dans `deploy/.env` (ignoré par Git).

```powershell
# Dans deploy\ . Octets tirés par un générateur cryptographique, écrits en Base64 (ni guillemet ni antislash :
# les clés sont recopiées dans un fichier JSON). Fonctionne en Windows PowerShell 5.1 comme en PowerShell 7.
function New-Base64Secret([int]$Bytes, [switch]$UrlSafe) {
    $b = New-Object byte[] $Bytes
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($b) } finally { $rng.Dispose() }
    $s = [Convert]::ToBase64String($b)
    if ($UrlSafe) { $s = $s.TrimEnd('=').Replace('+', '-').Replace('/', '_') }
    $s
}
$t = Get-Content .env -Raw
# Ne remplit que les valeurs VIDES : relancer ce bloc ne change jamais une clé déjà en service
$t = $t -replace '(?m)^STORAGE_S3_ACCESS_KEY=[ \t]*\r?$', "STORAGE_S3_ACCESS_KEY=$(New-Base64Secret 24 -UrlSafe)"
$t = $t -replace '(?m)^STORAGE_S3_SECRET_KEY=[ \t]*\r?$', "STORAGE_S3_SECRET_KEY=$(New-Base64Secret 32)"
$t = $t -replace '(?m)^AGENCYSUITE_MASTER_KEY=[ \t]*\r?$', "AGENCYSUITE_MASTER_KEY=$(New-Base64Secret 32)"
Set-Content .env $t -NoNewline -Encoding ascii        # rien ne s'affiche
```

La clé d'accès fait 24 octets (32 caractères), la clé secrète et la clé maître 32 octets (44 caractères). **La clé d'accès est en Base64 « URL »** (`-UrlSafe` : `-` et `_` à la place de `+` et `/`, sans `=`) : elle entre dans la portée de la signature des requêtes S3 (`clé/date/région/s3/aws4_request`), et un `/` la rend illisible (essayé : SeaweedFS répond 400). La clé secrète peut contenir `+`, `/` et `=` (essayé : acceptée) ; la clé maître est du Base64 **standard**. (`Get-Random` n'est pas un générateur cryptographique, et `[RandomNumberGenerator]::GetBytes(n)` n'existe pas en Windows PowerShell 5.1 : d'où la fonction.) Un `.env` créé avant ce lot n'a pas ces lignes : recopier les blocs « Stockage objet S3 » et « Clé maître » de `.env.example`, puis remplir les trois valeurs. Ensuite `docker compose up -d` : SeaweedFS est recréé avec son identité, **ses données (volume `seaweedfs-data`) sont conservées**.

- **Identité S3** : SeaweedFS démarre avec `-s3.config=/etc/seaweedfs/s3.json`. Ce fichier est produit par Compose (`configs` avec `content`, en bas de `docker-compose.yml`) à partir de `STORAGE_S3_ACCESS_KEY` et `STORAGE_S3_SECRET_KEY` : aucune clé dans le dépôt. L'identité est **limitée au compartiment** (`Read`, `Write`, `List`) : elle ne peut ni créer ni supprimer de compartiment. Mécanisme décrit par l'aide de la version figée (`docker run --rm --entrypoint weed chrislusf/seaweedfs:4.56 s3 -h`, rubrique « Description » : fichier `identities`, actions `Read:<compartiment>`). Sans fichier d'identité, SeaweedFS accepte n'importe quelle clé : c'est ce que ce lot supprime en local. Prérequis : Docker Compose 2.23 ou plus (`configs` avec `content` ; Rancher Desktop en fournit une version récente). **Les trois variables doivent être dans `.env` avant toute commande `docker compose`** (même `ps` ou `stop`) : Compose lit tout le fichier et refuse avec un message qui nomme la variable manquante.
- **Compartiment** : créé par le service ponctuel `seaweedfs-init` (`weed shell`, commande `s3.bucket.create`), jamais par l'application. Rejouable : un compartiment existant n'est pas modifié. L'application vérifie au démarrage qu'il existe et échoue clairement sinon.
- **Clé maître** (`AGENCYSUITE_MASTER_KEY`) : 32 octets aléatoires en Base64. Sans elle, ou mal formée, le backend refuse de démarrer. Elle n'est jamais journalisée. **La perdre rend illisibles tous les fichiers chiffrés** : la conserver à part (coffre) ; ne pas la changer sur une base qui contient déjà des clés d'agence (la rotation viendra avec le coffre de secrets).
- **Backend lancé sur le poste** : voir ci-dessous. `STORAGE_S3_ENDPOINT=http://localhost:8333` (valeur du modèle). **Backend en conteneur** : `http://seaweedfs:8333` (voir « Lancer le backend contre la pile locale »).

### Lancer le backend sur le poste

**Sans les trois valeurs, le backend refuse de démarrer** : `STORAGE_S3_ACCESS_KEY` et `STORAGE_S3_SECRET_KEY` (aucune valeur par défaut), `AGENCYSUITE_MASTER_KEY` (absente, vide ou mal formée : message sans la valeur). Il faut aussi que la pile soit démarrée : SeaweedFS joignable et compartiment créé (`seaweedfs-init`), sinon le démarrage échoue avec un message qui nomme la cause.

Depuis `backend\`, **rien à charger** : `application.yml` importe `../deploy/.env` (`spring.config.import`), comme il le fait déjà pour le mot de passe de PostgreSQL. Les trois valeurs sont lues dans ce fichier, jamais affichées :

```powershell
cd backend
.\mvnw.cmd spring-boot:run
```

Pour ne pas dépendre du dossier courant (autre dossier de travail, lancement par un script), charger les trois lignes de `.env` dans les **variables d'environnement de la session** (elles disparaissent avec la fenêtre ; une variable d'environnement l'emporte sur `.env`) :

```powershell
Get-Content deploy\.env | ForEach-Object {
    if ($_ -match '^(STORAGE_S3_ACCESS_KEY|STORAGE_S3_SECRET_KEY|AGENCYSUITE_MASTER_KEY)=(.*)$') {
        Set-Item -Path "Env:$($Matches[1])" -Value $Matches[2].Trim()
    }
}
# Contrôle sans rien afficher des valeurs :
'STORAGE_S3_ACCESS_KEY', 'STORAGE_S3_SECRET_KEY', 'AGENCYSUITE_MASTER_KEY' | ForEach-Object {
    '{0} : {1}' -f $_, $(if ((Get-Item "Env:$_" -ErrorAction SilentlyContinue).Value) { 'définie' } else { 'ABSENTE' })
}
cd backend
.\mvnw.cmd spring-boot:run
```

Le port 8080 est parfois occupé (`netstat -ano | findstr :8080`) : ne pas arrêter le processus d'un autre, lancer une seconde instance avec `.\mvnw.cmd spring-boot:run "-Dspring-boot.run.arguments=--server.port=8081"`.

### Vérifier le stockage

La pile est démarrée :

```powershell
docker compose ps -a seaweedfs seaweedfs-init                # seaweedfs "healthy", seaweedfs-init "Exited (0)"
docker compose logs seaweedfs-init --tail 3                  # "created bucket agencysuite" (ou "already exists")
# Accès ANONYME refusé : 403 partout (aucune valeur de .env n'est utilisée)
curl.exe -s -o NUL -w "GET compartiment : %{http_code}`n" http://localhost:8333/agencysuite/
curl.exe -s -o NUL -w "GET racine       : %{http_code}`n" http://localhost:8333/
curl.exe -s -o NUL -w "PUT objet        : %{http_code}`n" -X PUT -d x http://localhost:8333/agencysuite/anonyme
```

Les trois réponses doivent être **403**. L'accès avec la bonne identité est exercé par les tests du backend (`S3ObjectStorageTest` : SeaweedFS réel avec la même forme d'identité).

## Antivirus ClamAV (étape 6, lot 1b)

Le backend envoie les fichiers à analyser à ClamAV (démon `clamd`, protocole `INSTREAM` sur TCP). Le service `clamav` est dans le profil `full`.

```powershell
docker compose --profile full up -d clamav        # ClamAV seul (sans Gotenberg)
docker compose ps clamav                           # "healthy" au bout de quelques dizaines de secondes
docker compose exec clamav sh -c 'echo PING | nc localhost 3310'      # doit répondre : PONG
docker stats --no-stream clamav                    # mémoire : environ 1 Gio
docker compose exec clamav sh -c 'grep -E "^(StreamMaxLength|ConcurrentDatabaseReload|AlertExceedsMax)" /etc/clamav/clamd.conf'   # les trois réglages ci-dessous
```

- **Version figée** : `clamav/clamav:1.5.5` (jamais `stable` ni `latest`). L'image contient déjà les signatures de sa date de construction : `clamd` démarre sans rien télécharger ; `freshclam` les met ensuite à jour dans le volume `clamav-data` (conservé). La sonde de santé de l'image envoie `PING` et attend `PONG` (6 minutes de grâce au démarrage).
- **Réglages** (variables `CLAMD_CONF_<Option>`, que le script `/init` de l'image écrit dans `/etc/clamav/clamd.conf` au démarrage) : `StreamMaxLength 50M` (taille maximale d'un flux `INSTREAM` ; défaut de ClamAV : 100M ; réglée explicitement au-dessus des 25 Mo de fichiers du produit, et **sous** `MaxFileSize` (100M) pour qu'un flux trop gros soit refusé par une erreur et jamais ignoré comme « sain ») ; `ConcurrentDatabaseReload no` (pas de seconde copie des signatures en mémoire pendant un rechargement : pic de ~1 Gio au lieu de ~2 Gio ; les analyses attendent la fin du rechargement) ; `AlertExceedsMax yes` (voir ci-dessous).
- **Fichier qui dépasse une limite d'analyse = infecté** : par défaut (`AlertExceedsMax no`), ClamAV déclare `OK` un conteneur (archive) qu'il n'a pas pu analyser jusqu'au bout parce qu'il dépasse `MaxFileSize`, `MaxScanSize` ou `MaxRecursion` (archive trop volumineuse une fois décompressée, ou trop imbriquée) : le contenu non analysé passerait pour sain. Avec `AlertExceedsMax yes`, ClamAV répond `Heuristics.Limits.Exceeded.<limite> FOUND` (par exemple `Heuristics.Limits.Exceeded.MaxRecursion`) ; le backend le traite comme n'importe quel verdict infecté : **quarantaine**. Contrepartie : une très grosse archive légitime (très imbriquée : `MaxRecursion` vaut 17 et, d'après la mesure, la limite est atteinte entre 20 et 30 ZIP imbriqués ; ou de plus de 400 Mo une fois décompressée, `MaxScanSize`) est mise en quarantaine à tort, ce qui est le côté sûr. Mesuré sur l'image figée avec des archives ZIP inoffensives imbriquées sur 30 niveaux : `OK` sans ce réglage, `Heuristics.Limits.Exceeded.MaxRecursion FOUND` avec. Un flux de plus de 50 Mio (`StreamMaxLength`) reste, lui, une **erreur** d'analyse (jamais « sain »).
- **Port 3310 sans aucune protection** (ni chiffrement ni authentification : avertissement de la documentation ClamAV) : publié sur `127.0.0.1` seulement ; en recette, jamais publié.
- **Backend sur le poste** : `CLAMAV_HOST=localhost`, `CLAMAV_PORT=3310` (valeurs du modèle `.env.example`). Le backend **démarre sans ClamAV** : les analyses échouent (« antivirus indisponible ») et les fichiers resteront en quarantaine.
- **Tester la détection** : le test d'intégration `ClamdContainerTest` démarre son propre conteneur ClamAV (même image figée, sans téléchargement) et vérifie `PING`, la chaîne de test **EICAR** (détectée), un contenu neutre (sain), un flux de 30 Mio, le refus d'un flux trop gros et une archive trop imbriquée (signalée infectée, `AlertExceedsMax`) : `cd backend` puis `.\mvnw.cmd -Dtest=ClamdContainerTest test`. **L'EICAR n'est jamais écrit sur disque** : le test le construit en mémoire à partir de deux moitiés, car l'antivirus du poste mettrait le fichier en quarantaine, voire bloquerait le build. Ne créez pas non plus ce fichier à la main.

## Keycloak : jetons pour le backend (étape 3)

Le backend n'accepte que des jetons signés par Keycloak :

| Chemin | Realm attendu | Périmètre ouvert |
|---|---|---|
| `/api/v1/backoffice/**` | `platform` | plateforme (toutes les agences), si `platform_user` ACTIVE |
| reste de `/api/**` (sauf `GET /api/v1/platform/info`) | `agencysuite` | agence de l'utilisateur, si `user_account` ACTIVE |

L'agence vient du claim `organization` du jeton : c'est la liste des **alias** des Organizations Keycloak dont l'utilisateur est membre, par exemple `"organization": ["<uuid-agence>"]`. L'alias d'une Organization est l'UUID de l'agence. Il est fixé à la création et ne peut plus être modifié.

Les jetons doivent contenir l'audience `agencysuite-api` (mapper d'audience des clients `agencysuite-frontend`, `agencysuite-backoffice` et `agencysuite-dev-cli`).

> **Client `agencysuite-dev-cli` : DÉVELOPPEMENT LOCAL UNIQUEMENT.** Il autorise l'obtention d'un jeton par identifiant et mot de passe (*direct access grants*) pour les tests avec `curl`. Il **n'existe jamais** dans les realms de recette ni de production : ne pas le reprendre dans leurs fichiers de configuration.

Les fichiers de realm versionnés ne contiennent **aucun utilisateur ni mot de passe**. Les utilisateurs fictifs sont créés à la main (procédure ci-dessous).

### Réimporter les realms après une modification des fichiers

Keycloak n'importe pas un realm qui existe déjà (stratégie `IGNORE_EXISTING`). Pour appliquer une modification de `keycloak/realms/*.json` :

1. console http://localhost:8180 (compte `KC_ADMIN_USER`), choisir le realm, *Realm settings* > menu *Action* > *Delete* ; faire de même pour l'autre realm si besoin ;
2. `docker compose restart keycloak` ;
3. `docker compose logs keycloak --tail 20` doit afficher `Realm 'agencysuite' imported` et `Realm 'platform' imported`.

La suppression d'un realm efface ses utilisateurs et ses Organizations : il faut les recréer.

### Créer une agence d'essai, son Organization et un utilisateur fictif

1. Disposer de l'UUID d'une agence existante dans la base locale :
   ```powershell
   docker compose exec postgres psql -U agencysuite -d agencysuite -c "select id, subdomain, status from agency"
   ```
   (s'il n'y en a pas, en créer une avec `POST /api/v1/backoffice/agencies` et un jeton du realm `platform`).
2. Realm `agencysuite` > *Organizations* > *Create organization* : un nom libre et, dans **Alias**, l'UUID de l'agence (en minuscules). Un domaine n'est pas nécessaire.
3. Realm `agencysuite` > *Users* > *Create new user* : identifiant fictif (ex. `essai-agence`), e-mail fictif en `@example.test`, *Email verified* activé. Onglet *Credentials* : mot de passe de 12 caractères au moins, *Temporary* désactivé.
4. Retour à l'Organization > *Members* > *Add member* > choisir l'utilisateur.

Un utilisateur ne doit appartenir qu'à **une** Organization : avec zéro ou plusieurs Organizations, le backend refuse l'accès (403).

### Déclarer l'utilisateur dans la base (provisoire, étape 3 lot 2)

Un jeton valide ne suffit pas : l'utilisateur doit **exister et être actif** dans la base de l'application (table `user_account` pour une agence, `platform_user` pour l'éditeur), sinon le backend répond 403 `access-denied`. Les droits viennent de ses rôles (`MANAGER`, `SALES`, `OPERATIONS`, `ACCOUNTANT`).

> **Procédure provisoire.** Le lot 5 créera les comptes par invitation ; en attendant, les lignes sont insérées à la main, avec le compte propriétaire des tables (`POSTGRES_USER`), qui n'est pas soumis à la Row Level Security. Aucun identifiant réel dans ce fichier : remplacer les valeurs entre chevrons.

1. Obtenir le `sub` de l'utilisateur : console Keycloak > realm concerné > *Users* > l'utilisateur > champ **ID** (UUID).
2. Utilisateur d'agence (realm `agencysuite`), actif et gérant :
   ```powershell
   docker compose exec postgres psql -U agencysuite -d agencysuite -c "
     WITH u AS (
       INSERT INTO user_account (id, agency_id, external_idp_id, email, full_name, status, created_at, updated_at, version)
       VALUES (uuidv7(), '<uuid-agence>', '<sub-keycloak>', '<e-mail fictif>@example.test', '<nom fictif>', 'ACTIVE', now(), now(), 0)
       RETURNING id, agency_id)
     INSERT INTO user_role (id, agency_id, user_id, role_code, created_at, updated_at, version)
     SELECT uuidv7(), agency_id, id, 'MANAGER', now(), now(), 0 FROM u;"
   ```
   L'agence doit être celle de l'Organization de l'utilisateur (même UUID que l'alias).
3. Premier membre de l'éditeur (realm `platform`), administrateur :
   ```powershell
   docker compose exec postgres psql -U agencysuite -d agencysuite -c "
     INSERT INTO platform_user (id, external_idp_id, email, full_name, role, status, created_at, updated_at, version)
     VALUES (uuidv7(), '<sub-keycloak-platform>', '<e-mail fictif>@example.test', '<nom fictif>', 'ADMIN', 'ACTIVE', now(), now(), 0);"
   ```
4. Vérifier : `GET /api/v1/me` (jeton `agencysuite`) ou `GET /api/v1/backoffice/me` (jeton `platform`) répond 200.

Désactiver un utilisateur : `UPDATE user_account SET status = 'DISABLED' WHERE external_idp_id = '<sub>';` (effet immédiat, à la requête suivante).

### Obtenir un jeton et appeler l'API (PowerShell)

```powershell
$token = (curl.exe -s -X POST http://localhost:8180/realms/agencysuite/protocol/openid-connect/token `
    -d grant_type=password -d client_id=agencysuite-dev-cli -d scope=openid `
    --data-urlencode "username=essai-agence" --data-urlencode "password=<mot de passe>" | ConvertFrom-Json).access_token
curl.exe -i http://localhost:8080/api/v1/me/modules -H "Authorization: Bearer $token"
```

Ne jamais coller un jeton dans un fichier versionné, un ticket ou un journal.

Pour le realm `platform`, la double authentification est obligatoire : l'utilisateur doit d'abord configurer son application TOTP en se connectant une fois sur http://localhost:8180/realms/platform/account, puis ajouter `-d totp=<code à 6 chiffres>` à la requête de jeton.

### Journal des connexions (événements Keycloak, étape 3 lot 4)

Les connexions réussies sont tracées par l'application (`USER_LOGGED_IN`, lisible par `GET /api/v1/audit-events` avec la permission `audit.read`). Les **échecs** de connexion (mauvais mot de passe, compte bloqué) ne sont vus que par Keycloak : les événements du realm `agencysuite` sont activés (`LOGIN`, `LOGIN_ERROR`, `LOGOUT`, conservés 90 jours, durée à valider avec le juriste), ainsi que les événements d'administration, sans le détail des représentations (pas de données personnelles stockées dans l'événement).

Où les consulter : console http://localhost:8180/admin > realm `agencysuite` > *Events* (onglet *User events* pour les connexions, *Admin events* pour les modifications faites dans la console). Les événements sont **stockés uniquement en base Keycloak** : l'écouteur `jboss-logging` est retiré des realms `agencysuite` et `platform` (`eventsListeners: []`), car il écrivait chaque échec de connexion dans le journal du conteneur avec l'identifiant saisi et l'adresse IP (données personnelles). `docker compose logs keycloak` ne montre donc plus les connexions : passer par la console ou par `kcadm get events`.

Appliquer ces réglages à un realm existant **sans le réimporter** (la réimportation efface l'Organization et les utilisateurs d'essai), depuis `deploy\`, dans le conteneur Keycloak :

```sh
K=/opt/keycloak/bin/kcadm.sh
$K config credentials --server http://localhost:8080 --realm master --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" --config /tmp/kcadm.config
$K update events/config -r agencysuite --config /tmp/kcadm.config -s eventsEnabled=true \
    -s 'enabledEventTypes=["LOGIN","LOGIN_ERROR","LOGOUT"]' -s eventsExpiration=7776000 \
    -s adminEventsEnabled=true -s adminEventsDetailsEnabled=false -s 'eventsListeners=[]'
$K update events/config -r platform --config /tmp/kcadm.config -s eventsEnabled=true \
    -s 'enabledEventTypes=["LOGIN","LOGIN_ERROR","LOGOUT"]' -s eventsExpiration=7776000 \
    -s adminEventsEnabled=true -s adminEventsDetailsEnabled=false -s 'eventsListeners=[]'
# Consulter les derniers echecs de connexion (sans afficher l'identifiant saisi ni l'IP) :
$K get events -r agencysuite --config /tmp/kcadm.config -q type=LOGIN_ERROR -q max=5 --fields type,clientId,error,time
rm -f /tmp/kcadm.config
```

(à lancer par `docker compose exec keycloak sh`.)

Le realm `platform` (back-office) a les mêmes réglages depuis l'étape 3, lot 5.

### Compte de service du backend : invitations (étape 3, lot 5)

Le backend invite les utilisateurs et crée l'Organization de chaque agence par l'API d'administration de Keycloak, avec le compte de service du client **confidentiel** `agencysuite-backend` (realm `agencysuite`) :

- seuls les *comptes de service* sont activés (pas de connexion interactive, pas d'accès par mot de passe, pas de flux implicite) ;
- rôles du client `realm-management` : **`manage-users`** (créer, désactiver, supprimer les utilisateurs, envoyer l'e-mail d'invitation, fermer les sessions) et **`manage-organizations`** (créer et lire les Organizations, ajouter les membres ; rôle propre aux Organizations depuis Keycloak 26.7). Ni `manage-realm` ni `realm-admin` ;
- portée par défaut **`kc-admin-api`** : depuis Keycloak 26.8.2, l'API d'administration refuse (401) un jeton sans cette portée. Keycloak l'ajoute à ses propres clients, pas aux clients créés à la main.

**Le secret n'est jamais dans le dépôt.** Le client est déclaré dans `agencysuite-realm.json` sans champ `secret` : Keycloak en génère un. Pour l'utiliser en local : console http://localhost:8180/admin > realm `agencysuite` > *Clients* > `agencysuite-backend` > onglet *Credentials* > copier le *Client secret* dans `deploy/.env` :

```
KEYCLOAK_BACKEND_CLIENT_SECRET=<secret copié>
```

Le backend lit `deploy/.env` au démarrage. Sans secret, il démarre quand même, et les invitations répondent 503 `identity-admin-unavailable`.

Créer le client dans un realm existant **sans le réimporter**, dans le conteneur Keycloak (`docker compose exec keycloak sh`) :

```sh
K=/opt/keycloak/bin/kcadm.sh
C="--config /tmp/kcadm.config"
$K config credentials --server http://localhost:8080 --realm master --user "$KC_BOOTSTRAP_ADMIN_USERNAME" --password "$KC_BOOTSTRAP_ADMIN_PASSWORD" $C
$K create clients -r agencysuite $C -s clientId=agencysuite-backend -s 'name=AgencySuite - backend (compte de service)' \
    -s enabled=true -s publicClient=false -s clientAuthenticatorType=client-secret -s serviceAccountsEnabled=true \
    -s standardFlowEnabled=false -s implicitFlowEnabled=false -s directAccessGrantsEnabled=false \
    -s 'redirectUris=[]' -s 'webOrigins=[]'
$K add-roles -r agencysuite $C --uusername service-account-agencysuite-backend --cclientid realm-management \
    --rolename manage-users --rolename manage-organizations
CID=$($K get clients -r agencysuite $C -q clientId=agencysuite-backend --fields id --format csv --noquotes)
SID=$($K get client-scopes -r agencysuite $C --fields id,name --format csv --noquotes | grep ',kc-admin-api$' | cut -d, -f1)
$K update clients/$CID/default-client-scopes/$SID -r agencysuite $C
rm -f /tmp/kcadm.config
```

Points d'attention constatés sur Keycloak 26.8.2 (vérifications préalables du lot 5) :

- une Organization se retrouve par son alias avec `GET .../organizations?q=alias:<uuid>` (correspondance exacte) ; le paramètre `search` ne porte que sur le **nom** ;
- le nom d'une Organization est **unique** dans le realm : le backend la nomme `<nom de l'agence> (<sous-domaine>)` ;
- un `PUT /admin/realms/agencysuite/users/{id}` qui contient `attributes` **remplace tout le profil** (e-mail, prénom et nom effacés) : n'envoyer que les champs modifiés, par exemple `{"enabled": false}`.

L'e-mail d'invitation part par Mailpit (http://localhost:8025), dans la langue par défaut de l'agence (attribut `locale` de l'utilisateur). Le lien est valable 72 heures (`agencysuite.keycloak-admin.invitation-lifespan`).

## Images Docker (recette)

Trois images, construites depuis la racine du dépôt. Leurs versions de base sont figées dans les Dockerfiles : Node 24.23.0, Caddy 2.11.9, Temurin 25.0.5.1+2 et Keycloak 26.8.2.

| Image | Dockerfile | Contenu |
|---|---|---|
| `agencysuite-frontend` | `frontend/Dockerfile` | build Angular servi par Caddy sur le port 8080, utilisateur non root |
| `agencysuite-backend` | `backend/Dockerfile` | application Spring Boot en couches, JRE 25, port 8080, utilisateur non root |
| `agencysuite-keycloak` | `deploy/keycloak/Dockerfile` | Keycloak optimisé (`start --optimized`) pour PostgreSQL, sondes de santé |

> **Jamais de secret dans une image.** Ni `.env`, ni mot de passe, ni secret de client, ni realm avec des utilisateurs. Toute la configuration est donnée **au lancement** : variables d'environnement, ou fichier monté pour `config.json`. Une image se partage et se copie : tout ce qu'elle contient doit pouvoir être lu par n'importe qui.

### Construire

Le chemin du dépôt contient un espace (`projet sa`) : toujours le mettre entre guillemets.

```powershell
cd "D:\chemin\vers\projet sa\git"
$sha = git rev-parse HEAD
docker build -t agencysuite-frontend:local frontend
docker build -t agencysuite-backend:local --build-arg GIT_SHA=$sha backend
docker build -t agencysuite-keycloak:local deploy\keycloak
docker images agencysuite-*
```

Le backend est compilé dans l'image **sans lancer les tests** (la CI les lance), avec `mvnw package`. Le premier build télécharge les dépendances Maven, ce qui prend plusieurs minutes. Les builds suivants réutilisent le cache de BuildKit. Ce cache reste sur la machine et n'entre jamais dans l'image.

### Lancer le frontend avec sa configuration

L'application lit `/config.json` au démarrage :

- `oidc.issuer` : adresse publique du realm, en `https://` (ou `http://` pour `localhost` uniquement) ;
- `oidc.clientId` : identifiant du client Keycloak.

Le fichier fourni dans l'image contient les valeurs locales. Pour une autre configuration, monter un autre fichier en lecture seule à la place de `/srv/config.json` ; l'image reste la même :

```powershell
cd "D:\chemin\vers\projet sa\git\frontend"
# Rancher Desktop : le moteur Docker tourne dans WSL et ne comprend pas un chemin Windows (D:\...)
# dans -v ; docker compose fait cette conversion tout seul, docker run non.
$config = "/mnt/" + $PWD.Path.Substring(0,1).ToLower() + ($PWD.Path.Substring(2) -replace '\\','/') + "/public/config.json"
docker run --rm -p 127.0.0.1:4200:8080 `
    -v "${config}:/srv/config.json:ro" `
    --read-only --tmpfs /data:uid=10001,gid=10001,mode=0700 `
    --cap-drop ALL --security-opt no-new-privileges `
    agencysuite-frontend:local
```

- L'application est alors sur http://localhost:4200, la seule adresse de retour autorisée par le client `agencysuite-frontend` du realm local. Arrêter d'abord `npm start`, qui utilise le même port.
- Le `tmpfs` sur `/data` est nécessaire avec `--read-only` : au démarrage, Caddy range son stockage TLS, même avec `auto_https off`. Sans lui, il écrit une erreur (non bloquante) dans son journal. `config.json` est servi avec `Cache-Control: no-store` : une configuration modifiée est prise en compte au rechargement de la page. Le HTTPS, les en-têtes de sécurité et la route `/api` relèvent du proxy de façade (lot 2), pas de cette image.

### Lancer le backend contre la pile locale

Le conteneur rejoint le réseau de la pile (`agencysuite_default`) : il joint PostgreSQL et Keycloak par leur nom de service. La pile doit être démarrée (`docker compose up -d`), et le port 8080 de l'hôte libre (backend lancé par `mvnw` arrêté). L'issuer reste l'adresse **publique** (`http://localhost:8180/...`, celle écrite dans les jetons). Seules les clés publiques sont lues à l'adresse interne (`KEYCLOAK_*_JWK_SET_URI`).

```powershell
cd "D:\chemin\vers\projet sa\git\deploy"
docker run --rm --name agencysuite-backend --network agencysuite_default -p 127.0.0.1:8080:8080 `
    --env-file .env `
    -e DB_URL=jdbc:postgresql://postgres:5432/agencysuite `
    -e KEYCLOAK_AGENCY_ISSUER=http://localhost:8180/realms/agencysuite `
    -e KEYCLOAK_PLATFORM_ISSUER=http://localhost:8180/realms/platform `
    -e KEYCLOAK_AGENCY_JWK_SET_URI=http://keycloak:8080/realms/agencysuite/protocol/openid-connect/certs `
    -e KEYCLOAK_PLATFORM_JWK_SET_URI=http://keycloak:8080/realms/platform/protocol/openid-connect/certs `
    -e KEYCLOAK_BASE_URL=http://keycloak:8080 `
    -e STORAGE_S3_ENDPOINT=http://seaweedfs:8333 `
    --read-only --tmpfs /tmp --cap-drop ALL --security-opt no-new-privileges `
    agencysuite-backend:local
```

- `--env-file .env` donne les mots de passe au **lancement**, comme le ferait la recette : ils n'entrent pas dans l'image.
- Les ports ne sont publiés que sur `127.0.0.1`.

Vérifier : `curl.exe http://localhost:8080/api/v1/platform/info`.

Le backend fait confiance aux en-têtes `X-Forwarded-*` des seuls proxies internes : 127.0.0.0/8, réseaux privés 10/8, 172.16/12 et 192.168/16, entre autres (`server.forward-headers-strategy: native`). L'adresse IP enregistrée dans le journal d'audit est donc celle du client vue par le proxy de façade, et non celle du proxy.

### Keycloak optimisé

L'image `agencysuite-keycloak` est construite pour PostgreSQL, sondes de santé activées. Elle démarre en `start --optimized` et ne contient ni realm, ni utilisateur, ni mot de passe.

- Le `docker-compose.yml` local n'utilise pas cette image : il reste en `start-dev`.
- Base, nom d'hôte, en-têtes du proxy et import des realms sont donnés au lancement (lot 2).

### Contrôler une image

```powershell
docker history --no-trunc agencysuite-backend:local | Select-String -Pattern "\.env|PASSWORD|SECRET"
docker run --rm --entrypoint sh agencysuite-backend:local -c "id; ls -a /app"
```

- `docker history` ne doit afficher aucun `.env`, mot de passe ou secret.
- `id` doit afficher l'utilisateur `agencysuite` (uid 10001), pas `root`.

## Points de vigilance

- Le dossier `deploy/postgres/init` n'est lu qu'au **premier** démarrage de PostgreSQL. Pour rejouer l'initialisation : `docker compose down -v`.
- Toutes les images de `docker-compose.yml` sont figées sur une version exacte (PostgreSQL, Keycloak, SeaweedFS, RabbitMQ, Mailpit, ClamAV, Gotenberg), plus aucune en `latest`. Pour en changer une : vérifier la version à la source, la tester avec la pile, puis modifier le fichier.
- Rancher Desktop : si la mémoire manque, augmenter la mémoire allouée à WSL ou n'utiliser que la pile de base.
