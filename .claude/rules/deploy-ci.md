---
paths:
  - "deploy/**"
  - "workflows-a-deplacer/**"
  - ".github/**"
  - "**/Dockerfile*"
  - "**/*.ps1"
  - "**/*.sh"
---

# Environnement local, déploiement et CI

- **Environnement local** : ports publiés sur `127.0.0.1` uniquement ; images Docker à version figée ; mots de passe de développement jamais réutilisés ailleurs ; Keycloak modifié par `kcadm` sans réimport (un réimport efface les Organizations et utilisateurs d'essai), et le fichier de realm mis à jour en parallèle pour les nouvelles installations.
- **Secrets** : variables d'environnement, coffre de secrets ou secrets GitHub pour la CI ; jamais dans le dépôt. En local, `deploy/.env` (ignoré par Git) à partir de `deploy/.env.example`, où les secrets sont **vides**. Les fichiers de realm Keycloak ne contiennent ni secret de client ni utilisateur.
- **Encodage** : scripts PowerShell sans caractères accentués (compatibilité Windows PowerShell 5.1) ; scripts shell en fins de ligne LF.
- **CI GitHub Actions** : un workflow par application, sur les pull requests et sur `main`, filtré par dossier (`paths`) ; `backend.yml` : JDK 25 Temurin → `./mvnw -B verify` → rapports en cas d'échec, diagrammes des modules en artefact ; `frontend.yml` : Node 24 → `npm ci` → `npm run build` → `ng test --watch=false`. Permissions minimales (`permissions: contents: read` par défaut).
- **Fichiers de `.github/`** : créés ou modifiés par un développeur ; les outils distants n'y écrivent pas. Le fichier proposé est déposé dans `workflows-a-deplacer/`, relu, puis déplacé par un développeur.
- **Git** : identité propre au projet (configuration locale `user.name`, `user.email` en adresse noreply GitHub du compte `ouskiabdelhakimwork`), jamais l'identité professionnelle ; `main` protégée, fusion par pull request avec revue et CI verte.
- **Recette** : pile `deploy/recette/` (Caddy seul exposé), images privées GHCR étiquetées `sha-…`, jamais `latest` ; Trivy bloque une faille critique corrigeable ; données fictives uniquement.
- Version sémantique des livraisons, notes de version générées à partir des commits.
