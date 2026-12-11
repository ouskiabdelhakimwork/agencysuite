# Pile de recette (Docker Compose)

Toute la pile de **recette** : Caddy en façade (HTTPS, en-têtes de sécurité, CSP), frontend, backend, Keycloak en mode production, PostgreSQL et le stockage objet SeaweedFS. Le même `compose.yaml` sert à l'**essai local** (avec `compose.local.yaml`, domaine fictif `recette.localhost`) et au VPS. L'installation sur le VPS elle-même (serveur, DNS, pare-feu, SMTP réel, sauvegardes) est décrite dans les lots suivants : ce fichier ne couvre que la pile.

Références : ADR-18, ADR-19, ADR-43. Données **fictives uniquement** (`@example.test`) : aucune donnée réelle en recette.

## Contenu de la pile

| Service | Image | Réseaux | Publié |
|---|---|---|---|
| `caddy` | `caddy:2.11.9-alpine` | `edge` | **seul service public** : 80 et 443 (essai local : `127.0.0.1:8443`) ; console d'administration de Keycloak sur `127.0.0.1:${KC_ADMIN_PORT}` seulement |
| `frontend` | `${REGISTRY}/agencysuite-frontend:${IMAGE_TAG}` | `edge` | non |
| `backend` | `${REGISTRY}/agencysuite-backend:${IMAGE_TAG}` | `edge`, `data` | non, **jamais de `ports:`** |
| `keycloak` | `${REGISTRY}/agencysuite-keycloak:${IMAGE_TAG}` (`start --optimized`) | `edge`, `data` | non (sa console est servie par Caddy sur `127.0.0.1`) |
| `postgres` | `postgres:18.7` | `data` | non |
| `seaweedfs` | `chrislusf/seaweedfs:4.56` | `data` | non, **jamais de `ports:`** ; joignable par le seul backend |
| `seaweedfs-init` | `chrislusf/seaweedfs:4.56` | `data` | non ; service ponctuel qui crée le compartiment puis s'arrête |
| `clamav` | `clamav/clamav:1.5.5` | `data`, `clamav-updates` | non, **jamais de `ports:`** (le port 3310 n'a ni chiffrement ni authentification) ; joignable par le seul backend |
| `mailpit` (essai local seulement) | `axllent/mailpit:v1.34.1` | `edge` | `127.0.0.1:8026` (interface web) |

- Réseau `data` : `internal: true`, sans accès à Internet. PostgreSQL ne peut ni sortir ni être joint de l'extérieur.
- **Absents volontairement** : RabbitMQ et Gotenberg. Aucun code du backend ne les utilise aujourd'hui (pas de client AMQP ni PDF dans `pom.xml` ni `application.yml`). Ils entreront dans la pile avec l'étape qui les utilise. SeaweedFS y est depuis l'étape 6, lot 1a (voir « Stockage objet et clé maître »), ClamAV depuis le lot 1b (voir « Antivirus »).
- Réseau `clamav-updates` : accès sortant (**non** interne), **ClamAV seul** dessus, aucun port publié ; il ne sert qu'à télécharger les signatures de l'antivirus (voir « Antivirus »).
- Projet Compose `agencysuite-recette` : réseaux et volumes (`postgres-data`, `seaweedfs-data`, `clamav-data`, `caddy-data`) propres, jamais partagés avec la pile de développement (`deploy/docker-compose.yml`, projet `agencysuite`).
- Le backend ne doit **jamais** être publié : sa valve d'en-têtes transférés croit les adresses privées, un port ouvert permettrait à un client de choisir l'adresse écrite dans le journal d'audit.

Fichiers :

| Fichier | Rôle |
|---|---|
| `compose.yaml` | la pile ; ses montages de dossiers (`Caddyfile`, realms Keycloak, scripts PostgreSQL) prennent leur source dans `${RECETTE_HOST_DIR:-.}` : vide (VPS, Linux, CI) = chemins relatifs |
| `compose.local.yaml` | surcharge de l'**essai local** (ports, Mailpit, images locales, fichier `frontend-config.json` par `RECETTE_HOST_DIR`) |
| `Caddyfile` | façade : deux sites, en-têtes, CSP, routage |
| `.env.example` | modèle de `.env` (sans aucun secret) ; `.env` est ignoré par Git |
| `frontend-config.json.example` | modèle du `config.json` du frontend ; `frontend-config.json` est ignoré par Git |
| `keycloak/realms/*.json` | realms `agencysuite` et `platform` de recette (sans utilisateur ni client de développement) |
| `postgres/init/` | au premier démarrage de PostgreSQL : crée la base de Keycloak (`01-`) et le compte du backend, propriétaire non super-utilisateur de la base `agencysuite` (`02-`) |

## Images publiées

Après les tests, la CI (GitHub Actions) construit les images, les analyse avec Trivy, puis les publie dans **GitHub Container Registry** (ADR-19). Le VPS ne construit rien : il tire une version précise de chaque image.

| Image | Publiée par | Quand |
|---|---|---|
| `ghcr.io/ouskiabdelhakimwork/agencysuite-backend` | workflow `backend`, job `image` (après le job `verify`) | push sur `main` touchant `backend/**` |
| `ghcr.io/ouskiabdelhakimwork/agencysuite-frontend` | workflow `frontend`, job `image` (après le job `build-and-test`) | push sur `main` touchant `frontend/**` |
| `ghcr.io/ouskiabdelhakimwork/agencysuite-keycloak` | workflow `keycloak-image` | push sur `main` touchant `deploy/keycloak/Dockerfile` (les realms de développement de `deploy/keycloak/realms/` ne déclenchent rien) |

- Chaque workflow peut aussi se lancer à la main (*Actions* > le workflow > *Run workflow*, branche `main`) pour republier sans commit. Sur une autre branche, rien n'est publié.
- Une pull request ne publie rien. Un commit qui ne touche que `deploy/recette/` ne publie rien non plus.
- Si les tests échouent, le job `image` ne démarre pas. Si l'analyse Trivy bloque, il s'arrête avant la connexion à GHCR : rien n'est publié. Un échec à l'étape *Publication* elle-même (réseau, droits) peut en revanche laisser une étiquette publiée et pas l'autre : relancer le job (*Re-run failed jobs*, même commit).
- **Analyse Trivy** : une vulnérabilité `CRITICAL` pour laquelle un correctif existe **bloque** la publication. Le rapport complet (`HIGH` et `CRITICAL`, correctif disponible ou non) est dans le journal du job et dans l'artefact `trivy-<image>` (30 jours). Une exception se décide au cas par cas, dans un fichier `.trivyignore` à la racine du dépôt (raison et date de réexamen en commentaire) : il n'y en a aucune.

### Où les voir

Page du dépôt sur GitHub, encadré **Packages** à droite (ou *Packages* sur le profil du compte). Chaque version porte ses étiquettes `sha-…` et `main` ; il n'y a **jamais** de `latest`. Le résumé du job `image` (onglet *Actions*) rappelle l'étiquette à utiliser et l'empreinte (`sha256:…`) de l'image publiée.

Après la **première** publication, vérifier sur chaque paquet (*Package settings*) qu'il est **privé** et rattaché au dépôt. La visibilité d'un paquet GHCR est un réglage du paquet : le paquet hérite des **permissions** du dépôt lié, pas de sa visibilité (documentation GitHub, *Configuring a package's access control and visibility*). Un nouveau paquet est privé par défaut ; ne jamais le passer en public : le code compilé du backend se décompile.

### Étiquettes

- `sha-<7 premiers caractères du commit>` : **immuable**, jamais réécrite. C'est la seule à mettre dans le `.env` de la recette.
- `main` : suit la dernière publication de l'image. Pratique pour un essai, **jamais** dans le `.env` de la recette (impossible de savoir quelle version tourne, retour arrière impossible).
- Pas de `latest`.

### Choisir `IMAGE_TAG`

Chaque image n'est publiée que lorsque **ses** fichiers changent : un commit qui ne touche que le backend ne publie que l'image du backend. Les trois images portent donc la **même** étiquette `sha-…` seulement si le même commit les a publiées toutes les trois (c'est le cas du premier push qui ajoute les workflows). Sinon, chaque image a sa propre étiquette, et il faut les chercher une par une (onglet *Packages*, version la plus récente de l'image, ou résumé du dernier job `image` vert).

Le `.env` le permet sans rien changer d'autre : `IMAGE_TAG` est l'étiquette par défaut des trois services, et `BACKEND_TAG`, `FRONTEND_TAG`, `KEYCLOAK_TAG` la remplacent pour un seul (vides : `IMAGE_TAG` s'applique).

```
REGISTRY=ghcr.io/ouskiabdelhakimwork
IMAGE_TAG=sha-1a2b3c4          # par défaut, pour les trois images
BACKEND_TAG=sha-9f8e7d6        # seulement si le backend vient d'un autre commit
FRONTEND_TAG=
KEYCLOAK_TAG=
```

`docker compose config --images` affiche les trois images avec leur étiquette, sans rien lancer ni afficher d'autre : à lancer avant `up`. Compose refuse de démarrer si une image n'a ni étiquette propre ni `IMAGE_TAG`. L'étiquette dit quel commit a produit l'image, pas que les trois images sont compatibles entre elles : choisir des commits cohérents entre eux (idéalement un même état de `main`).

### Se connecter à GHCR (VPS)

Les images sont privées : il faut se connecter avant de les tirer. La documentation GitHub (*Working with the Container registry* ; *About permissions for GitHub Packages*) est formelle : GitHub Packages n'accepte que le **jeton d'accès personnel classique** (*personal access token (classic)*), pas le jeton à granularité fine. Créer donc un jeton **classique** (GitHub > *Settings* > *Developer settings* > *Personal access tokens* > *Tokens (classic)*) avec :

- la seule portée **`read:packages`** : rien d'autre, surtout pas `repo` ni `write:packages` ;
- une **date d'expiration à 90 jours** : jamais « No expiration ». Noter la date d'expiration dans votre agenda au moment de la création.

Un jeton classique est attaché au compte : il lit tous les paquets que ce compte peut lire, pas seulement ceux de ce dépôt. C'est pourquoi il ne sert qu'à lire et que sa durée est courte.

**Où il est conservé : sur le VPS seulement**, dans la configuration Docker de l'utilisateur qui lance la pile (`~/.docker/config.json`, écrit par `docker login`). Nulle part ailleurs : ni dans le dépôt, ni dans le `.env`, ni dans un fichier de jeton, ni sur le poste de travail. Il ne s'écrit jamais dans une commande (elle finirait dans l'historique du shell) : il se saisit à l'invite, masqué, et passe par l'entrée standard avec `--password-stdin`.

```sh
# Sur le VPS (bash)
read -rs -p "Jeton read:packages : " GHCR_TOKEN; echo
printf '%s' "$GHCR_TOKEN" | docker login ghcr.io -u ouskiabdelhakimwork --password-stdin
unset GHCR_TOKEN
```

Résultat attendu : `Login Succeeded`. Docker garde le jeton dans `~/.docker/config.json` (simple encodage, pas un chiffrement) : ce fichier ne doit être lisible que par son propriétaire (`chmod 600 ~/.docker/config.json`). Pour se déconnecter : `docker logout ghcr.io`.

**Renouvellement, avant l'expiration** : créer le nouveau jeton (mêmes réglages, 90 jours), refaire la connexion ci-dessus sur le VPS, vérifier avec `docker compose pull`, puis **révoquer l'ancien jeton** sur GitHub. Un jeton expiré ne coupe pas la pile en marche : c'est le prochain `docker compose pull` qui échoue (`unauthorized`).

**Essai depuis le poste** (contrôle n° 3 du plan du lot 3) : n'écrire le jeton nulle part. `docker login ghcr.io -u ouskiabdelhakimwork` demande le mot de passe à l'invite (saisie masquée) ; faire `docker logout ghcr.io` dès l'essai terminé. Si le jeton ne doit pas passer par le poste, faire ce contrôle depuis le VPS.

### Mettre à jour la recette

1. Dans `.env`, changer l'étiquette (`IMAGE_TAG`, ou `BACKEND_TAG`, `FRONTEND_TAG`, `KEYCLOAK_TAG`).
2. `docker compose config --images` : contrôle des noms et des étiquettes.
3. `docker compose pull` puis `docker compose up -d` : seuls les services dont l'image change sont recréés.

Retour arrière : remettre l'ancienne étiquette (les `sha-…` ne sont pas supprimées) et relancer les deux commandes. Un retour arrière du **backend** ne défait pas les migrations Flyway déjà appliquées à la base : à vérifier avant de revenir en arrière.

## Essai local (poste Windows, PowerShell, Rancher Desktop)

Rancher Desktop doit être démarré. Le chemin du dépôt contient un espace (`projet sa`) : toujours le mettre entre guillemets. Mémoire utilisée par la pile : environ 2,3 Go au repos, dont ~1 Go pour ClamAV (limites des conteneurs : 4,7 Go au total, Mailpit compris 4,8 Go).

### 1. Construire les images

Depuis la racine du dépôt (images locales : `REGISTRY=local`, `IMAGE_TAG=local`, jamais tirées d'un registre) :

```powershell
cd "D:\chemin\vers\projet sa\git"
$sha = git rev-parse HEAD
docker build -t local/agencysuite-frontend:local frontend
docker build -t local/agencysuite-backend:local --build-arg GIT_SHA=$sha backend
docker build -t local/agencysuite-keycloak:local deploy\keycloak
```

### 2. Préparer `.env` et `frontend-config.json`

```powershell
cd deploy\recette
Copy-Item .env.example .env
Copy-Item frontend-config.json.example frontend-config.json

function New-Secret { -join ((48..57) + (97..122) | Get-Random -Count 32 | ForEach-Object { [char]$_ }) }
$t = Get-Content .env -Raw
foreach ($k in 'POSTGRES_PASSWORD', 'KEYCLOAK_DB_PASSWORD', 'AGENCYSUITE_DB_PASSWORD', 'KC_BOOTSTRAP_ADMIN_PASSWORD') {
    $t = $t -replace "(?m)^$k=.*$", "$k=$(New-Secret)"
}
# Clés S3 et clé maître (voir « Stockage objet et clé maître ») : octets d'un générateur CRYPTOGRAPHIQUE,
# en Base64 (ni guillemet ni antislash : les clés S3 sont écrites dans un fichier JSON). Get-Random n'est pas
# cryptographique, et [RandomNumberGenerator]::GetBytes(n) n'existe pas en Windows PowerShell 5.1.
# La clé d'accès est en Base64 « URL » (-UrlSafe : sans / ni + ni =) : un / la rend illisible dans la signature
# des requêtes S3 (clé/date/région/s3/aws4_request). La clé secrète et la clé maître sont en Base64 standard.
function New-Base64Secret([int]$Bytes, [switch]$UrlSafe) {
    $b = New-Object byte[] $Bytes
    $rng = [Security.Cryptography.RandomNumberGenerator]::Create()
    try { $rng.GetBytes($b) } finally { $rng.Dispose() }
    $s = [Convert]::ToBase64String($b)
    if ($UrlSafe) { $s = $s.TrimEnd('=').Replace('+', '-').Replace('/', '_') }
    $s
}
$t = $t -replace '(?m)^STORAGE_S3_ACCESS_KEY=.*$', "STORAGE_S3_ACCESS_KEY=$(New-Base64Secret 24 -UrlSafe)"
$t = $t -replace '(?m)^STORAGE_S3_SECRET_KEY=.*$', "STORAGE_S3_SECRET_KEY=$(New-Base64Secret 32)"
$t = $t -replace '(?m)^AGENCYSUITE_MASTER_KEY=.*$', "AGENCYSUITE_MASTER_KEY=$(New-Base64Secret 32)"
$t = $t -replace '(?m)^ACME_EMAIL=.*$', 'ACME_EMAIL=admin@example.test'
# Rancher Desktop : le moteur Docker tourne dans WSL et ne comprend pas un chemin Windows (D:\...)
# pour monter un dossier ou un fichier. RECETTE_HOST_DIR donne le dossier tel que WSL le voit (/mnt/d/...).
$p = (Get-Location).Path
$wsl = '/mnt/' + $p.Substring(0, 1).ToLower() + ($p.Substring(2) -replace '\\', '/')
$t = $t -replace '(?m)^RECETTE_HOST_DIR=.*$', "RECETTE_HOST_DIR=$wsl"
Set-Content .env $t -NoNewline -Encoding ascii

(Get-Content frontend-config.json.example -Raw) -replace 'auth\.recette\.<domaine>', 'auth.recette.localhost:8443' |
    Set-Content frontend-config.json -NoNewline -Encoding ascii
```

Les valeurs de domaine du `.env.example` sont déjà celles de l'essai local (`recette.localhost`, `auth.recette.localhost`, `PUBLIC_PORT_SUFFIX=:8443`). Les mots de passe sont aléatoires et ne s'affichent nulle part. `KEYCLOAK_BACKEND_CLIENT_SECRET` reste **vide** pour l'instant (voir « Premier démarrage »).

**`RECETTE_HOST_DIR` et les montages** : sur ce poste, `docker compose up` sans cette variable échoue avec `invalid volume specification: 'D:\…\deploy\recette\postgres\init:/docker-entrypoint-initdb.d:ro'` (ou `mount path must be absolute` pour `frontend-config.json`, dont le montage a l'option `create_host_path: false`) : le moteur est sous Linux et refuse tout chemin `D:\…`, en syntaxe courte comme en syntaxe longue. Depuis la correction `fix-compose-bind-mounts`, **les trois montages de `compose.yaml`** (Caddyfile, realms Keycloak, scripts PostgreSQL) lisent cette variable, comme `compose.local.yaml` le faisait déjà pour les siens. **Sur le VPS, en CI et sur tout poste Linux, la laisser vide** : chemins relatifs, résultat strictement identique à avant (contrôlé par `docker compose config`).

`frontend-config.json` doit contenir la **même adresse publique de Keycloak** que `AUTH_DOMAIN` et `PUBLIC_PORT_SUFFIX`. Le fichier est monté en lecture seule sur `/srv/config.json` ; sans lui, `docker compose` refuse de démarrer (erreur claire, au lieu de créer un dossier vide).

### 3. Démarrer

```powershell
$env:COMPOSE_FILE = "compose.yaml;compose.local.yaml"    # une fois par fenêtre PowerShell
docker compose config -q                                  # contrôle, sans rien lancer
docker compose up -d
docker compose ps                                         # tous les services "healthy" (Keycloak : environ 1 minute)
```

Au premier démarrage, Keycloak importe les realms `agencysuite` et `platform` : `docker compose logs keycloak | Select-String "imported"`.

### 4. Accepter le certificat de Caddy

Le domaine `*.localhost` utilise l'autorité **interne** de Caddy : le navigateur affiche un avertissement. Ouvrir **d'abord** `https://auth.recette.localhost:8443/realms/agencysuite` et l'accepter, puis `https://recette.localhost:8443` et l'accepter aussi. Sans le premier, l'application ne peut pas joindre Keycloak (échec silencieux du `fetch`).

Aucune modification du fichier `hosts` : Chromium (Chrome, Edge) résout `*.localhost` vers la machine.

## Premier démarrage

À faire une fois, dans cet ordre, **dans la même fenêtre PowerShell** que l'essai local (elle porte `$env:COMPOSE_FILE` et la fonction `New-Secret`). Les commandes `kcadm` tournent dans un conteneur Keycloak **séparé** (pas dans le service, dont la mémoire est limitée) ; définir d'abord cette fonction :

```powershell
# Identifiants de kcadm : au début, l'administrateur temporaire du .env.
$kcImage = docker compose config --images | Where-Object { $_ -like '*/agencysuite-keycloak:*' }   # même image que le service keycloak (locale ou GHCR, selon .env)
function Get-EnvValue($name) { (Select-String -Path .env -Pattern "^$name=(.*)$").Matches[0].Groups[1].Value }
$env:KCADM_USER = Get-EnvValue 'KC_BOOTSTRAP_ADMIN_USERNAME'
$env:KCADM_PASSWORD = Get-EnvValue 'KC_BOOTSTRAP_ADMIN_PASSWORD'

# PowerShell 5.1 ajoute un BOM UTF-8 aux chaînes envoyées sur l'entrée d'une commande native, ce qui fait
# échouer sh et psql : les scripts passent donc en base64, décodés dans le conteneur.
function ConvertTo-Base64([string]$Text) {
    [Convert]::ToBase64String([System.Text.Encoding]::UTF8.GetBytes(($Text -replace "`r", "")))
}
# Exécute un script shell avec kcadm.sh, connecté au realm master (variables $K et $C disponibles).
function Invoke-Kcadm([string]$Script) {
    $head = 'K=/opt/keycloak/bin/kcadm.sh; C="--config /tmp/kcadm.config"; ' +
        '$K config credentials --server http://keycloak:8080 --realm master --user "$KCADM_USER" --password "$KCADM_PASSWORD" $C >/dev/null 2>&1 || { echo "connexion kcadm refusée" >&2; exit 1; }' + "`n"
    docker run --rm --network agencysuite-recette_edge -e KCADM_USER -e KCADM_PASSWORD `
        -e "SCRIPT_B64=$(ConvertTo-Base64 ($head + $Script))" --entrypoint sh $kcImage -c 'echo "$SCRIPT_B64" | base64 -d | sh'
}
# Exécute du SQL sur la base de l'application, avec le super-utilisateur du conteneur (POSTGRES_USER),
# et non avec le propriétaire des tables (agencysuite_owner).
function Invoke-Psql([string]$Sql) {
    docker compose exec -T -e "SQL_B64=$(ConvertTo-Base64 $Sql)" postgres sh -c 'echo "$SQL_B64" | base64 -d | psql -U "$POSTGRES_USER" -d agencysuite -v ON_ERROR_STOP=1'
}
```

Avertissement : une fois qu'un administrateur a la double authentification (étape 7 ci-dessous), `kcadm` ne peut plus se connecter avec son mot de passe (pas de code TOTP possible). Les commandes `kcadm` de ce README se font **avant** l'étape 7 ; ensuite, utiliser la console.

### 1. Régler le realm `master` (avant d'ouvrir la console)

Le realm `master` (celui des administrateurs de Keycloak) n'est pas importé depuis nos fichiers : il est créé par Keycloak avec ses réglages par défaut. Trois réglages, à faire **avec `kcadm`, avant la première ouverture de la console** :

- **adresse propre (« Frontend URL »)** = l'adresse de la console, `http://127.0.0.1:<KC_ADMIN_PORT>`. Le realm `master` publie alors ses adresses (émetteur, page de connexion, jetons) sur le port local, et plus sur le domaine public. Caddy peut donc répondre 404 à `/realms/master*` sur le site public (déjà dans le `Caddyfile`). Tant que ce réglage manque, la console tente de se connecter par l'adresse publique et obtient ce 404 ;
- **détection de force brute** (désactivée par défaut dans ce realm) ;
- **retirer l'écouteur d'événements `jboss-logging`**, qui écrit dans le journal du conteneur l'identifiant saisi et l'adresse IP de chaque échec de connexion (données personnelles ; il est déjà retiré des realms `agencysuite` et `platform`).

```powershell
$adminPort = Get-EnvValue 'KC_ADMIN_PORT'
# La Frontend URL vient en dernier : le jeton de kcadm, émis avec l'ancienne adresse, est refusé juste après.
Invoke-Kcadm @"
`$K update realms/master `$C -s bruteForceProtected=true -s failureFactor=5
`$K update events/config -r master `$C -s 'eventsListeners=[]'
`$K update realms/master `$C -s 'attributes.frontendUrl=http://127.0.0.1:$adminPort'
"@
```

Contrôle : `curl.exe -s http://127.0.0.1:8181/realms/master/.well-known/openid-configuration` donne un `issuer` en `http://127.0.0.1:8181/realms/master`, et le même chemin sur le site public (`https://auth.recette.localhost:8443/realms/master/...`) répond 404.

Même chose par la console, une fois ouverte : realm `master` > *Realm settings* > *General* > *Frontend URL* ; *Security defenses* > *Brute force detection* ; *Events* > *Event listeners*. La Frontend URL du realm est prévue par Keycloak 26.8 avec hostname v2 (guide *Configuring the hostname (v2)*, « Sources for resolving the URL » : *Realm configuration for frontend URL*).

Si ce réglage est perdu (`down -v` : le realm `master` est recréé), le refaire avant d'ouvrir la console.

### 2. Console d'administration

Adresse : **http://127.0.0.1:8181/admin** (`KC_ADMIN_PORT`, publié sur `127.0.0.1` seulement, par Caddy qui le transmet à Keycloak). Connexion avec `KC_BOOTSTRAP_ADMIN_USERNAME` / `KC_BOOTSTRAP_ADMIN_PASSWORD` du `.env`. Toute la connexion (page de connexion du realm `master`, jetons, console) passe par ce port local.

Sur le VPS (lot 4), la console s'atteint par un tunnel SSH dont le **port local est le même** que `KC_ADMIN_PORT` (par exemple `ssh -L 8181:127.0.0.1:8181 ...`) : l'adresse du realm `master` est `http://127.0.0.1:8181`, le navigateur doit donc utiliser exactement celle-là.

La console n'est **jamais** exposée sur Internet : sur le site de Keycloak, Caddy répond 404 à `/admin*`, `/metrics*` et `/realms/master*`. Les realms `agencysuite` et `platform` restent publics (connexion des utilisateurs).

### 3. Secret du compte de service du backend

Au premier démarrage, Keycloak génère le secret du client confidentiel `agencysuite-backend`. Sans lui, le backend démarre mais les invitations répondent 503 `identity-admin-unavailable`.

1. Console > realm `agencysuite` > *Clients* > `agencysuite-backend` > onglet *Credentials* > copier le *Client secret*.
2. Le coller dans `deploy/recette/.env` : `KEYCLOAK_BACKEND_CLIENT_SECRET=<secret copié>`.
3. Recréer le backend pour qu'il lise la nouvelle valeur : `docker compose up -d backend`.

Le secret n'est **jamais** dans un fichier versionné, ni dans une sortie de commande ou un compte rendu.

### 4. Utilisateur éditeur (back-office)

Le back-office n'a pas encore d'écran : l'éditeur appelle l'API avec un jeton du realm `platform`. Le realm de recette n'a **aucun client de développement** (pas de connexion par mot de passe) ; la procédure ci-dessous crée un client **temporaire**, supprimé aussitôt.

Utilisateur fictif dans Keycloak (par exemple `essai-editeur`) :

```powershell
$editorPw = New-Secret
Invoke-Kcadm @"
`$K create users -r platform `$C -i -s username=essai-editeur -s email=editeur@example.test -s emailVerified=true -s enabled=true -s firstName=Essai -s lastName=Editeur > /tmp/id
`$K set-password -r platform `$C --username essai-editeur --new-password '$editorPw'
cat /tmp/id
"@
```

La commande affiche l'identifiant (`sub`) de l'utilisateur. L'inscrire dans la base de l'application (table `platform_user`) :

```powershell
Invoke-Psql @"
INSERT INTO platform_user (id, external_idp_id, email, full_name, role, status, created_at, updated_at, version)
VALUES (uuidv7(), '<sub affiché ci-dessus>', 'editeur@example.test', 'Essai Editeur', 'ADMIN', 'ACTIVE', now(), now(), 0);
"@
```

Première connexion (double authentification obligatoire dans le realm `platform`) : ouvrir `https://auth.recette.localhost:8443/realms/platform/account`, se connecter, configurer l'application TOTP (action requise).

### 5. Agence de démonstration et rattachement du gérant

**a. Client temporaire.** Créer un client `tmp-cli` dans le realm `platform` (accès direct par mot de passe, avec l'audience de l'API) :
```powershell
Invoke-Kcadm @"
CID=`$(`$K create clients -r platform `$C -i -s clientId=tmp-cli -s enabled=true -s publicClient=true -s directAccessGrantsEnabled=true -s standardFlowEnabled=false -s 'redirectUris=[]' -s 'webOrigins=[]')
`$K create clients/`$CID/protocol-mappers/models -r platform `$C -s name=agencysuite-api-audience -s protocol=openid-connect -s protocolMapper=oidc-audience-mapper -s consentRequired=false -s 'config."included.custom.audience"=agencysuite-api' -s 'config."access.token.claim"=true' -s 'config."id.token.claim"=false' -s 'config."introspection.token.claim"=true'
"@
```
**b. Jeton, agence et gérant.** Obtenir un jeton (mot de passe de l'éditeur et code TOTP à 6 chiffres) et l'utiliser pour créer l'agence puis rattacher le gérant. Le jeton ne s'affiche pas et ne se colle nulle part :
```powershell
$app = "https://recette.localhost:8443"; $auth = "https://auth.recette.localhost:8443"
$totp = Read-Host "Code TOTP de l'éditeur"
$r = curl.exe -sk -X POST "$auth/realms/platform/protocol/openid-connect/token" -d grant_type=password -d client_id=tmp-cli -d scope=openid `
     --data-urlencode "username=essai-editeur" --data-urlencode "password=$editorPw" -d "totp=$totp" | ConvertFrom-Json
$h = @("-H", "Authorization: Bearer $($r.access_token)", "-H", "Content-Type: application/json")
# Le JSON passe par un fichier temporaire (sans BOM) : le jeton ne s'affiche nulle part.
function Invoke-Api([string]$Url, [string]$Json) {
    $f = [System.IO.Path]::GetTempFileName()
    [System.IO.File]::WriteAllText($f, $Json, [System.Text.UTF8Encoding]::new($false))
    curl.exe -sk -X POST @h --data-binary "@$f" $Url
    Remove-Item $f
}

$agencyJson = Invoke-Api "$app/api/v1/backoffice/agencies" '{"name":"Agence Demo Recette","subdomain":"agence-demo-recette","planCode":"PRO","period":"MONTHLY","startDate":"2026-12-05","modules":[]}'
$agencyJson
$agencyId = ($agencyJson | ConvertFrom-Json).id

Invoke-Api "$app/api/v1/backoffice/agencies/$agencyId/manager" '{"email":"gerant@example.test","firstName":"Gerant","lastName":"Fictif"}'
```
Réponse attendue : `{"id":"...","status":"INVITED","invitationSent":true}`. C'est le **test des appels internes** du backend à Keycloak (jeton de service, Organization, utilisateur, e-mail). `503 identity-admin-unavailable` : le secret de l'étape 2 manque ou n'a pas été pris en compte.
**c. Supprimer le client temporaire.**
```powershell
Invoke-Kcadm @"
`$K delete clients/`$(`$K get clients -r platform `$C -q clientId=tmp-cli --fields id --format csv --noquotes) -r platform `$C
"@
```

### 6. Invitation du gérant

L'e-mail d'invitation arrive dans Mailpit : **http://127.0.0.1:8026**. Suivre le lien (valable 72 heures), choisir un mot de passe de 12 caractères au moins, puis ouvrir `https://recette.localhost:8443`. Le gérant peut ensuite inviter un commercial depuis *Administration > Utilisateurs* ; l'invitation arrive aussi dans Mailpit.

### 7. Remplacer l'administrateur temporaire (en dernier)

L'administrateur du `.env` est temporaire (Keycloak l'affiche d'ailleurs en bandeau). À remplacer par un compte nominatif avec double authentification, **en dernier** : ensuite `kcadm` n'est plus utilisable avec un mot de passe seul.

1. Console > realm **`master`** > *Users* > *Add user* : nom, e-mail, *Email verified*. Onglet *Credentials* : mot de passe long. Onglet *Role mapping* > *Assign role* : rôle `admin`. Dans l'onglet *Details*, ajouter l'action requise *Configure OTP*.
2. Fenêtre privée : se connecter avec ce compte, configurer l'application TOTP, vérifier que la console s'ouvre.
3. Retour dans la console avec le premier compte : supprimer l'utilisateur temporaire (`temp-admin`).
4. Les variables `KC_BOOTSTRAP_ADMIN_*` du `.env` restent sans effet tant que le realm `master` existe (elles ne servent qu'à sa création). Ne pas les réutiliser comme mot de passe.

## Contrôles

```powershell
curl.exe -skI https://recette.localhost:8443/                  # en-têtes de sécurité et CSP
curl.exe -sk https://recette.localhost:8443/api/v1/platform/info
curl.exe -sk -o NUL -w "%{http_code}`n" https://recette.localhost:8443/actuator/health      # 200 : page du frontend, pas l'actuator
curl.exe -sk https://auth.recette.localhost:8443/realms/agencysuite/.well-known/openid-configuration   # issuer public
curl.exe -sk -o NUL -w "%{http_code}`n" https://auth.recette.localhost:8443/admin/          # 404
curl.exe -sk -o NUL -w "%{http_code}`n" https://auth.recette.localhost:8443/realms/master/.well-known/openid-configuration   # 404 : le realm master n'est pas public
```

- Seuls `/api/*` atteignent le backend. `/actuator`, `/v3/api-docs` et `/swagger-ui` reçoivent la page du frontend (retour sur `index.html`) ; springdoc est de toute façon désactivé (`SPRINGDOC_API_DOCS_ENABLED`, `SPRINGDOC_SWAGGER_UI_ENABLED`).
- Une violation de CSP s'affiche dans la console du navigateur (F12). Il ne doit y en avoir aucune.
- L'adresse IP de l'audit est celle du client vue par Caddy : Caddy ignore les `X-Forwarded-For` envoyés par les clients et pose les siens (documentation Caddy 2.11, directive `reverse_proxy`).

## Stockage objet et clé maître

Étape 6, lot 1a. Le backend range les fichiers dans SeaweedFS (API S3) et les chiffre avec la clé de l'agence ; cette clé est chiffrée par la **clé maître**. Aucun écran ni point d'accès public : ce sont des briques internes.

- **`seaweedfs`** : réseau `data` seulement (`internal: true`), **jamais de `ports:`**. Une seule identité S3, limitée au compartiment (`Read`, `Write`, `List`), décrite par le fichier de configuration S3 de SeaweedFS (`-s3.config`) que Compose produit depuis `STORAGE_S3_ACCESS_KEY` et `STORAGE_S3_SECRET_KEY` du `.env` (`configs` avec `content`, en bas de `compose.yaml`) : aucune clé dans le dépôt. Un accès anonyme ou une mauvaise clé reçoit **403**. Compose refuse de démarrer si l'une des deux clés manque. Prérequis : Docker Compose 2.23 ou plus (`configs` avec `content`).
- **`seaweedfs-init`** : service ponctuel (`weed shell`, commande `s3.bucket.create`) qui crée le compartiment `STORAGE_S3_BUCKET` puis s'arrête (`Exited (0)`). Rejouable. Le backend ne démarre qu'après lui (`service_completed_successfully`) et vérifie lui-même, au démarrage, que le compartiment existe : l'application ne le crée jamais.
- **`AGENCYSUITE_MASTER_KEY`** : 32 octets aléatoires en Base64, **secret obligatoire** (Compose refuse de démarrer sans). Un backend dont la clé est absente ou mal formée refuse de démarrer, avec un message qui ne contient pas la valeur. Elle n'est jamais journalisée.
  - **La conserver à part** (coffre de mots de passe, hors du VPS et hors du dépôt) : la perdre rend illisibles tous les fichiers chiffrés.
  - **Ne pas la changer** sur une pile dont la base contient déjà des clés d'agence : les clés enveloppées par l'ancienne valeur ne s'ouvrent plus (erreur « clé de données de l'agence illisible » dans le journal du backend). La rotation viendra avec le coffre de secrets.
- **Durcissement** (comme les autres services : utilisateur non root, `cap_drop: [ALL]`, `no-new-privileges`, limite de mémoire, journaux limités) avec **une exception notée** : `seaweedfs` n'est pas en `read_only: true`. Compose dépose le fichier d'identité dans le système de fichiers du conteneur avant son démarrage, ce qu'un conteneur en lecture seule refuse (« cannot create config … in read-only service »). Le service tourne en uid 1000 (`seaweed`) dès le départ, ce qui évite le passage par root de l'entrypoint de l'image (`chown` puis `su-exec`). L'autre voie, sans fichier (variables `AWS_ACCESS_KEY_ID` et `AWS_SECRET_ACCESS_KEY` de SeaweedFS), donnerait une identité administrateur sur tous les compartiments : moins sûre.
- **Sauvegardes** : le volume nommé **`seaweedfs-data`** contient les fichiers (chiffrés). Il fait partie de ce qu'il faudra sauvegarder au lot 5 de la recette, avec la base `agencysuite` (qui porte les clés d'agence enveloppées) et la **clé maître**. Ces trois éléments vont ensemble : une base restaurée sans la bonne clé maître, ou des fichiers sans leur base, ne se relisent pas. `down -v` efface le volume : les fichiers sont perdus (avec la base, rien d'incohérent).

Contrôles (pile démarrée, même fenêtre PowerShell que l'essai local) :

```powershell
docker compose ps -a seaweedfs seaweedfs-init backend            # seaweedfs et backend "healthy", seaweedfs-init "Exited (0)"
docker compose port seaweedfs 8333                               # aucune ligne : jamais publié
# Accès anonyme refusé (403), depuis l'intérieur du réseau "data"
docker compose exec seaweedfs wget -S -q -O /dev/null http://127.0.0.1:8333/agencysuite/ 2>&1 | Select-String "HTTP/"
# Migration V12 appliquée par le compte propriétaire, Row Level Security activée
Invoke-Psql "SELECT version, description FROM flyway_schema_history ORDER BY installed_rank DESC LIMIT 1; SELECT relname, relrowsecurity FROM pg_class WHERE relname = 'agency_encryption_key'"
```

## Antivirus

Étape 6, lot 1b. Le backend envoie les fichiers à analyser à ClamAV (démon `clamd`, protocole `INSTREAM`, port 3310 du service `clamav`). Aucun écran ni point d'accès public : ce sont des briques internes.

- **Jamais publié.** Le protocole de `clamd` n'a ni chiffrement ni authentification (avertissement de la documentation ClamAV) : le service n'a **jamais de `ports:`** et n'est joint que par le backend, par le réseau `data` (adresse `clamav:3310`, fixée par `compose.yaml`).
- **Deux réseaux** (à documenter, c'est une exception au « tout sur `data` ») : `data` est `internal: true`, donc **sans accès à Internet** ; ClamAV doit pourtant télécharger ses signatures (`freshclam`). Il a donc un second réseau, **`clamav-updates`**, avec accès sortant, sur lequel il est **seul** et qui ne publie rien. Sans lui, l'image garderait indéfiniment les signatures de sa date de construction. La machine doit laisser ClamAV joindre le miroir des signatures (`database.clamav.net`).
- **Version figée** : `clamav/clamav:1.5.5` (jamais `stable` ni `latest`). L'image contient déjà les signatures de sa construction : `clamd` démarre en une vingtaine de secondes sans rien télécharger ; `freshclam` met ensuite la base à jour dans le volume nommé `clamav-data` (**à ne pas sauvegarder** : données publiques, re-téléchargeables). Essayé : `daily` passé de la version 28196 (image) à 28206 par le second réseau, au premier démarrage.
- **Réglages** (variables `CLAMD_CONF_<Option>` de l'image) : `StreamMaxLength 50M` (flux maximal ; défaut de ClamAV 100M ; au-dessus des 25 Mo de fichiers du produit, et **sous** `MaxFileSize` pour qu'un flux trop gros soit une erreur, jamais ignoré comme « sain ») ; `ConcurrentDatabaseReload no` (pas de seconde copie des signatures en mémoire pendant un rechargement : pic de ~1 Gio au lieu de ~2 Gio ; les analyses attendent la fin du rechargement) ; `AlertExceedsMax yes` (voir ci-dessous).
- **Fichier qui dépasse une limite d'analyse = infecté (quarantaine)** : par défaut (`AlertExceedsMax no`), ClamAV déclare `OK` une archive qu'il n'a pas pu analyser jusqu'au bout parce qu'elle dépasse `MaxFileSize` (100M), `MaxScanSize` (400M, cumul décompressé) ou `MaxRecursion` (17 niveaux) : le contenu non analysé passerait pour sain. Avec `AlertExceedsMax yes`, ClamAV répond `Heuristics.Limits.Exceeded.<limite> FOUND` ; le backend le traite comme tout verdict infecté (quarantaine, ADR-12). Une très grosse archive légitime peut donc être mise en quarantaine à tort : c'est le côté sûr, à garder en tête pour le support. Mesuré sur l'image figée avec des archives ZIP inoffensives imbriquées sur 30 niveaux : `OK` sans ce réglage, `Heuristics.Limits.Exceeded.MaxRecursion FOUND` avec. Un flux de plus de 50 Mio (`StreamMaxLength`) reste une **erreur** d'analyse, jamais « sain ».
- **Mémoire mesurée** : 0,93 à 1,15 Gio au repos (1,0 Gio pendant et après l'analyse d'un flux de 30 Mio), pic de ~1,03 Gio au démarrage et pendant un rechargement des signatures. Limite : **1,5 Gio** (`mem_limit: 1536m`).
- **Durcissement** comme les autres services (`cap_drop: [ALL]`, `no-new-privileges`, limite de mémoire, journaux limités, redémarrage automatique), avec **deux exceptions notées** : (1) **pas de `read_only: true`** : le script `/init` de l'image écrit `/etc/clamav/clamd.conf` (variables `CLAMD_CONF_*`), crée `/run/clamav` et change le propriétaire du volume des signatures, et `clamd` écrit ses flux dans un fichier temporaire ; (2) **cinq capacités rendues** : `CHOWN` (le script change le propriétaire du volume), `SETUID` et `SETGID` (`clamd` et `freshclam` quittent root pour l'utilisateur `clamav`), `FOWNER` et `DAC_OVERRIDE`, **ajoutées une à une par essai** : sans `FOWNER`, l'initialisation échoue (`install: can't change permissions of /run/clamav`) ; sans `DAC_OVERRIDE` (avec `FOWNER`), `clamd` ne démarre pas.
- **Le backend ne dépend pas de ClamAV pour démarrer** : `depends_on` sans condition de santé, avec `required: false` (ClamAV démarre avant lui, il ne l'attend pas). Essayé : le backend est `healthy` avec ClamAV **arrêté** puis **supprimé** de la pile. Sans antivirus, les analyses échouent (« antivirus indisponible ») et les fichiers resteront en quarantaine (ADR-12) ; l'application tourne.

Contrôles (pile démarrée, même fenêtre PowerShell que l'essai local) :

```powershell
docker compose ps clamav                                         # "healthy" (la sonde de l'image envoie PING, attend PONG)
docker compose port clamav 3310                                  # aucune ligne : jamais publié
docker compose exec clamav sh -c 'grep -E "^(StreamMaxLength|ConcurrentDatabaseReload|AlertExceedsMax)" /etc/clamav/clamd.conf'
docker compose logs clamav | Select-String "updated|up-to-date"  # freshclam a joint le miroir par clamav-updates
# Joignable depuis le backend (ni curl ni wget dans son image : /dev/tcp de bash) :
docker compose exec backend bash -c 'exec 3<>/dev/tcp/clamav/3310; printf "zPING\0" >&3; head -c 4 <&3; echo'   # PONG
```

## Taille des corps de requête (Caddy)

Étape 6, lot 2b. `Caddyfile`, site de l'application, directive `request_body` (documentation Caddy 2.11 : `max_size` accepte les tailles de `go-humanize`, rejette tout de suite en **413** une requête dont le `Content-Length` dépasse, et coupe en **413** une lecture qui dépasse) :

| Requête | Limite | Raison |
| --- | --- | --- |
| `POST /api/v1/files/folders/<dossier>/files` (dépôt d'un fichier, corps brut) | **26 MiB** (`26MiB` = 27 262 976 octets) | 25 MiB du backend (`agencysuite.files.max-file-size: 25MB` de Spring = 25 × 1024 × 1024 octets) + 1 MiB de marge. Le backend reste juge de la limite exacte (413 `file-too-large`, en `application/problem+json`). |
| tout le reste | **10 MB** (10 000 000 octets) | inchangé |

- **Unités** : `MB` = 1 000 000 octets, `MiB` = 1 048 576 octets (`go-humanize`). Ne pas écrire `26MB` : ce serait 26 000 000 octets, **moins** que les 26 214 400 octets (25 MiB) que le backend accepte.
- **Deux matchers exclusifs** (`@file_upload` et `@other_requests not { … }`) : deux `request_body` qui s'appliqueraient au même dépôt laisseraient la plus petite limite gagner (10 MB).
- **Délais** : rien ne coupe un dépôt lent tant que le client continue d'envoyer. Caddy : `read_body` (durée totale) sans limite par défaut, `read_body_idle` (arrêt entre deux lectures) 1 minute ; `reverse_proxy` : pas de `read_timeout` ni de `write_timeout` par défaut. Essayé sur une pile jetable : un dépôt de 25 MiB envoyé à débit limité (plus d'une minute au total) traverse Caddy et le backend sans coupure (voir le compte rendu du lot 2b).
- Pour distinguer qui a refusé : le **413 de Caddy** a un corps vide ; celui du backend est un `application/problem+json`.

## Arrêt, remise à zéro, mise à jour

```powershell
docker compose stop                 # arrêt, données conservées
docker compose up -d                # redémarrage
docker compose down -v              # TOUT effacer : bases, realms, certificats de Caddy, fichiers de SeaweedFS
```

- **Repartir de zéro** : `down -v`, puis `up -d`. Les realms ne sont importés (`--import-realm`) que s'ils **n'existent pas** : modifier `keycloak/realms/*.json` n'a d'effet que sur une base neuve (ou après suppression du realm dans la console, qui efface ses utilisateurs et Organizations). Les variables du `.env` lues par les realms (adresses, SMTP) ne sont lues **qu'à cet import** ; un changement ultérieur se fait dans la console (*Realm settings*, *Clients*).
- Après `down -v`, le realm `master` est recréé et le secret du compte de service change : recommencer les étapes 1 et 3 du premier démarrage.
- **Mettre à jour une image** : reconstruire l'image locale (ou, avec les images publiées, changer l'étiquette : voir « Images publiées »), puis `docker compose up -d` : seuls les services dont l'image change sont recréés. Le schéma de la base est migré au démarrage du backend (Flyway). Modifier `Caddyfile` ne recrée pas Caddy : `docker compose up -d --force-recreate caddy`.
- **Journaux** : `docker compose logs <service> --tail 50`. Rotation Docker : 3 fichiers de 10 Mo par service. Les journaux de Keycloak ne contiennent pas les connexions (écouteur `jboss-logging` retiré des realms) ; les événements se consultent dans la console (*Events*).
- **Mémoire** : `docker stats --no-stream`.

## Mettre à jour Keycloak

Keycloak **migre sa base au démarrage** : une fois démarrée avec la nouvelle version, la base ne peut plus servir à l'ancienne. Le retour arrière demande donc **deux** choses (l'ancienne image et la sauvegarde de la base), d'où la sauvegarde d'abord. Prévoir une coupure : personne ne peut se connecter pendant que Keycloak redémarre (1 à 2 minutes). La base `agencysuite` n'est pas concernée.

Les commandes ci-dessous ont été essayées sur la pile locale (sauvegarde, lecture du fichier, restauration). Elles supposent la même fenêtre PowerShell que l'essai local (`$env:COMPOSE_FILE` posé, fonction `ConvertTo-Base64` définie dans « Premier démarrage »). Sur le VPS, la variante bash est donnée à côté.

1. **Lire les notes de version et de migration de la version visée** (documentation Keycloak : *Release notes* et *Upgrading Guide*, pour chaque version entre l'actuelle et la visée) : changements incompatibles, options de configuration supprimées ou renommées, étapes intermédiaires éventuelles entre deux versions éloignées. Comparer avec `kc.sh build --help` de la nouvelle version : les options figées dans `deploy/keycloak/Dockerfile` (`KC_DB`, `KC_HEALTH_ENABLED`) doivent toujours exister.

2. **Sauvegarder la base `keycloak` AVANT** : un fichier **hors du dépôt**, dans un dossier à droits restreints (le compte courant seul). Il contient des **secrets** : hachages de mots de passe, secrets de clients, clés de signature des realms.

   ```powershell
   $dir = Join-Path $env:USERPROFILE 'sauvegardes-keycloak'                       # hors du dépôt
   New-Item -ItemType Directory -Force $dir | Out-Null
   icacls $dir /inheritance:r /grant:r "${env:USERNAME}:(OI)(CI)F" | Out-Null     # droits restreints : ce compte seulement
   $dump = Join-Path $dir ('keycloak-' + (Get-Date -Format 'yyyyMMdd-HHmmss') + '.dump')
   # Le fichier passe par le dossier du volume de données : `docker cp` ne lit pas le /tmp du conteneur (tmpfs).
   docker compose exec -T postgres sh -c 'PGPASSWORD="$KEYCLOAK_DB_PASSWORD" pg_dump -h 127.0.0.1 -U keycloak -d keycloak -Fc -f /var/lib/postgresql/keycloak.dump'
   docker compose cp postgres:/var/lib/postgresql/keycloak.dump $dump
   docker compose exec -T postgres rm -f /var/lib/postgresql/keycloak.dump
   ```

   ```sh
   # VPS (bash)
   umask 077; dir=~/sauvegardes-keycloak; mkdir -p "$dir"; chmod 700 "$dir"
   dump="$dir/keycloak-$(date +%Y%m%d-%H%M%S).dump"
   docker compose exec -T postgres sh -c 'PGPASSWORD="$KEYCLOAK_DB_PASSWORD" pg_dump -h 127.0.0.1 -U keycloak -d keycloak -Fc -f /var/lib/postgresql/keycloak.dump'
   docker compose cp postgres:/var/lib/postgresql/keycloak.dump "$dump"
   docker compose exec -T postgres rm -f /var/lib/postgresql/keycloak.dump
   ```

   **Contrôle** : le fichier n'est pas vide et `pg_restore` sait le lire (il liste les objets, rien n'est restauré). Sur la base de l'essai local : environ 280 Ko et 547 objets.

   ```powershell
   (Get-Item $dump).Length
   docker compose cp $dump postgres:/var/lib/postgresql/controle.dump
   docker compose exec -T postgres sh -c 'pg_restore -l /var/lib/postgresql/controle.dump | grep -c .'
   docker compose exec -T postgres rm -f /var/lib/postgresql/controle.dump
   ```

   En bash, remplacer `$dump` par `"$dump"` et `(Get-Item $dump).Length` par `ls -l "$dump"`.

3. **Changer la version** dans `deploy/keycloak/Dockerfile` : les **deux** lignes `FROM quay.io/keycloak/keycloak:<version>` (étape de build et image finale), puis la même version dans `deploy/docker-compose.yml` (pile de développement), pour que les deux restent alignées. Commiter et pousser sur `main` : la CI (`keycloak-image.yml`) construit l'image, l'analyse (Trivy) et la publie. Relever l'étiquette `sha-…` dans le résumé du job, la mettre dans `.env` (`KEYCLOAK_TAG=sha-…`, les autres étiquettes ne bougent pas), puis :

   ```powershell
   docker compose config --images          # contrôle : seule l'image de Keycloak change
   docker compose pull keycloak
   docker compose up -d keycloak           # seul Keycloak est recréé
   docker compose logs keycloak --tail 50  # la migration de la base se lit ici ; healthy en 1 à 2 minutes
   ```

   Essai local : `docker build -t local/agencysuite-keycloak:local deploy\keycloak`, puis `docker compose up -d keycloak` (pas de `pull`).

4. **Vérifier** : `docker compose ps` (Keycloak `healthy`) ; la **connexion** d'un utilisateur de l'agence ; une **invitation** (*Administration > Utilisateurs* ; l'e-mail arrive dans Mailpit en essai local) ; la **console** d'administration sur `127.0.0.1:<KC_ADMIN_PORT>` (réalm `master` et réalms `agencysuite`, `platform`) ; `curl.exe -sk https://auth.recette.localhost:8443/realms/agencysuite/.well-known/openid-configuration` : l'émetteur (`issuer`) est inchangé.

5. **Supprimer la sauvegarde** une fois la mise à jour validée : `Remove-Item $dump` (bash : `rm "$dump"`). Elle contient des secrets : ne la copier nulle part, ne pas la laisser traîner. Ne la supprimer qu'après la validation de l'étape 4 : c'est elle qui permet le retour arrière.

6. **Retour arrière** (la mise à jour échoue ou la validation ne passe pas) : arrêter Keycloak, **restaurer la sauvegarde**, puis revenir à l'étiquette précédente (l'ancienne valeur de `KEYCLOAK_TAG` ou de `IMAGE_TAG` dans `.env` ; les `sha-…` ne sont pas supprimées).

   ```powershell
   docker compose stop keycloak
   $sql = "DROP DATABASE keycloak;`nCREATE DATABASE keycloak OWNER keycloak;"
   docker compose exec -T -e "SQL_B64=$(ConvertTo-Base64 $sql)" postgres sh -c 'echo "$SQL_B64" | base64 -d | psql -U "$POSTGRES_USER" -d postgres -v ON_ERROR_STOP=1'
   docker compose cp $dump postgres:/var/lib/postgresql/keycloak.dump
   docker compose exec -T postgres sh -c 'PGPASSWORD="$KEYCLOAK_DB_PASSWORD" pg_restore -h 127.0.0.1 -U keycloak -d keycloak --no-owner --exit-on-error /var/lib/postgresql/keycloak.dump'
   docker compose exec -T postgres rm -f /var/lib/postgresql/keycloak.dump
   # puis : remettre l'ancienne étiquette dans .env, et
   docker compose up -d keycloak
   ```

   ```sh
   # VPS (bash)
   docker compose stop keycloak
   docker compose exec -T postgres sh -c 'psql -U "$POSTGRES_USER" -d postgres -v ON_ERROR_STOP=1 -c "DROP DATABASE keycloak" -c "CREATE DATABASE keycloak OWNER keycloak"'
   docker compose cp "$dump" postgres:/var/lib/postgresql/keycloak.dump
   docker compose exec -T postgres sh -c 'PGPASSWORD="$KEYCLOAK_DB_PASSWORD" pg_restore -h 127.0.0.1 -U keycloak -d keycloak --no-owner --exit-on-error /var/lib/postgresql/keycloak.dump'
   docker compose exec -T postgres rm -f /var/lib/postgresql/keycloak.dump
   ```

   `DROP DATABASE` échoue tant qu'une connexion est ouverte : Keycloak doit être arrêté. Aucune ligne d'erreur ne doit sortir de `pg_restore`. Essayé sur la pile locale : après une table ajoutée à la base *après* la sauvegarde, la restauration a rendu les realms, utilisateurs, clients et identifiants identiques (comptages et empreinte) et supprimé la table ajoutée.

   Si le fichier de sauvegarde a été perdu, il n'y a pas de retour arrière propre : l'ancienne version de Keycloak ne démarre pas sur une base déjà migrée.

## Choix et points de vigilance

- **Keycloak** (documentation 26.8, guides *Configuring the hostname (v2)* et *Importing and exporting realms*) :
  - `KC_HOSTNAME` : adresse publique complète ; `KC_PROXY_HEADERS=xforwarded` ; `KC_HTTP_ENABLED=true` (le TLS est fait par Caddy) ;
  - `KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true` : le backend joint Keycloak par `http://keycloak:8080` alors que l'adresse publique est fixée ; les jetons gardent l'émetteur public ;
  - `KC_HOSTNAME_ADMIN=http://127.0.0.1:<port>` : adresse propre à la console ; elle **n'empêche pas** l'accès à l'API d'administration par l'adresse publique, d'où le blocage de `/admin*` par Caddy ;
  - `KC_CACHE=local` : un seul nœud, sans cache réparti ni JGroups ;
  - les `${VARIABLE}` des fichiers de realm sont remplacées à l'import par les variables d'environnement du conteneur Keycloak.
- **Console publiée par Caddy, pas par Keycloak** : un conteneur relié à `edge` et à `data` (réseau `internal`) reçoit, pour un port publié, **deux** règles de redirection de Docker : l'une vers son adresse du réseau `edge`, l'autre vers son adresse du réseau interne, injoignable. Selon l'ordre dans lequel Docker joint les réseaux, le port marchait ou non (constaté : timeout après certaines recréations). Caddy n'est que sur `edge` : son port est publié par une seule route, comme le 443. Ne pas remettre de `ports:` sur `keycloak` ni sur `backend`.
- **Realm `master`** : il a pour Frontend URL l'adresse de la console (étape 1) et Caddy répond 404 à `/realms/master*` sur le site public : ni sa page de connexion ni son API ne sont joignables d'Internet. La connexion à la console ne passe que par `127.0.0.1:<port>` (tunnel SSH, même port local). Il reste à protéger les comptes `master` par un mot de passe long, la double authentification (étape 7) et la détection de force brute (étape 1). Ce réglage est un attribut du realm, stocké dans la base de Keycloak : il se refait après `down -v`.
- **CSP** : `style-src 'unsafe-inline'` est un compromis assumé (Angular injecte les styles des composants en balises `<style>`). Dette : une nonce demanderait de réécrire `index.html` à chaque requête. `script-src 'self'` est strict : `angular.json` désactive l'inlining des CSS critiques (`inlineCritical: false`), qui ajoutait un `<script>` en ligne.
- **Connexion à PostgreSQL** : le backend se connecte avec `AGENCYSUITE_DB_USER` (par défaut `agencysuite_owner`), propriétaire de la base `agencysuite` mais **non super-utilisateur**, avec `CREATEROLE` (la migration V3 crée le rôle `agencysuite_app`). À chaque connexion il prend ce rôle (`SET ROLE`), soumis à la Row Level Security. Le super-utilisateur du conteneur (`POSTGRES_USER`) ne sert qu'à l'initialisation et à l'administration (`Invoke-Psql`). Ce compte est créé au premier démarrage de PostgreSQL par `postgres/init/02-create-application-owner.sh` : sur un volume déjà initialisé, le script ne rejoue pas (`down -v`, ou créer le rôle à la main). En tant que propriétaire des tables, ce compte n'est pas soumis aux politiques tant qu'il n'a pas fait `SET ROLE agencysuite_app` : c'est le fonctionnement voulu par la migration V3. La migration V11 (contrainte d'exclusion des tarifs) crée l'extension `btree_gist` : c'est une extension « de confiance » (PostgreSQL 13 et suivants, colonne `trusted` de `pg_available_extension_versions`), que le propriétaire de la base peut créer **sans être super-utilisateur**. Vérifié avec ce compte sur la pile locale : base de recette existante (V10, avec des tarifs) et base neuve. Si des tarifs non archivés se chevauchent déjà, V11 s'arrête avec un message qui nomme la première paire, sans rien modifier.
- **Keycloak fait confiance** aux `X-Forwarded-*` de tout appelant du réseau `edge` (Caddy et le backend). Aucune adresse n'est publiée hors de Caddy et de la console locale.
- Le HTTP/3 est désactivé sur Caddy (le port UDP 443 n'est pas publié).
- Valeurs de HSTS : `max-age=31536000` sans `includeSubDomains` ni `preload`, tant que le domaine principal n'est pas décidé.
