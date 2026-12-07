-- Etape 6, lot 0 : seconde barriere contre le chevauchement des tarifs d'achat (ADR-41).
--
-- Regle (RateBook, sous verrou pessimiste de la prestation) : pour une meme prestation et une meme
-- base, deux tarifs NON ARCHIVES n'ont jamais de jour commun, dates incluses. Un tarif archive est
-- ignore (sa restauration est controlee comme une creation). La contrainte ci-dessous dit la meme
-- chose en base, au cas ou une ecriture echapperait au verrou.
--
-- btree_gist : extension "de confiance" depuis PostgreSQL 13 (visible dans pg_available_extensions,
-- colonne trusted) ; le proprietaire de la base, meme sans etre super-utilisateur, peut la creer.
-- Verifie avec le compte agencysuite_owner de la pile de recette (voir deploy/recette/README.md).
-- Elle est necessaire pour comparer des identifiants (uuid) et du texte avec "=" dans un index GiST.
CREATE EXTENSION IF NOT EXISTS btree_gist;

-- Rien n'est corrige en silence : si des tarifs non archives se chevauchent deja (impossible tant que
-- la regle applicative a tenu), la migration s'arrete ici et dit lesquels.
-- Flyway ouvre cette migration avec le compte proprietaire des tables, qui n'est pas soumis a la
-- Row Level Security (V3 : ENABLE sans FORCE) : la requete voit toutes les agences.
DO $$
DECLARE
    pairs      integer;
    first_pair text;
BEGIN
    SELECT count(*), min(a.id::text || ' et ' || b.id::text)
      INTO pairs, first_pair
      FROM rate a
      JOIN rate b ON a.id < b.id
                 AND a.agency_id = b.agency_id
                 AND a.product_id = b.product_id
                 AND a.basis = b.basis
                 AND daterange(a.valid_from, a.valid_to, '[]') && daterange(b.valid_from, b.valid_to, '[]')
     WHERE a.archived_at IS NULL
       AND b.archived_at IS NULL;
    IF pairs > 0 THEN
        RAISE EXCEPTION 'V11 refusee : % paire(s) de tarifs non archives se chevauchent deja (premiere paire : %). Archiver l''un des deux ou corriger sa periode, puis relancer la migration.',
            pairs, first_pair;
    END IF;
END
$$;

-- agency_id est redondant avec product_id (cle composee de V9) mais figure dans la cle d'exclusion
-- comme dans les autres controles d'isolation. Periode : daterange fermee aux deux bouts ('[]'),
-- comme "valid_from <= to AND valid_to >= from" du controle applicatif.
ALTER TABLE rate
    ADD CONSTRAINT ex_rate_no_overlap
    EXCLUDE USING gist (
        agency_id WITH =,
        product_id WITH =,
        basis WITH =,
        daterange(valid_from, valid_to, '[]') WITH &&
    )
    WHERE (archived_at IS NULL);
