---
paths:
  - "backend/src/main/resources/db/migration/**"
  - "backend/src/test/resources/db/test-migration/**"
---

# Migrations Flyway

- Une migration publiée n'est jamais modifiée ; migrations jouées par le pipeline.
- Toute table portant `agency_id` active la Row Level Security et crée la politique `tenant_isolation` **dans la même migration** (skill `/nouvelle-table`) ; le test de garde de `TenantIsolationTest` échoue sinon.
- Tables et colonnes en anglais, `snake_case` ; contraintes `uk_<table>_<colonne>`, `ck_<table>_<règle>`, `ix_<table>_<colonne>`, `fk_<table>_<sens>`.
- Une nouvelle permission s'ajoute par migration, avec sa répartition dans les rôles ; MANAGER les reçoit toutes.
- Migrations de test uniquement dans `src/test/resources/db/test-migration` (V1000+).
