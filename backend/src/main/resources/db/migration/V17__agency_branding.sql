-- Etape 6, lot 4a (US-108) : identite visuelle de l'agence (couleurs et logo) et permission settings.manage.
--
-- La table agency (module platform) n'a pas d'agency_id : sa RLS porte sur id (V3) et reste inchangee.
-- Les couleurs sont enregistrees en majuscules (#RRGGBB) ; NULL = theme du produit. Les deux couleurs
-- sont fixees ensemble ou remises ensemble au theme du produit (CHECK ck_agency_brand_colors_together).

-- 1. primary_color (V1) n'a jamais ete utilisee (ni code, ni API, ni frontend, ni donnees de demonstration,
--    verifie le 15/12/2026) : elle est videe puis renommee. Son ancien CHECK acceptait les minuscules.
UPDATE agency SET primary_color = NULL;
ALTER TABLE agency DROP CONSTRAINT agency_primary_color_check;
ALTER TABLE agency RENAME COLUMN primary_color TO brand_primary_color;

ALTER TABLE agency ADD COLUMN brand_secondary_color VARCHAR(7);
-- Cle de l'objet S3 chiffre (branding/<agency_id>/logo-<version>.png) ; NULL sans logo.
ALTER TABLE agency ADD COLUMN brand_logo_key VARCHAR(1024);
-- Augmentee a chaque depot ou suppression du logo (sert l'ETag et le cache du navigateur).
ALTER TABLE agency ADD COLUMN brand_logo_version INTEGER NOT NULL DEFAULT 0;

ALTER TABLE agency ADD CONSTRAINT ck_agency_brand_primary_color
    CHECK (brand_primary_color IS NULL OR brand_primary_color ~ '^#[0-9A-F]{6}$');
ALTER TABLE agency ADD CONSTRAINT ck_agency_brand_secondary_color
    CHECK (brand_secondary_color IS NULL OR brand_secondary_color ~ '^#[0-9A-F]{6}$');
ALTER TABLE agency ADD CONSTRAINT ck_agency_brand_colors_together
    CHECK ((brand_primary_color IS NULL) = (brand_secondary_color IS NULL));

-- 2. Permission settings.manage : modifier l'identite visuelle de l'agence. Gerant seulement (comme files.manage, V14).
--    Table de reference : modifiee uniquement par migration (lecture seule pour agencysuite_app).
INSERT INTO permission (code, module_code) VALUES ('settings.manage', NULL);
INSERT INTO system_role_permission (role_code, permission_code) VALUES ('MANAGER', 'settings.manage');
