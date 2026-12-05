# Recette, lot 1 — Images Docker et configuration lue au démarrage

Date : 4 décembre 2026. Références : ADR-18, ADR-19, ADR-43 (`docs` du projet de cadrage), dette « Configuration OIDC lue au démarrage, en-têtes transférés derrière le proxy ».

## 1. Objectif

Rendre l'application **déployable sous forme d'images**, sans rien déployer encore :

1. une image du **backend**, une image du **frontend**, une image **Keycloak optimisée** ;
2. un frontend qui lit sa configuration de connexion (OIDC) **au démarrage**, dans un fichier servi avec l'application, au lieu de `http://localhost:8180` écrit dans le code ;
3. un backend qui accepte d'être derrière un proxy (Caddy, lot 2) : vraie adresse IP du client et protocole HTTPS lus dans les en-têtes transférés, **seulement** s'ils viennent d'un proxy interne ;
4. un backend qui peut lire les clés publiques de Keycloak par une adresse **interne** au réseau Docker, tout en vérifiant l'émetteur **public** des jetons.

Le domaine reste un **paramètre** partout : aucune adresse de recette (`recette.<domaine>`) dans le code ni dans les images.

Hors périmètre (lots suivants, ne pas anticiper) :
- `deploy/recette/` (Compose, Caddy, CSP, realms de recette, `.env` de recette, configuration Keycloak `start`/hostname/proxy) → lot 2 ;
- publication des images dans GitHub Container Registry, workflow CI → lot 3 ;
- aucune modification de `.github/workflows/`.

## 2. Frontend : configuration lue au démarrage

### 2.1 Fichier de configuration

- `frontend/public/config.json` (versionné, valeurs **locales**, aucun secret) :
  ```json
  {
    "oidc": {
      "issuer": "http://localhost:8180/realms/agencysuite",
      "clientId": "agencysuite-frontend"
    }
  }
  ```
- En recette, ce fichier sera **remplacé par un montage** en lecture seule (lot 2). L'image peut donc contenir la version locale : si on oublie le montage, la connexion échoue proprement (écran « service de connexion injoignable »), elle ne s'ouvre pas sur un autre serveur.

### 2.2 Chargement

- Nouveau `src/app/core/config/app-config.ts` :
  - type `AppConfig` (`oidc.issuer`, `oidc.clientId`) ;
  - `AppConfigService.load()` : `GET /config.json` par `HttpClient` (pas d'en-tête `Authorization` : l'intercepteur ne vise que `/api/`, à vérifier par un test), résultat mis en cache pour la session ;
  - **validation stricte** : objet attendu, `issuer` URL absolue en `https://`, ou `http://` **uniquement** pour `localhost` / `127.0.0.1` ; `clientId` non vide, sans espace ; tout autre champ ignoré ; en cas d'échec → erreur (aucune valeur par défaut silencieuse).
- `AuthService.initialize()` charge d'abord la configuration ; si le chargement ou la validation échoue → état `unavailable` (écran existant, bouton « Réessayer » qui recharge aussi la configuration).
- `createAuthConfig(origin, oidc)` reçoit l'émetteur et le client ; les autres options restent identiques (code + PKCE, `sessionStorage`, `requireHttps` par défaut). Supprimer le `TODO(etape-12)`.
- Aucun appel à `fetch` direct, aucune variable globale `window.__config`.

### 2.3 Tests (Vitest)

- `app-config.spec.ts` : configuration valide ; `issuer` en `http://` distant refusé ; `issuer` relatif ou absent refusé ; `clientId` vide refusé ; réponse 404 / JSON invalide → erreur ; une seule requête pour deux appels.
- `auth.service.spec.ts` : configuration indisponible → `unavailable` ; `retry()` recharge la configuration ; `configure` reçoit l'émetteur du fichier.
- `auth-token.interceptor.spec.ts` (ou nouveau test) : `/config.json` n'emporte jamais de jeton.

## 3. Image du frontend

- `frontend/Dockerfile`, multi-étapes :
  1. **build** : image Node LTS compatible avec Angular 22 (vérifier la plage supportée, version exacte figée), `npm ci`, `npx ng build --configuration production` ;
  2. **exécution** : image **Caddy 2** (version exacte figée), qui sert les fichiers statiques de `dist/frontend/browser` sur le port **8080**, sous un utilisateur **non root**.
- `frontend/Caddyfile` (copié dans l'image) :
  - `admin off`, `auto_https off` (le HTTPS est fait par le Caddy de façade, lot 2) ;
  - retour sur `index.html` pour les routes Angular (`try_files {path} /index.html`) ;
  - `Cache-Control: no-store` pour `config.json` ; `no-cache` pour `index.html` et `i18n/*.json` ; cache long `immutable` seulement pour les fichiers dont le nom contient l'empreinte ;
  - pas d'en-têtes de sécurité ici (CSP, HSTS… : Caddy de façade, lot 2), pas de route `/api`.
- `frontend/.dockerignore` : `node_modules`, `dist`, `.angular`, `coverage`, `.vscode`.

Pourquoi Caddy aussi pour servir les fichiers : un seul outil à connaître sur le serveur (la façade est aussi Caddy), configuration courte, pas de module à ajouter.

## 4. Backend

### 4.1 En-têtes transférés (adresse IP réelle)

- `application.yml` : `server.forward-headers-strategy: native` (valve `RemoteIpValve` de Tomcat : les en-têtes `X-Forwarded-For` / `X-Forwarded-Proto` ne sont crus que s'ils viennent d'un **proxy interne** — adresses privées et locales, plage par défaut de Spring Boot, à vérifier et citer dans le compte rendu). Ne pas utiliser `framework`, qui croit tous les appelants.
- Vérifier comment l'adresse IP du journal d'audit est lue aujourd'hui : elle doit venir de `request.getRemoteAddr()` (réécrite par la valve). Si du code lit `X-Forwarded-For` lui-même, le retirer et le **signaler**.
- Test d'intégration en **vrai serveur** (`webEnvironment = RANDOM_PORT`, car MockMvc ne passe pas par la valve) : un appel depuis `127.0.0.1` avec `X-Forwarded-For: 203.0.113.7` (adresse de documentation) → c'est cette adresse qui est retenue (vérifier par le moyen le plus simple déjà disponible, par exemple l'entrée d'audit d'une action, sans exposer l'IP dans l'API).

### 4.2 Clés publiques de Keycloak par une adresse interne

- Nouvelles propriétés facultatives, vides par défaut :
  ```yaml
  agencysuite:
    security:
      agency-jwk-set-uri: ${KEYCLOAK_AGENCY_JWK_SET_URI:}
      platform-jwk-set-uri: ${KEYCLOAK_PLATFORM_JWK_SET_URI:}
  ```
- Vides : comportement actuel (clés lues sur `<issuer>/protocol/openid-connect/certs`). Renseignées : clés lues à cette adresse (ex. `http://keycloak:8080/realms/agencysuite/protocol/openid-connect/certs`), **l'émetteur et l'audience restent vérifiés** contre les valeurs publiques.
- Tests : avec une adresse de clés renseignée, un jeton dont l'émetteur ne correspond pas reste refusé ; un jeton correct est accepté (réutiliser l'outillage de jetons simulés existant). Aucun Keycloak réel en CI.

### 4.3 Image du backend

- `backend/Dockerfile`, multi-étapes :
  1. **build** : JDK 25 (Eclipse Temurin, version exacte figée), `./mvnw -B -DskipTests package` (les tests tournent en CI, pas dans l'image) ; extraction en couches avec le mode `tools` du jar Spring Boot (commande à vérifier pour Spring Boot 4.1) ;
  2. **exécution** : JRE 25 (Temurin, même version), utilisateur **non root**, `EXPOSE 8080`, `JAVA_TOOL_OPTIONS` par défaut avec `-XX:MaxRAMPercentage=75`.
- Argument de build `GIT_SHA` → étiquette `org.opencontainers.image.revision` (rempli par la CI au lot 3).
- `backend/.dockerignore` : `target`, `.idea`, fichiers `*.iml`.
- Aucun fichier `.env`, aucune clé, aucun secret dans l'image ; toute la configuration par variables d'environnement (déjà en place : `DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, `KEYCLOAK_*`, `APP_BASE_URL`).

## 5. Image Keycloak optimisée

- `deploy/keycloak/Dockerfile` : `FROM quay.io/keycloak/keycloak:26.8.2`, étape de build `kc.sh build` avec les options **figées au build** (base `postgres`, santé activée, et ce que la documentation 26.8 classe comme option de build), puis image finale prête pour `start --optimized`.
- Aucun realm, aucun utilisateur, aucun mot de passe dans l'image. La configuration d'exécution (`KC_HOSTNAME`, `KC_PROXY_HEADERS`, `KC_HTTP_ENABLED`, import des realms de recette) est au **lot 2**.
- Le `deploy/docker-compose.yml` local **ne change pas** (il reste en `start-dev`).

## 6. Documentation

- `deploy/README.md`, nouvelle section « Images Docker (recette) » : construire les trois images, lancer le frontend avec un `config.json` monté, lancer le backend contre la pile locale (réseau Compose `agencysuite_default`, ports publiés sur `127.0.0.1` seulement), rappel « jamais de secret dans une image ».
- Chemin du dépôt avec espace (`projet sa`) : citer les chemins entre guillemets dans les exemples PowerShell.

## 7. Contrôles avant le compte rendu

- `backend\` : `.\mvnw.cmd verify` vert (nombre de tests avant/après) ; `ModularityTests` vert.
- `frontend\` : `npx ng test --watch=false` vert (nombre avant/après) ; `npm run build` sans nouvel avertissement de budget.
- Les trois images se construisent ; taille de chaque image dans le compte rendu.
- `docker history` des images backend et frontend : aucun `.env`, aucun secret.
- `npm start` en local : la connexion fonctionne toujours (lecture de `public/config.json`).

## 8. Compte rendu

`revue/recette-lot-1-compte-rendu.md` et `revue/recette-lot-1.diff` (inclure `frontend`, `backend`, `deploy`). Préciser les versions exactes retenues (Node, Temurin, Caddy) et où elles ont été vérifiées, la plage d'adresses crue par la valve, et la commande d'extraction en couches utilisée.

Proposer deux commits (sans ligne d'attribution) :
- `feat(frontend): read OIDC configuration at startup from config.json` ;
- `build(docker): backend, frontend and Keycloak images; trust forwarded headers from internal proxies`.
