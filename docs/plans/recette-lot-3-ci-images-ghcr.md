# Recette, lot 3 — Publication des images dans GitHub Container Registry par la CI

Date : 6 décembre 2026. Références : ADR-19 (images dans GitHub Container Registry), ADR-43 ; lots 1 et 2 de la recette.

## 1. Objectif

À chaque push sur `main`, et **seulement si les tests passent**, la CI construit et publie les images dans GitHub Container Registry (GHCR) :

- `ghcr.io/ouskiabdelhakimwork/agencysuite-backend`
- `ghcr.io/ouskiabdelhakimwork/agencysuite-frontend`
- `ghcr.io/ouskiabdelhakimwork/agencysuite-keycloak`

Le VPS (lot 4) n'aura plus rien à construire : il tirera une version précise de chaque image.

Hors périmètre : déploiement automatique sur le VPS (le déploiement reste manuel en recette), nettoyage des anciennes images, signature des images.

## 2. Règle de travail pour `.github/`

Comme pour les lots précédents qui touchaient la CI : **écrire les fichiers de workflow dans `workflows-a-deplacer/`** (à la racine du dépôt), avec exactement le contenu final. Le développeur les déplace lui-même dans `.github/workflows/`. Ne rien écrire dans `.github/`.

## 3. Où publier dans la CI

- **Backend** et **frontend** : ajouter à `backend.yml` et `frontend.yml` (copies complètes et modifiées dans `workflows-a-deplacer/`) un job `image` qui :
  - dépend du job de tests (`needs:`) : pas d'image si un test échoue ;
  - ne tourne que sur un **push sur `main`** (jamais sur une pull request : une pull request ne publie rien) ;
  - a ses propres permissions : `contents: read`, `packages: write`. Les autres jobs gardent `contents: read` seul.
- **Keycloak** : nouveau workflow `keycloak-image.yml`, déclenché par un push sur `main` qui touche `deploy/keycloak/**` (ou le workflow lui-même), plus `workflow_dispatch`.
- Ajouter `workflow_dispatch` aux deux workflows existants, pour pouvoir republier sans commit.
- Les filtres `paths` existants restent : un commit qui ne touche que `deploy/recette/` ne reconstruit aucune image.

## 4. Construction et étiquettes

- Actions Docker officielles : `docker/setup-buildx-action`, `docker/login-action` (connexion à `ghcr.io` avec `GITHUB_TOKEN`, aucun autre secret), `docker/metadata-action`, `docker/build-push-action`. **Versions vérifiées à la source** et figées ; préférer l'empreinte de commit (SHA) avec la version en commentaire pour ces actions tierces. Citer les versions dans le compte rendu.
- Contexte de build : `backend/`, `frontend/`, `deploy/keycloak/` ; Dockerfiles du lot 1 inchangés (sauf nécessité démontrée).
- Plateforme : `linux/amd64` seulement (le VPS est en x86).
- Argument `GIT_SHA` = `${{ github.sha }}` (étiquette `org.opencontainers.image.revision` déjà prévue au lot 1).
- Étiquettes d'image :
  - `sha-<7 premiers caractères>` : **immuable**, c'est celle qu'on met dans `IMAGE_TAG` sur le VPS ;
  - `main` : suit la dernière publication, pratique pour un essai, **jamais** utilisée dans le `.env` de la recette ;
  - **jamais `latest`**.
- Cache de build : `type=gha` (cache GitHub Actions), un scope par image.
- Étiquettes OCI de `metadata-action` (source, date, revision). Pas de secret dans les arguments de build.

## 5. Analyse des vulnérabilités

- Après la construction, analyser l'image avec **Trivy** (action officielle `aquasecurity/trivy-action`, version vérifiée et figée).
- **Bloquant** : vulnérabilité `CRITICAL` **pour laquelle un correctif existe** (`ignore-unfixed: true`). Dans ce cas, l'image n'est pas publiée : construire, analyser, puis pousser.
- Rapport complet (`HIGH` et `CRITICAL`) en tableau dans le journal du job, et en artefact téléchargeable (rétention 30 jours).
- Fichier `.trivyignore` seulement si une exception est justifiée, avec la raison et une date de réexamen en commentaire. Aucun au départ.
- Si l'image Keycloak officielle ou une image de base contient déjà une vulnérabilité bloquante, **s'arrêter et l'expliquer** dans le compte rendu au lieu de l'ignorer.

## 6. Visibilité des images

- Les images restent **privées** (dépôt privé : les paquets GHCR héritent de sa visibilité). Elles ne contiennent aucun secret, mais le code compilé du backend se décompile.
- Le VPS les tirera avec un jeton en **lecture seule** (`read:packages`), créé par le développeur au lot 4 et rangé hors dépôt. Vérifier dans la documentation GitHub actuelle quel type de jeton GHCR accepte pour la lecture (jeton classique ou jeton à granularité fine) et l'écrire dans le README de recette.
- Vérifier que le paquet est rattaché au dépôt (étiquette `org.opencontainers.image.source`), pour que `GITHUB_TOKEN` du dépôt ait le droit d'écrire au premier push.

## 7. Documentation

`deploy/recette/README.md`, nouvelle section « Images publiées » :
- où les voir (onglet Packages du dépôt) ;
- comment choisir `IMAGE_TAG` (étiquette `sha-…` du commit voulu, les trois images portant la même étiquette quand les trois ont été publiées par le même commit ; sinon, une étiquette par image : **le dire clairement** et proposer la solution la plus simple, par exemple des variables `BACKEND_TAG`, `FRONTEND_TAG`, `KEYCLOAK_TAG` dans `compose.yaml` et `.env.example`, chacune avec un défaut `${IMAGE_TAG}`) ;
- `docker login ghcr.io` avec le jeton en lecture seule, sans jamais l'écrire dans une commande enregistrée dans l'historique (`--password-stdin`) ;
- mise à jour de la recette : changer l'étiquette, `docker compose pull`, `docker compose up -d`.

## 8. Contrôles avant le compte rendu

Claude Code ne peut pas exécuter GitHub Actions localement :
- valider la syntaxe des workflows avec `actionlint` s'il est disponible (sinon, le dire) ;
- relire chaque déclencheur, condition (`if:`), `needs:` et permission ;
- vérifier que les jobs de tests existants sont **inchangés** (diff ligne à ligne) ;
- construire localement les trois images avec les mêmes arguments que la CI (sans pousser) ;
- lancer Trivy localement s'il est disponible, pour anticiper un blocage.

Les vrais contrôles se feront après le déplacement des fichiers (section 10).

## 9. Compte rendu

`revue/recette-lot-3-compte-rendu.md` et `revue/recette-lot-3.diff` (inclure `workflows-a-deplacer/`, `deploy/`). Préciser les versions des actions, le comportement attendu pour chaque cas (push `main` avec changement backend seul, frontend seul, Keycloak seul, pull request, `workflow_dispatch`), et le résultat de Trivy en local.

Commit proposé (sans ligne d'attribution), **après** le déplacement des workflows par le développeur :
- `ci: publish backend, frontend and Keycloak images to GHCR after tests`
  avec `.github/workflows/`, `deploy/recette/`, `docs/plans/recette-lot-2-compose-caddy-keycloak.md` et `docs/plans/recette-lot-3-ci-images-ghcr.md`. Supprimer ensuite `workflows-a-deplacer/`.

## 10. Contrôles du développeur après le push

1. Onglet Actions : `backend`, `frontend` et `keycloak-image` verts, jobs `image` exécutés après les tests.
2. Onglet Packages : trois images, étiquettes `sha-…` et `main`, aucune `latest`, visibilité privée.
3. Sur le poste : `docker login ghcr.io` avec un jeton en lecture seule, puis lancer la pile de recette avec `REGISTRY=ghcr.io/ouskiabdelhakimwork` et l'étiquette publiée : l'écran de connexion s'affiche.
4. Une pull request de test (ou une branche) ne publie aucune image.
