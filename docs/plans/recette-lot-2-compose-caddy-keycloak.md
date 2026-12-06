# Recette, lot 2 — Pile de recette : Docker Compose, Caddy de façade, Keycloak en production

Date : 5 décembre 2026. Références : ADR-18, ADR-19, ADR-43 ; plan et compte rendu du lot 1 (`docs/plans/recette-lot-1-images-docker-config.md`).

## 1. Objectif

Écrire **toute la pile de recette** dans `deploy/recette/` et la faire tourner **en local**, avec un domaine fictif, exactement comme elle tournera sur le VPS (lot 4) :

- Caddy en façade (HTTPS, en-têtes de sécurité, CSP, routage) ;
- frontend, backend et Keycloak à partir des images du lot 1 ;
- Keycloak en mode production (`start --optimized`), realms de recette sans client de développement ni utilisateur ;
- PostgreSQL non exposé ;
- modèle de `.env` sans aucun secret.

Le domaine reste un **paramètre** : rien d'écrit en dur. Aucune donnée réelle (ADR-43).

Hors périmètre :
- publication des images dans GitHub Container Registry et workflow → lot 3 ;
- commande du VPS, DNS, durcissement du serveur, SMTP réel, sauvegardes → lots 4 et 5 ;
- aucune modification de `.github/workflows/`, ni du code applicatif, sauf ce qui est explicitement demandé ci-dessous.

## 2. Services de la pile

Fichier `deploy/recette/compose.yaml` (projet Compose `agencysuite-recette`, volumes nommés propres à ce projet, jamais partagés avec la pile locale `deploy/docker-compose.yml`).

| Service | Image | Exposé ? |
|---|---|---|
| `caddy` | `caddy:2.11.9-alpine` (même version que le lot 1) | **Seul service publié** : 80 et 443 sur le VPS |
| `frontend` | image du lot 1 | Non |
| `backend` | image du lot 1 | Non (jamais de `ports:`, voir § 5) |
| `keycloak` | image Keycloak optimisée du lot 1 | Non, sauf la console d'administration sur `127.0.0.1` (§ 4.3) |
| `postgres` | `postgres:18.<x>` (version mineure exacte, à figer) | Non |

- Ne mettre **que** les services dont le backend a besoin pour démarrer et fonctionner aujourd'hui. Vérifier dans `pom.xml` et `application.yml` : si RabbitMQ ou S3 ne sont pas encore utilisés par le code, ils **n'entrent pas** dans la pile (ils viendront avec l'étape qui les utilise). Le dire dans le compte rendu.
- Images de l'application désignées par variables : `${REGISTRY}/agencysuite-backend:${IMAGE_TAG}` (idem frontend et Keycloak), pour pouvoir passer aux images de GitHub Container Registry au lot 3 sans toucher au fichier.
- **Réseaux** :
  - `edge` : `caddy`, `frontend`, `backend`, `keycloak` ;
  - `data` (`internal: true`, pas d'accès à Internet) : `backend`, `keycloak`, `postgres`.
- **Durcissement de chaque conteneur**, quand l'image le permet (le vérifier service par service, noter les exceptions) : `read_only: true` avec les `tmpfs` nécessaires, `cap_drop: [ALL]`, `security_opt: [no-new-privileges:true]`, `restart: unless-stopped`, limite de mémoire (`mem_limit`), journaux Docker avec rotation (`json-file`, `max-size: 10m`, `max-file: 3`).
- `healthcheck` sur `postgres`, `keycloak` (port de gestion 9000, `/health/ready`) et `backend` (`/actuator/health/readiness`, avec un outil réellement présent dans l'image ; sinon le signaler), `depends_on` avec `condition: service_healthy`.
- Budget mémoire total à indiquer dans le compte rendu (cible : tenir largement dans 12 Go).

## 3. Caddy de façade

Fichier `deploy/recette/Caddyfile`. Deux sites, adresses en variables (`{$APP_DOMAIN}`, `{$AUTH_DOMAIN}`), e-mail ACME en variable.

### 3.1 Site de l'application (`recette.<domaine>`)

- `/api/*` → `backend:8080` ; **tout le reste** → `frontend:8080`. Rien d'autre n'atteint le backend : `/actuator`, `/v3/api-docs`, `/swagger-ui` ne sont pas joignables de l'extérieur (à vérifier par un test).
- Caddy écrase `X-Forwarded-For` envoyé par le client (comportement par défaut sans `trusted_proxies` : le vérifier dans la documentation 2.11 et le citer).
- Taille maximale du corps des requêtes : valeur raisonnable (par exemple 10 Mo), à ajuster quand l'espace de fichiers arrivera.
- En-têtes de sécurité :
  - `Strict-Transport-Security: max-age=31536000` (sans `preload`, sans `includeSubDomains` tant que le domaine principal n'est pas décidé) ;
  - `X-Content-Type-Options: nosniff` ;
  - `Referrer-Policy: strict-origin-when-cross-origin` ;
  - `Permissions-Policy` restrictive (caméra, micro, géolocalisation désactivés : la caméra reviendra avec l'OCR) ;
  - `-Server` (en-tête retiré).
- **CSP** (`Content-Security-Policy`, appliquée, pas seulement en rapport) :
  ```
  default-src 'self';
  script-src 'self';
  style-src 'self' 'unsafe-inline';
  img-src 'self' data:;
  font-src 'self';
  connect-src 'self' https://{$AUTH_DOMAIN};
  frame-ancestors 'none';
  base-uri 'self';
  form-action 'self';
  object-src 'none'
  ```
  - `script-src 'self'` **sans** `'unsafe-inline'` : vérifier que le build Angular n'insère aucun script en ligne ni attribut `onload` (l'inlining des CSS critiques le fait). Si c'est le cas, le désactiver dans `angular.json` (`optimization.styles.inlineCritical: false`) : c'est la seule modification permise côté frontend dans ce lot.
  - `style-src 'unsafe-inline'` : compromis assumé (Angular injecte les styles des composants en balises `<style>`) ; la nonce CSP d'Angular demanderait de réécrire `index.html` à chaque requête. À noter comme dette.
  - Si la connexion OIDC ou le rafraîchissement du jeton ont besoin d'autre chose (iframe, autre origine), **s'arrêter et l'expliquer**, ne pas élargir la politique au hasard.

### 3.2 Site de Keycloak (`auth.recette.<domaine>`)

- Tout → `keycloak:8080`, **sauf** `/admin*` et `/metrics*` → réponse 404 : la console d'administration n'est jamais exposée sur Internet (ADR-43).
- En-têtes : HSTS, `nosniff`, `Referrer-Policy`, `-Server`. Pas de CSP ajoutée ici (Keycloak pose la sienne sur ses pages ; ne pas la casser).

## 4. Keycloak en production

### 4.1 Lancement

`start --optimized --import-realm` avec, à l'exécution :
- `KC_HOSTNAME=https://{auth domain}` (adresse publique complète, port compris en local) ;
- `KC_PROXY_HEADERS=xforwarded`, `KC_HTTP_ENABLED=true` (le TLS est fait par Caddy) ;
- base `keycloak` sur `postgres` (script d'initialisation de la pile locale réutilisé ou recopié) ;
- `KC_BOOTSTRAP_ADMIN_USERNAME` / `KC_BOOTSTRAP_ADMIN_PASSWORD` depuis `.env` (administrateur temporaire, procédure de remplacement dans le README) ;
- **appels internes du backend** (API d'administration et clés publiques par `http://keycloak:8080`) : vérifier dans la documentation 26.8 l'option qui permet ces appels internes alors que l'adresse publique est fixée (probablement `KC_HOSTNAME_BACKCHANNEL_DYNAMIC=true`), et le **prouver** par le test de bout en bout (§ 7 : une invitation doit fonctionner).

### 4.2 Realms de recette

`deploy/recette/keycloak/realms/agencysuite-realm.json` et `platform-realm.json`, dérivés des realms locaux :
- **retirer** le client `agencysuite-dev-cli` et tout utilisateur ;
- client `agencysuite-frontend` : public, PKCE `S256` obligatoire, `redirectUris` et `webOrigins` **exacts** sur l'adresse de l'application (pas de `*` seul) ;
- client `agencysuite-backend` : confidentiel, comptes de service seulement, portée `kc-admin-api`, **seulement** `manage-users` et `manage-organizations` (ADR-39) ; **aucun secret dans le fichier** ;
- `sslRequired: external`, protection contre la force brute active, durées de session et événements identiques aux realms locaux, sans l'écouteur `jboss-logging` ;
- realm `platform` : double authentification obligatoire, comme en local ;
- SMTP du realm (`from`, hôte, port, utilisateur, mot de passe) **par variables** ;
- adresses (application, domaine) par variables. Vérifier dans la documentation 26.8 que l'import remplace les `${VARIABLE}` dans les fichiers de realm ; sinon, s'arrêter et proposer une solution.
- Rappel : `--import-realm` n'importe qu'un realm absent. Le README dit comment repartir de zéro en recette (suppression du volume).

### 4.3 Console d'administration

Publiée seulement sur `127.0.0.1:${KC_ADMIN_PORT}` (par défaut 8181, différent de la pile locale), utilisable sur le VPS par un tunnel SSH. Vérifier l'option 26.8 qui donne une adresse propre à la console (probablement `KC_HOSTNAME_ADMIN`) et qu'elle fonctionne derrière ce port.

### 4.4 Secret du compte de service

Au premier démarrage, Keycloak génère le secret de `agencysuite-backend`. Procédure dans le README : le lire dans la console, le copier dans `deploy/recette/.env` (`KEYCLOAK_BACKEND_CLIENT_SECRET`), redémarrer le backend. Jamais dans un fichier versionné, jamais dans une sortie de commande collée dans un compte rendu.

## 5. Backend en recette

Variables dans `compose.yaml` (valeurs venant de `.env`) :
- `DB_URL`, `DB_USERNAME`, `DB_PASSWORD` ;
- `KEYCLOAK_AGENCY_ISSUER` / `KEYCLOAK_PLATFORM_ISSUER` = adresses **publiques** ;
- `KEYCLOAK_AGENCY_JWK_SET_URI` / `KEYCLOAK_PLATFORM_JWK_SET_URI` = adresses **internes** (`http://keycloak:8080/...`) ;
- `KEYCLOAK_BASE_URL=http://keycloak:8080`, `KEYCLOAK_BACKEND_CLIENT_SECRET`, `APP_BASE_URL` ;
- springdoc désactivé (`SPRINGDOC_API_DOCS_ENABLED=false`, `SPRINGDOC_SWAGGER_UI_ENABLED=false` : vérifier les noms des propriétés pour springdoc 3.1).

Jamais de `ports:` sur le backend : la valve des en-têtes transférés croit les adresses privées (compte rendu du lot 1, § 8).

## 6. Fichiers d'accompagnement

- `deploy/recette/.env.example` : toutes les variables, **mots de passe et secrets vides**, commentaires en français. `deploy/recette/.env` est déjà ignoré par Git (`.env` dans `.gitignore`) : le vérifier.
- `deploy/recette/frontend-config.json.example` (ou génération documentée) : le `config.json` du frontend en recette, monté en lecture seule sur `/srv/config.json`.
- `deploy/recette/compose.local.yaml` : surcharge **pour l'essai local uniquement** :
  - domaine fictif `recette.localhost` et `auth.recette.localhost` (les navigateurs Chromium résolvent `*.localhost` vers la machine : aucune modification du fichier `hosts`, donc aucun droit administrateur) ;
  - Caddy publié sur `127.0.0.1:8443` seulement, certificats internes de Caddy (le navigateur affichera un avertissement à accepter) ;
  - Mailpit (version figée) pour recevoir les e-mails d'invitation, publié sur `127.0.0.1` ;
  - images locales du lot 1.
- `deploy/recette/README.md` : démarrage local, premier démarrage (administrateur Keycloak temporaire, secret du compte de service, utilisateur éditeur, création d'une agence de démonstration fictive, rattachement du gérant), arrêt, remise à zéro, mise à jour d'une image. Le VPS lui-même est au lot 4 : ne pas l'écrire ici.

## 7. Dette traitée au passage

Dans `deploy/docker-compose.yml` (pile locale), **figer** les versions encore flottantes : `chrislusf/seaweedfs:latest`, `axllent/mailpit:latest`, et préciser `postgres:18`, `rabbitmq:4-management`, `clamav/clamav:stable`, `gotenberg/gotenberg:8` en versions exactes. C'est la seule modification permise de ce fichier. Versions vérifiées à la source, listées dans le compte rendu.

## 8. Contrôles avant le compte rendu

Tous en local, pile de recette lancée avec la surcharge `compose.local.yaml` :

1. `docker compose config` sans erreur ; `docker compose ps` : tous les services `healthy`.
2. Ports : seul `127.0.0.1:8443` (Caddy), la console Keycloak et Mailpit sont publiés (`docker compose ps`, `netstat`).
3. `curl -k` sur l'application : en-têtes de sécurité et CSP présents ; `/api/...` atteint le backend ; `/actuator/health`, `/v3/api-docs`, `/swagger-ui.html` **ne** l'atteignent **pas** (réponse du frontend ou 404).
4. `curl -k` sur Keycloak : `/realms/agencysuite/.well-known/openid-configuration` donne l'`issuer` public ; `/admin/` → 404.
5. Parcours complet **avec des données fictives** (`@example.test`) :
   - création de l'utilisateur éditeur, création d'une agence de démonstration, rattachement du gérant ;
   - e-mail d'invitation reçu dans Mailpit, choix du mot de passe ;
   - connexion sur `https://recette.localhost:8443` en français puis en arabe, ouverture des écrans Clients, Voyageurs, Fournisseurs, Demandes ;
   - **console du navigateur sans aucune violation de CSP** ;
   - le gérant invite un commercial : l'invitation fonctionne (preuve des appels internes à Keycloak) ;
   - l'entrée d'audit de connexion porte l'adresse du client vue par Caddy, pas celle du conteneur Caddy.
6. Pile locale de développement (`deploy/docker-compose.yml`) toujours fonctionnelle après le gel des versions.
7. `git status` : aucun `.env`, aucun secret, aucune sortie de commande avec un secret dans les fichiers suivis.

## 9. Compte rendu

`revue/recette-lot-2-compte-rendu.md` et `revue/recette-lot-2.diff` (`deploy`, et `frontend` si `angular.json` a changé). Préciser :
- versions exactes et sources ;
- options Keycloak 26.8 retenues (appels internes, console d'administration, variables dans les realms) et où elles ont été vérifiées ;
- services écartés de la pile et pourquoi ;
- exceptions au durcissement par service ;
- budget mémoire mesuré (`docker stats`) ;
- résultats des contrôles du § 8, avec les en-têtes obtenus.

Commits proposés (sans ligne d'attribution) :
- `build(deploy): pin image versions of the local stack` ;
- `feat(deploy): recette stack with Caddy, Keycloak in production mode and recette realms`.
