-- Correctif de V13 : claim_background_tasks ne rend JAMAIS plus de p_limit taches.
--
-- Defaut de V13 : la fonction faisait  UPDATE ... WHERE t.id IN (SELECT ... ORDER BY ... LIMIT p_limit FOR UPDATE
-- SKIP LOCKED). PostgreSQL est libre d'executer cette sous-requete PLUSIEURS FOIS (une fois par ligne de la table cible
-- dans un "Nested Loop Semi Join", choix du planificateur : typiquement quand les statistiques annoncent une table
-- presque vide, donc une file vide qui recoit soudain quelques taches). A chaque nouvelle execution, LockRows saute
-- les lignes que la commande en cours a deja modifiees (TM_SelfModified, protection contre le "probleme d'Halloween")
-- et passe aux suivantes : la LIMIT s'applique a chaque execution, pas au total. Resultat constate : 5 taches rendues
-- pour p_limit = 2. Les taches en trop restent sous bail sans etre executees ; si le bail expire avant leur tour, la
-- tentative est comptee perdue (LEASE_EXPIRED), jusqu'a FAILED.
--
-- Correction : la selection est CALCULEE UNE SEULE FOIS, dans un CTE explicitement MATERIALIZED (evalue une fois par
-- execution de la requete, quel que soit le plan), puis l'UPDATE joint ce resultat deja fige (UPDATE ... FROM picked).
-- Meme traitement pour les taches epuisees (sans LIMIT, mais par coherence : un seul schema dans la fonction).
-- La selection verrouille les lignes (FOR UPDATE SKIP LOCKED) dans le CTE lui-meme : un verrou ne s'applique pas a un
-- CTE depuis la requete principale, il doit etre dans le CTE.
--
-- Contrat INCHANGE : meme signature, memes bornes verifiees (erreur 22023 avant toute ecriture), quatre colonnes
-- rendues, SECURITY DEFINER, search_path fige. Les lignes rendues sont exclusivement celles du CTE "claimed" : au plus
-- p_limit. Les taches epuisees (LEASE_EXPIRED, passees en FAILED dans le meme appel) ne sont PAS rendues et ne comptent
-- donc pas dans p_limit ; leur nombre n'est pas borne par p_limit (comme en V13).
-- V13 (publiee) n'est pas modifiee : cette migration remplace la fonction.

CREATE OR REPLACE FUNCTION claim_background_tasks(p_now TIMESTAMPTZ, p_lease_until TIMESTAMPTZ, p_worker VARCHAR, p_limit INTEGER)
    RETURNS TABLE (task_id UUID, task_agency_id UUID, task_type VARCHAR, task_attempts INTEGER)
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = public, pg_temp
AS $$
BEGIN
    IF p_now IS NULL OR p_lease_until IS NULL OR p_worker IS NULL OR p_worker = '' OR p_limit IS NULL THEN
        RAISE EXCEPTION 'claim_background_tasks: p_now, p_lease_until, p_worker and p_limit are required (p_worker not empty)'
            USING ERRCODE = '22023';
    END IF;
    IF p_limit < 1 OR p_limit > 100 THEN
        RAISE EXCEPTION 'claim_background_tasks: p_limit must be between 1 and 100' USING ERRCODE = '22023';
    END IF;
    IF p_now < now() - INTERVAL '5 minutes' OR p_now > now() + INTERVAL '5 minutes' THEN
        RAISE EXCEPTION 'claim_background_tasks: p_now must be within 5 minutes of the database clock'
            USING ERRCODE = '22023';
    END IF;
    IF p_lease_until - p_now < INTERVAL '1 second' OR p_lease_until - p_now > INTERVAL '1 hour' THEN
        RAISE EXCEPTION 'claim_background_tasks: the lease (p_lease_until - p_now) must be between 1 second and 1 hour'
            USING ERRCODE = '22023';
    END IF;

    RETURN QUERY
    WITH exhausted_ids AS MATERIALIZED (
        SELECT b.id FROM background_task b
         WHERE b.status = 'RUNNING' AND b.locked_until < p_now AND b.attempts + 1 >= b.max_attempts
         FOR UPDATE SKIP LOCKED
    ), exhausted AS (
        UPDATE background_task t
           SET status = 'FAILED', attempts = t.attempts + 1, last_error_code = 'LEASE_EXPIRED', finished_at = p_now,
               locked_until = NULL, locked_by = NULL, updated_at = p_now, version = t.version + 1
          FROM exhausted_ids e
         WHERE t.id = e.id
        RETURNING t.id
    ), picked AS MATERIALIZED (
        SELECT b.id FROM background_task b
         WHERE (b.status = 'PENDING' AND b.run_after <= p_now)
            OR (b.status = 'RUNNING' AND b.locked_until < p_now AND b.attempts + 1 < b.max_attempts)
         ORDER BY b.run_after, b.id
         LIMIT p_limit
         FOR UPDATE SKIP LOCKED
    ), claimed AS (
        UPDATE background_task t
           SET attempts = t.attempts + CASE WHEN t.status = 'RUNNING' THEN 1 ELSE 0 END,
               status = 'RUNNING', locked_until = p_lease_until, locked_by = p_worker, updated_at = p_now,
               version = t.version + 1
          FROM picked p
         WHERE t.id = p.id
        RETURNING t.id, t.agency_id, t.type, t.attempts
    )
    SELECT claimed.id, claimed.agency_id, claimed.type, claimed.attempts FROM claimed;
END
$$;

-- Droits reaffirmes explicitement (on ne compte pas sur la conservation par CREATE OR REPLACE)
REVOKE ALL ON FUNCTION claim_background_tasks(TIMESTAMPTZ, TIMESTAMPTZ, VARCHAR, INTEGER) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION claim_background_tasks(TIMESTAMPTZ, TIMESTAMPTZ, VARCHAR, INTEGER) TO agencysuite_app;
