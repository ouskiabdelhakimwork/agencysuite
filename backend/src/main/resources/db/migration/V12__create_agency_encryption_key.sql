-- Etape 6, lot 1a : cles de donnees des agences (shared.crypto, ADR-23, ADR-33).
--
-- Chaque agence a sa cle de donnees, creee a la premiere utilisation. Elle est stockee CHIFFREE par la
-- cle maitre de l'application (wrapped_key : jeu de cles Tink chiffre), jamais en clair. La cle maitre
-- n'est pas en base : variable d'environnement AGENCYSUITE_MASTER_KEY, puis coffre de secrets plus tard.
--
-- Crypto-destruction (ADR-33) : wrapped_key est efface et destroyed_at date la destruction ; la ligne
-- reste. Une ligne n'est jamais supprimee : le role applicatif n'a pas le droit DELETE.
-- hmac_key_wrapped (index aveugle, ADR-24) n'est pas creee ici : elle viendra avec l'etape 8.
CREATE TABLE agency_encryption_key (
    id                 UUID         PRIMARY KEY,
    agency_id          UUID         NOT NULL REFERENCES agency (id),
    key_version        INTEGER      NOT NULL CHECK (key_version > 0),
    wrapped_key        BYTEA,
    master_key_version INTEGER      NOT NULL CHECK (master_key_version > 0),
    retired_at         TIMESTAMPTZ,
    destroyed_at       TIMESTAMPTZ,
    created_at         TIMESTAMPTZ  NOT NULL,
    updated_at         TIMESTAMPTZ  NOT NULL,
    version            BIGINT       NOT NULL,
    CONSTRAINT uk_agency_encryption_key_version UNIQUE (agency_id, key_version),
    -- La cle enveloppee existe si et seulement si la cle n'est pas detruite
    CONSTRAINT ck_agency_encryption_key_wrapped CHECK ((destroyed_at IS NULL) = (wrapped_key IS NOT NULL))
);

-- Une seule cle active par agence : c'est aussi ce qui departage deux creations concurrentes de la
-- premiere cle (la seconde echoue sur cet index, relit la cle de la premiere).
CREATE UNIQUE INDEX uk_agency_encryption_key_active ON agency_encryption_key (agency_id)
    WHERE retired_at IS NULL AND destroyed_at IS NULL;

ALTER TABLE agency_encryption_key ENABLE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON agency_encryption_key
    USING (app_platform_access() OR agency_id = app_current_agency())
    WITH CHECK (app_platform_access() OR agency_id = app_current_agency());

-- V3 donne par defaut SELECT, INSERT, UPDATE, DELETE sur les nouvelles tables : la destruction d'une cle
-- est un UPDATE (wrapped_key effacee), jamais un DELETE.
REVOKE DELETE ON agency_encryption_key FROM agencysuite_app;
