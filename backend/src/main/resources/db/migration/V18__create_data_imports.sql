-- Etape 7, lot 7a : imports Excel et CSV (module dataexchange, US-301 a US-303).

-- 1. Permission data.import : importer des donnees. Gerant seulement (comme settings.manage, V17).
--    Table de reference : modifiee uniquement par migration (lecture seule pour agencysuite_app).
INSERT INTO permission (code, module_code) VALUES ('data.import', NULL);
INSERT INTO system_role_permission (role_code, permission_code) VALUES ('MANAGER', 'data.import');

-- 2. Un import : le fichier depose (chiffre sous agencies/<agence>/imports/<id>) et son avancement.
--    original_name est affiche a l'ecran, JAMAIS journalise. header : titres des colonnes ; samples : quelques
--    valeurs d'exemple par colonne (donnees personnelles possibles), effacees avec le fichier. original_name (peut
--    contenir un nom de personne) et sha256 sont effaces a l'abandon et a la purge : d'ou l'absence de NOT NULL.
CREATE TABLE import_job (
    id              UUID         PRIMARY KEY,
    agency_id       UUID         NOT NULL REFERENCES agency (id),
    entity_type     VARCHAR(20)  NOT NULL,
    status          VARCHAR(20)  NOT NULL,
    format          VARCHAR(10)  NOT NULL,
    original_name   VARCHAR(255),
    size            BIGINT       NOT NULL,
    sha256          VARCHAR(64),
    storage_key     VARCHAR(300) NOT NULL,
    rejection_code  VARCHAR(50),
    header          JSONB,
    samples         JSONB,
    mapping         JSONB,
    rows_total      INTEGER,
    rows_valid      INTEGER,
    rows_error      INTEGER,
    rows_duplicate  INTEGER,
    rows_imported   INTEGER,
    expires_at      TIMESTAMPTZ  NOT NULL,
    created_at      TIMESTAMPTZ  NOT NULL,
    updated_at      TIMESTAMPTZ  NOT NULL,
    created_by      UUID,
    updated_by      UUID,
    version         BIGINT       NOT NULL,
    CONSTRAINT ck_import_job_entity_type CHECK (entity_type IN ('CUSTOMER')),
    CONSTRAINT ck_import_job_status CHECK (status IN ('UPLOADED', 'SCANNING', 'ANALYZING', 'MAPPING', 'VALIDATING',
        'READY', 'APPLYING', 'DONE', 'REJECTED', 'FAILED', 'CANCELLED', 'EXPIRED')),
    CONSTRAINT ck_import_job_format CHECK (format IN ('XLSX', 'CSV')),
    CONSTRAINT ck_import_job_size CHECK (size > 0),
    CONSTRAINT ck_import_job_sha256 CHECK (sha256 ~ '^[0-9a-f]{64}$'),
    CONSTRAINT uk_import_job_storage_key UNIQUE (storage_key),
    CONSTRAINT uk_import_job_id_agency UNIQUE (id, agency_id)
);

CREATE INDEX ix_import_job_history ON import_job (agency_id, created_at DESC);

ALTER TABLE import_job ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON import_job
    USING (app_platform_access() OR agency_id = app_current_agency())
    WITH CHECK (app_platform_access() OR agency_id = app_current_agency());

-- 3. Lignes de l'apercu (remplies au lot 7a2). row_values est efface a la purge ; les statuts et
--    created_entity_id restent, pour l'annulation future (US-304).
CREATE TABLE import_row (
    id                UUID         PRIMARY KEY,
    agency_id         UUID         NOT NULL REFERENCES agency (id),
    job_id            UUID         NOT NULL,
    row_number        INTEGER      NOT NULL,
    status            VARCHAR(20)  NOT NULL,
    row_values        JSONB,
    errors            JSONB,
    warnings          JSONB,
    duplicate_of      JSONB,
    force             BOOLEAN      NOT NULL DEFAULT FALSE,
    created_entity_id UUID,
    created_at        TIMESTAMPTZ  NOT NULL,
    updated_at        TIMESTAMPTZ  NOT NULL,
    version           BIGINT       NOT NULL,
    CONSTRAINT ck_import_row_status CHECK (status IN ('VALID', 'WARNING', 'ERROR', 'DUPLICATE', 'IMPORTED',
        'SKIPPED')),
    CONSTRAINT ck_import_row_number CHECK (row_number > 0),
    CONSTRAINT uk_import_row_number UNIQUE (job_id, row_number),
    CONSTRAINT fk_import_row_job_same_agency FOREIGN KEY (job_id, agency_id)
        REFERENCES import_job (id, agency_id) ON DELETE CASCADE
);

CREATE INDEX ix_import_row_status ON import_row (job_id, status, row_number);

ALTER TABLE import_row ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON import_row
    USING (app_platform_access() OR agency_id = app_current_agency())
    WITH CHECK (app_platform_access() OR agency_id = app_current_agency());

-- 4. Correspondance memorisee par agence : titre de colonne normalise -> champ (ecrite a la confirmation, lot 7a2).
CREATE TABLE import_mapping (
    id          UUID         PRIMARY KEY,
    agency_id   UUID         NOT NULL REFERENCES agency (id),
    entity_type VARCHAR(20)  NOT NULL,
    mapping     JSONB        NOT NULL,
    created_at  TIMESTAMPTZ  NOT NULL,
    updated_at  TIMESTAMPTZ  NOT NULL,
    created_by  UUID,
    updated_by  UUID,
    version     BIGINT       NOT NULL,
    CONSTRAINT ck_import_mapping_entity_type CHECK (entity_type IN ('CUSTOMER')),
    CONSTRAINT uk_import_mapping_agency_entity UNIQUE (agency_id, entity_type)
);

ALTER TABLE import_mapping ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON import_mapping
    USING (app_platform_access() OR agency_id = app_current_agency())
    WITH CHECK (app_platform_access() OR agency_id = app_current_agency());
