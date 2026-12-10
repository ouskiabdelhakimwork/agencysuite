-- Etape 6, lot 1b : file de taches dans PostgreSQL (shared.tasks, ADR-10).
--
-- Une tache est un travail differe (par exemple analyser un fichier) rattache a UNE agence : agency_id est
-- obligatoire. Elle est enregistree dans la transaction de la donnee qui la declenche (tout ou rien).
-- Charge utile : identifiants et codes seulement, jamais de nom, d'e-mail, de numero ni de nom de fichier.
-- last_error_code : un code court, JAMAIS un message d'exception (il peut contenir une donnee personnelle).
CREATE TABLE background_task (
    id              UUID         PRIMARY KEY,
    agency_id       UUID         NOT NULL REFERENCES agency (id),
    type            VARCHAR(50)  NOT NULL CHECK (type ~ '^[A-Z][A-Z0-9_]*$'),
    payload         JSONB        NOT NULL DEFAULT '{}',
    status          VARCHAR(20)  NOT NULL CHECK (status IN ('PENDING', 'RUNNING', 'DONE', 'FAILED')),
    attempts        INTEGER      NOT NULL DEFAULT 0 CHECK (attempts >= 0),
    max_attempts    INTEGER      NOT NULL CHECK (max_attempts > 0),
    run_after       TIMESTAMPTZ  NOT NULL,
    locked_until    TIMESTAMPTZ,
    locked_by       VARCHAR(64),
    last_error_code VARCHAR(100),
    finished_at     TIMESTAMPTZ,
    created_at      TIMESTAMPTZ  NOT NULL,
    updated_at      TIMESTAMPTZ  NOT NULL,
    version         BIGINT       NOT NULL,
    -- Un bail (locked_until) existe si et seulement si la tache est en cours
    CONSTRAINT ck_background_task_lease CHECK ((status = 'RUNNING') = (locked_until IS NOT NULL)),
    -- Une date de fin existe si et seulement si la tache est terminee (reussie ou definitivement en echec)
    CONSTRAINT ck_background_task_finished CHECK ((status IN ('DONE', 'FAILED')) = (finished_at IS NOT NULL))
);

-- Prise en charge : taches pretes (status, run_after) ; baux expires des taches en cours ; purge des taches faites
CREATE INDEX ix_background_task_ready ON background_task (status, run_after);
CREATE INDEX ix_background_task_lease ON background_task (locked_until) WHERE status = 'RUNNING';
CREATE INDEX ix_background_task_done ON background_task (finished_at) WHERE status = 'DONE';
CREATE INDEX ix_background_task_agency ON background_task (agency_id);

ALTER TABLE background_task ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON background_task
    USING (app_platform_access() OR agency_id = app_current_agency())
    WITH CHECK (app_platform_access() OR agency_id = app_current_agency());

-- ---------------------------------------------------------------------------------------------------------------
-- Prise en charge des taches de TOUTES les agences : deux fonctions a contrat etroit, SANS perimetre plateforme.
--
-- L'executeur doit voir les taches de toutes les agences pour les prendre en charge. Au lieu d'ouvrir le perimetre
-- plateforme (qui donne lecture ET ecriture sur toutes les tables de toutes les agences) depuis un planificateur,
-- seules ces deux fonctions traversent les agences. Elles sont SECURITY DEFINER : elles s'executent avec les droits
-- de leur proprietaire (le compte qui joue les migrations, proprietaire de la table, que la RLS ne vise pas : V3
-- ENABLE sans FORCE), alors que l'application garde le role agencysuite_app, soumis a la RLS, pour tout le reste.
-- Contrat : une seule table, un seul UPDATE (ou un seul DELETE), aucune lecture des autres colonnes que les quatre
-- rendues (la charge utile n'est PAS rendue : le gestionnaire la relit dans le perimetre de l'agence de la tache).
-- search_path fige (pas de detournement par un objet du meme nom dans un autre schema) ; EXECUTE retire a PUBLIC et
-- accorde au seul role applicatif.
--
-- Parametres BORNES ET VERIFIES DANS LA FONCTION (pas seulement par l'application) : ces fonctions traversent les
-- agences, donc un appelant qui detournerait le role applicatif ne doit pas pouvoir s'en servir pour tout prendre
-- d'un coup, poser un bail de plusieurs annees ou jouer avec l'horloge. Un parametre hors borne leve l'erreur 22023
-- (invalid_parameter_value) AVANT toute ecriture :
--   claim : p_limit de 1 a 100 ; bail (p_lease_until - p_now) de 1 seconde a 1 heure ; p_now a moins de 5 minutes
--           de l'horloge de la base ; p_now, p_lease_until, p_limit et p_worker (non vide) obligatoires ;
--   purge : p_before au plus tard now() - 1 jour (on ne purge jamais ce qui date d'hier ou d'aujourd'hui).
-- ---------------------------------------------------------------------------------------------------------------

-- Prend jusqu'a p_limit taches pretes (PENDING dont run_after est passe, ou RUNNING dont le bail a expire) et les
-- passe en RUNNING sous bail p_lease_until pour p_worker. FOR UPDATE SKIP LOCKED : deux executeurs en parallele ne
-- prennent jamais la meme tache. Une tache RUNNING a bail expire est une tentative perdue (instance morte) : elle
-- compte (attempts + 1) ; si c'etait la derniere, elle passe en FAILED (code LEASE_EXPIRED) au lieu d'etre rejouee
-- indefiniment (tache "empoisonnee" qui ferait tomber l'instance a chaque fois).
CREATE FUNCTION claim_background_tasks(p_now TIMESTAMPTZ, p_lease_until TIMESTAMPTZ, p_worker VARCHAR, p_limit INTEGER)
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
    WITH exhausted AS (
        UPDATE background_task t
           SET status = 'FAILED', attempts = t.attempts + 1, last_error_code = 'LEASE_EXPIRED', finished_at = p_now,
               locked_until = NULL, locked_by = NULL, updated_at = p_now, version = t.version + 1
         WHERE t.id IN (SELECT b.id FROM background_task b
                         WHERE b.status = 'RUNNING' AND b.locked_until < p_now AND b.attempts + 1 >= b.max_attempts
                         FOR UPDATE SKIP LOCKED)
        RETURNING t.id
    ), claimed AS (
        UPDATE background_task t
           SET attempts = t.attempts + CASE WHEN t.status = 'RUNNING' THEN 1 ELSE 0 END,
               status = 'RUNNING', locked_until = p_lease_until, locked_by = p_worker, updated_at = p_now,
               version = t.version + 1
         WHERE t.id IN (SELECT b.id FROM background_task b
                         WHERE (b.status = 'PENDING' AND b.run_after <= p_now)
                            OR (b.status = 'RUNNING' AND b.locked_until < p_now AND b.attempts + 1 < b.max_attempts)
                         ORDER BY b.run_after, b.id
                         LIMIT p_limit
                         FOR UPDATE SKIP LOCKED)
        RETURNING t.id, t.agency_id, t.type, t.attempts
    )
    SELECT claimed.id, claimed.agency_id, claimed.type, claimed.attempts FROM claimed;
END
$$;

-- Supprime les taches DONE terminees avant p_before (toutes agences) ; rend leur nombre. Les FAILED ne sont jamais
-- purgees (a surveiller). p_before au plus tard now() - 1 jour, sinon erreur 22023.
CREATE FUNCTION purge_background_tasks(p_before TIMESTAMPTZ)
    RETURNS INTEGER
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = public, pg_temp
AS $$
DECLARE
    v_deleted INTEGER;
BEGIN
    IF p_before IS NULL OR p_before > now() - INTERVAL '1 day' THEN
        RAISE EXCEPTION 'purge_background_tasks: p_before is required and must not be later than now() minus 1 day'
            USING ERRCODE = '22023';
    END IF;

    DELETE FROM background_task WHERE status = 'DONE' AND finished_at < p_before;
    GET DIAGNOSTICS v_deleted = ROW_COUNT;
    RETURN v_deleted;
END
$$;

REVOKE ALL ON FUNCTION claim_background_tasks(TIMESTAMPTZ, TIMESTAMPTZ, VARCHAR, INTEGER) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION claim_background_tasks(TIMESTAMPTZ, TIMESTAMPTZ, VARCHAR, INTEGER) TO agencysuite_app;
REVOKE ALL ON FUNCTION purge_background_tasks(TIMESTAMPTZ) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION purge_background_tasks(TIMESTAMPTZ) TO agencysuite_app;

-- V3 donne par defaut SELECT, INSERT, UPDATE, DELETE sur les nouvelles tables. Plus aucun code applicatif ne
-- supprime une tache directement : la purge passe par la fonction ci-dessus.
REVOKE DELETE ON background_task FROM agencysuite_app;
