---
name: compte-rendu-lot
description: "Écrit le compte rendu et le diff de revue d'un lot d'AgencySuite dans revue/ (revue/<lot>-compte-rendu.md et revue/<lot>.diff). À utiliser à la fin de chaque lot, avant la revue dans le chat projet."
---

# Compte rendu de lot

1. Diff de revue, en UTF-8, pour chaque dossier touché :
   - `git add -N <dossier>` (pour inclure les nouveaux fichiers), puis
   - `git diff -- <dossier> > revue/<lot>.diff`.
   La revue se fait sur ces fichiers, pas sur un copier-coller du terminal.
2. Écris `revue/<lot>-compte-rendu.md`, en français :
   - **Fait** : ce qui a été livré, par user story (`US-…`) ;
   - **Fichiers** : créés et modifiés, groupés par module ;
   - **Migrations** : numéros, tables, RLS ;
   - **Tests** : nombre de tests backend et frontend, verdict ; tests ajoutés ;
   - **Écarts au plan** et pourquoi ;
   - **Hors périmètre** : bugs trouvés hors du lot (à corriger dans un commit séparé) ;
   - **Contrôles manuels** : liste à cocher pour le développeur (parcours FR et AR, droits, isolation…) ;
   - **Questions** pour le chat projet.
3. Ne commite pas : le commit se fait après la revue, avec l'accord du développeur, en Conventional Commits avec la story et **sans ligne d'attribution**.
