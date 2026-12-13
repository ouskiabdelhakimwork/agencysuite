# Correctif V16 — la prise en charge des tâches ne dépasse jamais la limite

Date : 11 décembre 2026. Origine : compte rendu du lot 2b, § 9. `TaskRunnerTest#atMostConcurrencyTasksRunAtTheSameTimeAndTheNextOnesWaitForAFreeSlot` a échoué une fois : `claim_background_tasks` (V13) a rendu **5** tâches pour `p_limit = 2`.

Pourquoi c'est un défaut : l'exécuteur prend plus de tâches qu'il n'a de places. Les tâches en trop attendent sous bail ; si le bail expire avant leur tour, la tentative est comptée perdue (`LEASE_EXPIRED`). Cela peut aller jusqu'à `FAILED`, donc jusqu'à `SCAN_FAILED` pour un fichier.

Règles habituelles : outil d'édition seulement ; V13 publiée n'est **pas** modifiée ; pas de commit sans mon accord.

## 1. Établir la cause avant de corriger

Hypothèse du lot 2b, **non vérifiée** : dans V13, `UPDATE … WHERE t.id IN (SELECT … ORDER BY … LIMIT p_limit FOR UPDATE SKIP LOCKED)` laisse PostgreSQL réévaluer la sous-requête, si bien que `LIMIT` ne borne plus le nombre de lignes modifiées.

1. **Reproduire de façon fiable** : par exemple, plusieurs appels concurrents à la fonction sur une table de quelques centaines de tâches prêtes, en répétant jusqu'à obtenir plus de `p_limit` lignes. Noter la fréquence obtenue.
2. **Expliquer** avec `EXPLAIN` (ou `EXPLAIN ANALYZE` sur une base jetable) le plan de l'`UPDATE` de V13.
3. **Citer la source** : documentation PostgreSQL 18 (`SELECT`, clause de verrouillage, ou `WITH`) ou discussion officielle, si elle décrit ce comportement. Si tu ne trouves pas de source, dis-le.

Si la cause est autre (par exemple le CTE `exhausted` qui s'ajoute au résultat, ou le code Java qui appelle deux fois), **arrête-toi et explique** avant de corriger.

## 2. Correction (migration V16)

- `CREATE OR REPLACE FUNCTION claim_background_tasks(...)`, **même signature, mêmes bornes vérifiées, même contrat** (quatre colonnes, `SECURITY DEFINER`, `search_path` figé).
- Sélection des tâches **calculée une seule fois** : par exemple un `WITH picked AS MATERIALIZED (SELECT id … ORDER BY … LIMIT p_limit FOR UPDATE SKIP LOCKED)`, puis `UPDATE … FROM picked WHERE t.id = picked.id`. Même traitement pour le CTE des tâches épuisées (`exhausted`), même sans `LIMIT`, par cohérence.
- Le nombre de lignes rendues **ne dépasse jamais `p_limit`**, y compris en comptant les tâches mises en échec (`LEASE_EXPIRED`) si elles sont traitées dans le même appel : préciser.
- Réaffirmer explicitement `REVOKE ALL … FROM PUBLIC` et `GRANT EXECUTE … TO agencysuite_app` (sans compter sur la conservation des droits par `CREATE OR REPLACE`).
- Migration jouée par le propriétaire (`agencysuite_owner` en recette) : à vérifier.

## 3. Défense dans l'exécuteur

`TaskRunner` ne doit **jamais** lancer plus de `concurrency` tâches à la fois, même si la base en rend trop :
- si la prise en charge rend plus que demandé, journaliser un avertissement (nombres seulement) ;
- **proposer** ce qu'il faut faire des tâches en trop (les exécuter plus tard dans le même passage, ou les rendre). N'implémenter qu'une solution simple et sans nouvelle exception au multi-tenant, sinon l'écrire dans le compte rendu.

## 4. Autres requêtes du même genre

Relire toutes les requêtes qui combinent `LIMIT` et `FOR UPDATE SKIP LOCKED` : V13 (`purge_background_tasks`), V15, la maintenance des fichiers (`FileMaintenance`) et les requêtes natives ou JPQL. Pour chacune, dire si le même défaut est possible, et corriger dans ce lot seulement si c'est le même schéma (`UPDATE/DELETE … WHERE id IN (SELECT … LIMIT … SKIP LOCKED)`).

## 5. Tests

- Test de **reproduction** de la section 1, rouge sur V13, vert sur V16, répété assez de fois pour être probant, sans rendre le build instable ni beaucoup plus long. Si la reproduction n'est pas déterministe, le dire et donner le taux d'échec mesuré sur V13.
- Bornes de V16 : les tests de V13 restent valables (rejouer `BackgroundTaskIsolationTest`, `TaskRunnerTest`, `TaskQueueTest`).
- Exécuteur : une prise en charge qui rend trop de tâches ne dépasse pas `concurrency` (faux `TaskClaimer`).
- `TaskRunnerTest#atMostConcurrency…` répété (par exemple 50 fois) sans échec.

## 6. Contrôles et compte rendu

- `.\mvnw.cmd verify` (pile Docker fermée par moi) ; si la mémoire manque, rejouer `shared.tasks`, `files` et les classes modifiées, et le dire.
- V16 jouée par `agencysuite_owner` sur une base jetable ; droits de la fonction vérifiés.
- `revue/fix-v16-claim-limit-compte-rendu.md` et `.diff`, avec la cause établie, la source, la fréquence de reproduction avant et après.

Commit proposé, sans ligne d'attribution : `fix(shared): claim_background_tasks never returns more than p_limit (V16)`.
