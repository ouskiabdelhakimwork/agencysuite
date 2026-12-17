---
name: plan-lot
description: "Implémente un lot d'AgencySuite à partir de son plan docs/plans/etape-<n>-lot-<m>-<sujet>.md, dans les limites du plan. À utiliser au début de chaque lot remis par le chat projet."
---

# Implémenter un lot

1. Lis le plan du lot (`docs/plans/etape-<n>-lot-<m>-<sujet>.md`) en entier : c'est le seul document à lire en entier.
2. Pour les règles et décisions qu'il cite (US, RG, ADR, modèle de données), demande les passages à l'agent `spec-reader` au lieu d'ouvrir les gros documents.
3. Demande à l'agent `Explore` où se trouve le code existant touché par le lot.
4. Avant tout appel à une API externe (Spring, Keycloak, Angular, bibliothèque), vérifie la documentation à jour (Context7) au lieu de supposer.
5. Si le plan ne tient pas (contradiction, information manquante, droit large nécessaire) : arrête-toi et explique, ne contourne pas.
6. Implémente par petites étapes ; après chacune, tests ciblés par l'agent `test-runner`.
7. Fin du lot : `verify` complet une seule fois (agent `test-runner`), relecture par l'agent `reviewer`, puis skill `/compte-rendu-lot`. Pas de commit sans l'accord du développeur.
