# Étape 6, lot 0 — Nettoyage avant l'espace de fichiers

Date : 7 décembre 2026. Références : mémo produit, section 8 « Dette technique » (lignes marquées « Lot de nettoyage ») ; ADR-41 ; comptes rendus de l'étape 5, de la recette et de l'habillage.

## 1. Objectif

Solder la petite dette accumulée avant d'attaquer le stockage de fichiers, **sans changer le comportement visible** (sauf le point 2.1, invisible pour l'utilisateur). Chaque point est petit et indépendant ; s'il se révèle plus gros que prévu, **s'arrêter et le signaler** au lieu de l'élargir.

## 2. Contenu

### 2.1 `defaultCurrency` dans `SupplierRef`

La fiche prestation fait un appel de plus pour connaître la devise par défaut du fournisseur (lot 6a de l'étape 5). Ajouter `defaultCurrency` à la référence de fournisseur renvoyée avec la prestation (`SupplierRef` côté backend et type TypeScript), et supprimer l'appel supplémentaire côté frontend. Tests backend (champ présent, isolation inchangée) et frontend (un seul appel).

### 2.2 Contrainte `EXCLUDE` contre le chevauchement des tarifs (ADR-41)

Le non-chevauchement est contrôlé par l'application sous verrou pessimiste. PostgreSQL étant installé par nous (ADR-18), ajouter la seconde barrière en base :
- migration **V11** : `CREATE EXTENSION IF NOT EXISTS btree_gist` puis contrainte `EXCLUDE USING gist` sur `rate` : même `agency_id`, même `product_id`, même `basis`, périodes `daterange(valid_from, valid_to, '[]')` qui se recouvrent (`&&`), **seulement pour les tarifs non archivés** (`WHERE (archived_at IS NULL)`) ; vérifier que la règle applicative actuelle ignore bien les tarifs archivés, et aligner la contrainte sur elle ;
- `btree_gist` est une extension « de confiance » depuis PostgreSQL 13 : le propriétaire de la base peut la créer sans être super-utilisateur. **Vérifier** que la migration passe avec le compte `agencysuite_owner` de la pile de recette (pas seulement en local et dans Testcontainers) ; sinon, s'arrêter et expliquer ;
- avant la contrainte, la migration doit échouer clairement si des chevauchements existent déjà (cas impossible si la règle applicative a toujours tenu ; ne rien corriger silencieusement) ;
- une violation de la contrainte (course entre deux transactions qui aurait échappé au verrou) doit donner la même réponse que la règle applicative : **409 `rate-overlap`**, jamais 500. Test : insertion directe en SQL d'un tarif qui chevauche → refusée ; tests d'API existants inchangés.
- Mettre à jour `04-modele-de-donnees.md` n'est pas à faire ici (c'est le chat projet qui le fait) : le signaler dans le compte rendu.

### 2.3 Frontend : code inutile et mise en forme

- Supprimer `core/api/platform-api.ts` et ses types s'ils ne sont plus utilisés nulle part (vérifier). L'endpoint backend `GET /api/v1/platform/info` **reste** (hors périmètre).
- `prettier --write` sur les quatre fichiers signalés : `src/index.html`, `src/main.ts`, `auth.service.spec.ts`, `app-config.spec.ts`. Mise en forme seulement.

### 2.4 Clés de traduction communes

Regrouper sous `common.*` les clés génériques rangées sous `crm.*` et les messages de montant en double (`crm.requests.errors.amount*`, `suppliers.rates.errors.amount*`). Mettre à jour toutes les utilisations, garder la parité FR/AR/EN, **ne changer aucun texte affiché**. Lister les clés déplacées (ancienne → nouvelle) dans le compte rendu.

### 2.5 Vérifier `/swagger-ui.html`

Seul `/v3/api-docs` est testé. Lancer le backend local, ouvrir `/swagger-ui.html` et vérifier qu'il s'affiche et liste les endpoints (capture dans `revue/etape6-lot0/`). Rappel : en recette, springdoc est désactivé et non routé par Caddy (lot 2).

### 2.6 Procédure de mise à jour de Keycloak (README de recette)

Ajouter à `deploy/recette/README.md` une section « Mettre à jour Keycloak » :
- lire les notes de version et de migration de la version visée ;
- sauvegarder la base `keycloak` **avant** (commande `pg_dump` dans le conteneur, fichier hors du dépôt, droits restreints) ;
- changer la version dans `deploy/keycloak/Dockerfile`, laisser la CI publier l'image (`keycloak-image.yml`), puis tirer l'étiquette `sha-…` et redémarrer ;
- vérifier connexion, invitation et console ;
- **supprimer la sauvegarde** une fois la mise à jour validée : elle contient des secrets (hachages de mots de passe, secrets de clients) ;
- retour arrière : restaurer la sauvegarde et revenir à l'étiquette précédente.

Les commandes doivent être testées sur la pile de recette locale (par exemple avec une montée de version fictive vers la même version, ou en vérifiant au moins `pg_dump` et la restauration).

### 2.7 Mettre à jour `CLAUDE.md`

Ajouter les conventions apparues depuis sa dernière mise à jour (26/11), en restant court et en renvoyant aux documents :
- **interface** : couleurs uniquement par les jetons de `styles/_tokens.scss` (test qui l'impose), propriétés logiques seulement (pas de `left`/`right`), contraste vérifié par `design-tokens.spec.ts`, aucun faux bouton ni fausse donnée, composants partagés dans `styles/_components.scss`, modules non construits via `BUILT_MODULE_CODES` ;
- **erreurs de saisie** : par champ, sans renvoyer la valeur (ADR-40), `ResponseEcho` dans les tests ;
- **montants** en chaîne (`MoneyJson`, `core/money`), jamais de nombre à virgule ;
- **déploiement** : `deploy/recette/` (secrets seulement dans `.env` ignoré, jamais de `ports:` sur le backend, versions d'images figées, jamais `latest`), workflows écrits dans `workflows-a-deplacer/` ;
- **données de test** : fictives uniquement (`@example.test`), jamais d'usurpation de compte ni d'utilisation d'un identifiant d'administration sans accord explicite ; captures avec un compte fictif fourni par le développeur, mot de passe jamais écrit dans un fichier ;
- **commits** : sans ligne d'attribution, jamais sans accord ; ne pas commiter `revue/`.

Garder la structure actuelle du fichier ; signaler toute consigne existante devenue fausse.

## 3. Hors périmètre

Pas de nouvelle fonction, pas de génération du client TypeScript depuis l'OpenAPI (prévue avant l'étape 9), pas de `firstName` dans `/me`, pas de déconnexion après inactivité (avant la production), pas de modification des workflows.

## 4. Contrôles avant le compte rendu

- Backend : `.\mvnw.cmd verify` vert (nombre de tests avant/après), `ModularityTests` vert, migration V11 appliquée sur une base locale existante **et** sur une base neuve.
- V11 sur la pile de recette locale avec `agencysuite_owner` (point 2.2).
- Frontend : `npx ng test --watch=false` vert (avant/après), `npm run build` sans avertissement, `prettier --check` vert sur **tout** `src/`.
- Swagger : capture.
- Procédure Keycloak : commandes testées, sortie résumée sans aucun secret.

## 5. Compte rendu

`revue/etape6-lot0-compte-rendu.md` et `revue/etape6-lot0.diff` (backend, frontend, deploy, `CLAUDE.md`).

Commits proposés (sans ligne d'attribution) :
- `feat(supplier): add default currency to supplier reference` ;
- `feat(db): exclusion constraint against overlapping rates (btree_gist)` ;
- `refactor(frontend): shared translation keys, remove unused platform API, format` ;
- `docs: Keycloak upgrade procedure and updated CLAUDE.md conventions`.
