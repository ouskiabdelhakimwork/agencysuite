-- Etape 7, lot 7b2 : import des fournisseurs. Seules les listes de types de fiche changent ; tables, RLS et droits
-- restent ceux de la V18.

ALTER TABLE import_job DROP CONSTRAINT ck_import_job_entity_type;
ALTER TABLE import_job ADD CONSTRAINT ck_import_job_entity_type
    CHECK (entity_type IN ('CUSTOMER', 'TRAVELER', 'SUPPLIER'));

ALTER TABLE import_mapping DROP CONSTRAINT ck_import_mapping_entity_type;
ALTER TABLE import_mapping ADD CONSTRAINT ck_import_mapping_entity_type
    CHECK (entity_type IN ('CUSTOMER', 'TRAVELER', 'SUPPLIER'));
