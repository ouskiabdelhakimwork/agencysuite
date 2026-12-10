-- Etape 6, lot 2a : fichiers des agences (module files, US-1001). Modele complet des lots 2a et 2b : la corbeille
-- (deleted_at, deleted_by) et les dossiers crees par les utilisateurs (parent_id) sont deja prevus, pour qu'aucune
-- migration publiee n'ait a etre modifiee.
--
-- Les contenus sont dans le stockage objet, chiffres avec la cle de l'agence (lot 1a) ; ici seulement les fiches.
-- Le nom d'un fichier peut contenir un nom de personne : il n'est jamais journalise ni mis dans une cle d'objet.
--
-- Toutes les tables portent agency_id : RLS (politique tenant_isolation) dans CETTE migration, cles etrangeres
-- composees avec agency_id pour qu'une fiche ne puisse jamais pointer vers un dossier d'une autre agence, meme en
-- perimetre plateforme (ou la RLS laisse tout passer).

-- 1. Dossiers : espaces client, voyageur et interne (workspace_id : client ou voyageur, sans cle etrangere car
-- polymorphe ; NULL pour l'espace interne). Un dossier type (system_key) est a la racine et son nom est sa cle : l'interface
-- l'affiche traduit.
CREATE TABLE folder (
    id             UUID         PRIMARY KEY,
    agency_id      UUID         NOT NULL REFERENCES agency (id),
    workspace_type VARCHAR(20)  NOT NULL,
    workspace_id   UUID,
    parent_id      UUID,
    name           VARCHAR(255) NOT NULL,
    system_key     VARCHAR(50),
    sensitive      BOOLEAN      NOT NULL DEFAULT FALSE,
    created_at     TIMESTAMPTZ  NOT NULL,
    updated_at     TIMESTAMPTZ  NOT NULL,
    created_by     UUID,
    updated_by     UUID,
    version        BIGINT       NOT NULL,
    CONSTRAINT ck_folder_workspace_type CHECK (workspace_type IN ('CUSTOMER', 'TRAVELER', 'INTERNAL')),
    CONSTRAINT ck_folder_workspace_id CHECK ((workspace_type = 'INTERNAL') = (workspace_id IS NULL)),
    CONSTRAINT ck_folder_system_key CHECK (system_key IS NULL OR system_key ~ '^[A-Z][A-Z0-9_]*$'),
    CONSTRAINT ck_folder_system_root CHECK (system_key IS NULL OR (parent_id IS NULL AND name = system_key)),
    CONSTRAINT ck_folder_name CHECK (length(name) BETWEEN 1 AND 255),
    CONSTRAINT ck_folder_parent CHECK (parent_id IS NULL OR parent_id <> id),
    CONSTRAINT uk_folder_id_agency UNIQUE (id, agency_id),
    CONSTRAINT fk_folder_parent_same_agency FOREIGN KEY (parent_id, agency_id) REFERENCES folder (id, agency_id)
);

-- Nom unique parmi les freres ; NULLS NOT DISTINCT : la racine (parent_id NULL) et l'espace interne (workspace_id NULL)
-- comptent comme une valeur, sinon deux dossiers de meme nom pourraient coexister a la racine.
CREATE UNIQUE INDEX uk_folder_sibling_name
    ON folder (agency_id, workspace_type, workspace_id, parent_id, name) NULLS NOT DISTINCT;
-- Un dossier type par cle et par espace : c'est cette contrainte qui rend la creation de l'arborescence type
-- idempotente meme si deux ouvertures de l'espace arrivent en meme temps.
CREATE UNIQUE INDEX uk_folder_system_key
    ON folder (agency_id, workspace_type, workspace_id, system_key) NULLS NOT DISTINCT WHERE system_key IS NOT NULL;
CREATE INDEX ix_folder_workspace ON folder (agency_id, workspace_type, workspace_id);

ALTER TABLE folder ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON folder
    USING (app_platform_access() OR agency_id = app_current_agency())
    WITH CHECK (app_platform_access() OR agency_id = app_current_agency());

-- 2. Fichiers. content_type : type detecte sur le CONTENU (jamais celui annonce par le client). sha256 : du contenu en
-- clair, calcule pendant l'envoi (NULL tant que le fichier est en UPLOADING). storage_key : agencies/<agence>/files/<id>.
-- sensitive : herite du dossier (identite). La version de cle de chiffrement n'est pas copiee ici : elle est dans l'en-tete
-- du contenu chiffre (lot 1a), qui fait foi.
CREATE TABLE stored_file (
    id             UUID         PRIMARY KEY,
    agency_id      UUID         NOT NULL REFERENCES agency (id),
    folder_id      UUID         NOT NULL,
    name           VARCHAR(255) NOT NULL,
    content_type   VARCHAR(100) NOT NULL,
    size           BIGINT       NOT NULL,
    sha256         VARCHAR(64),
    storage_key    VARCHAR(300) NOT NULL,
    status         VARCHAR(20)  NOT NULL,
    scan_signature VARCHAR(200),
    scanned_at     TIMESTAMPTZ,
    sensitive      BOOLEAN      NOT NULL,
    deleted_at     TIMESTAMPTZ,
    deleted_by     UUID,
    created_at     TIMESTAMPTZ  NOT NULL,
    updated_at     TIMESTAMPTZ  NOT NULL,
    created_by     UUID,
    updated_by     UUID,
    version        BIGINT       NOT NULL,
    CONSTRAINT ck_stored_file_status CHECK (status IN ('UPLOADING', 'PENDING', 'CLEAN', 'INFECTED', 'SCAN_FAILED')),
    CONSTRAINT ck_stored_file_name CHECK (length(name) BETWEEN 1 AND 255),
    CONSTRAINT ck_stored_file_size CHECK (size > 0),
    CONSTRAINT ck_stored_file_sha256 CHECK (sha256 IS NULL OR sha256 ~ '^[0-9a-f]{64}$'),
    -- Le SHA-256 n'existe qu'une fois le contenu entierement envoye
    CONSTRAINT ck_stored_file_sha256_when_stored CHECK ((status = 'UPLOADING') = (sha256 IS NULL)),
    -- Une date d'analyse existe si et seulement si l'analyse a abouti (sain ou infecte)
    CONSTRAINT ck_stored_file_scanned CHECK ((status IN ('CLEAN', 'INFECTED')) = (scanned_at IS NOT NULL)),
    -- Le motif (signature) n'existe que pour un fichier infecte
    CONSTRAINT ck_stored_file_signature CHECK ((status = 'INFECTED') = (scan_signature IS NOT NULL)),
    CONSTRAINT uk_stored_file_storage_key UNIQUE (storage_key),
    CONSTRAINT fk_stored_file_folder_same_agency FOREIGN KEY (folder_id, agency_id) REFERENCES folder (id, agency_id)
);

CREATE INDEX ix_stored_file_folder ON stored_file (agency_id, folder_id, name) WHERE deleted_at IS NULL;
-- Nettoyage des envois interrompus (fiches UPLOADING anciennes) et purge de la corbeille (lot 2b)
CREATE INDEX ix_stored_file_uploading ON stored_file (created_at) WHERE status = 'UPLOADING';
CREATE INDEX ix_stored_file_deleted ON stored_file (deleted_at) WHERE deleted_at IS NOT NULL;

ALTER TABLE stored_file ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON stored_file
    USING (app_platform_access() OR agency_id = app_current_agency())
    WITH CHECK (app_platform_access() OR agency_id = app_current_agency());

-- 3. Espace utilise par agence (une ligne par agence, creee au premier depot). used_bytes compte TOUS les fichiers
-- stockes ou en cours d'envoi, corbeille comprise. Mis a jour sous verrou de ligne (SELECT ... FOR UPDATE) dans la
-- transaction qui ajoute ou retire un fichier : deux depots simultanes ne depassent jamais le quota ensemble.
CREATE TABLE file_storage_usage (
    id         UUID        PRIMARY KEY,
    agency_id  UUID        NOT NULL REFERENCES agency (id),
    used_bytes BIGINT      NOT NULL DEFAULT 0 CHECK (used_bytes >= 0),
    created_at TIMESTAMPTZ NOT NULL,
    updated_at TIMESTAMPTZ NOT NULL,
    version    BIGINT      NOT NULL,
    CONSTRAINT uk_file_storage_usage_agency UNIQUE (agency_id)
);

ALTER TABLE file_storage_usage ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON file_storage_usage
    USING (app_platform_access() OR agency_id = app_current_agency())
    WITH CHECK (app_platform_access() OR agency_id = app_current_agency());

-- V3 donne par defaut SELECT, INSERT, UPDATE, DELETE sur les nouvelles tables. Le compteur d'espace n'est jamais
-- supprime par l'application (il ne fait que monter et descendre).
REVOKE DELETE ON file_storage_usage FROM agencysuite_app;

-- 4. Permission files.manage (gerant seulement) : supprimer, restaurer et relancer l'analyse des fichiers des autres.
-- Deposer, lister et telecharger : tout utilisateur de l'agence, sans permission (les dossiers Identite demandent
-- identity.read, deja repartie dans V4).
INSERT INTO permission (code, module_code) VALUES ('files.manage', NULL);
INSERT INTO system_role_permission (role_code, permission_code) VALUES ('MANAGER', 'files.manage');
