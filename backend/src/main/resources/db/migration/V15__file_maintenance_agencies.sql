-- Etape 6, lot 2b : maintenance periodique des fichiers de TOUTES les agences (module files).
--
-- La maintenance (envois interrompus, analyses perdues, purge de la corbeille) traite chaque agence DANS SON PROPRE
-- perimetre, avec Hibernate et la Row Level Security. Il lui manque une seule chose : savoir QUELLES agences ont du
-- travail, ce qu'aucun perimetre d'agence ne permet. Au lieu d'ouvrir le perimetre plateforme (lecture et ecriture sur
-- toutes les tables de toutes les agences) depuis un planificateur, cette fonction, sur le modele de V13, est le seul
-- passage : elle ne MODIFIE RIEN et ne rend QUE des identifiants d'agences (jamais un nom, un fichier, un compteur).
--
-- SECURITY DEFINER : elle s'execute avec les droits de son proprietaire (le compte qui joue les migrations,
-- proprietaire des tables, que la RLS ne vise pas : V3 ENABLE sans FORCE), alors que l'application garde le role
-- agencysuite_app, soumis a la RLS, pour tout le reste. search_path fige (pas de detournement par un objet du meme nom
-- dans un autre schema) ; EXECUTE retire a PUBLIC et accorde au seul role applicatif.
--
-- Parametres BORNES ET VERIFIES DANS LA FONCTION (pas seulement par l'application) : un appelant qui detournerait le
-- role applicatif ne doit pas pouvoir s'en servir pour sonder les agences au-dela de ce que la maintenance regarde. Un
-- parametre absent ou hors borne leve l'erreur 22023 (invalid_parameter_value) AVANT toute lecture :
--   p_now                  a moins de 5 minutes de l'horloge de la base ;
--   p_limit                de 1 a 100 agences rendues ;
--   p_uploading_before     envois (UPLOADING) crees avant cet instant : de 10 minutes a 7 jours avant p_now ;
--   p_scan_pending_before  fichiers en attente d'analyse (PENDING) non modifies depuis cet instant : de 1 heure a
--                          30 jours avant p_now ;
--   p_trashed_before       fichiers supprimes (corbeille) avant cet instant : de 1 jour a 366 jours avant p_now (on ne
--                          purge jamais ce qui a ete supprime aujourd'hui ou hier).

CREATE FUNCTION agencies_with_file_maintenance(p_now TIMESTAMPTZ, p_uploading_before TIMESTAMPTZ,
                                               p_scan_pending_before TIMESTAMPTZ, p_trashed_before TIMESTAMPTZ,
                                               p_limit INTEGER)
    RETURNS TABLE (work_agency_id UUID)
    LANGUAGE plpgsql
    SECURITY DEFINER
    SET search_path = public, pg_temp
AS $$
BEGIN
    IF p_now IS NULL OR p_uploading_before IS NULL OR p_scan_pending_before IS NULL OR p_trashed_before IS NULL
       OR p_limit IS NULL THEN
        RAISE EXCEPTION 'agencies_with_file_maintenance: all parameters are required' USING ERRCODE = '22023';
    END IF;
    IF p_limit < 1 OR p_limit > 100 THEN
        RAISE EXCEPTION 'agencies_with_file_maintenance: p_limit must be between 1 and 100' USING ERRCODE = '22023';
    END IF;
    IF p_now < now() - INTERVAL '5 minutes' OR p_now > now() + INTERVAL '5 minutes' THEN
        RAISE EXCEPTION 'agencies_with_file_maintenance: p_now must be within 5 minutes of the database clock'
            USING ERRCODE = '22023';
    END IF;
    IF p_uploading_before > p_now - INTERVAL '10 minutes' OR p_uploading_before < p_now - INTERVAL '7 days' THEN
        RAISE EXCEPTION 'agencies_with_file_maintenance: p_uploading_before must be between 7 days and 10 minutes before p_now'
            USING ERRCODE = '22023';
    END IF;
    IF p_scan_pending_before > p_now - INTERVAL '1 hour' OR p_scan_pending_before < p_now - INTERVAL '30 days' THEN
        RAISE EXCEPTION 'agencies_with_file_maintenance: p_scan_pending_before must be between 30 days and 1 hour before p_now'
            USING ERRCODE = '22023';
    END IF;
    IF p_trashed_before > p_now - INTERVAL '1 day' OR p_trashed_before < p_now - INTERVAL '366 days' THEN
        RAISE EXCEPTION 'agencies_with_file_maintenance: p_trashed_before must be between 366 days and 1 day before p_now'
            USING ERRCODE = '22023';
    END IF;

    -- Ordre aleatoire : si plus de p_limit agences ont du travail, aucune n'est affamee par les autres d'un passage
    -- a l'autre. Chaque agence traitee sort de la liste (son travail est fait) ou y reste (a reessayer au passage suivant).
    RETURN QUERY
    SELECT w.agency_id
      FROM (SELECT f.agency_id FROM stored_file f
             WHERE f.status = 'UPLOADING' AND f.created_at < p_uploading_before
            UNION
            SELECT f.agency_id FROM stored_file f
             WHERE f.status = 'PENDING' AND f.deleted_at IS NULL AND f.updated_at < p_scan_pending_before
            UNION
            SELECT f.agency_id FROM stored_file f
             WHERE f.deleted_at IS NOT NULL AND f.deleted_at < p_trashed_before) w
     ORDER BY random()
     LIMIT p_limit;
END
$$;

REVOKE ALL ON FUNCTION agencies_with_file_maintenance(TIMESTAMPTZ, TIMESTAMPTZ, TIMESTAMPTZ, TIMESTAMPTZ, INTEGER)
    FROM PUBLIC;
GRANT EXECUTE ON FUNCTION agencies_with_file_maintenance(TIMESTAMPTZ, TIMESTAMPTZ, TIMESTAMPTZ, TIMESTAMPTZ, INTEGER)
    TO agencysuite_app;

-- Les fichiers en attente d'analyse sont une petite partie transitoire de la table : un index partiel evite de
-- parcourir toute la table a chaque passage de la maintenance (ix_stored_file_uploading et ix_stored_file_deleted,
-- crees par V14, couvrent les deux autres travaux).
CREATE INDEX ix_stored_file_pending ON stored_file (updated_at) WHERE status = 'PENDING' AND deleted_at IS NULL;
