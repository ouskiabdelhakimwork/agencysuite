---
name: nouvelle-table
description: "Crée une nouvelle table d'agence AgencySuite avec sa migration Flyway, agency_id, Row Level Security et politique tenant_isolation dans la même migration, colonnes d'auteur, archivage et version. À utiliser chaque fois qu'une migration ajoute une table portant agency_id."
---

# Nouvelle table d'agence

1. Trouve le prochain numéro de migration (`Glob backend/src/main/resources/db/migration/V*.sql`). Une migration publiée n'est jamais modifiée.
2. Ouvre la **dernière migration qui crée une table d'agence** (par exemple celle des clients ou des demandes) et reprends exactement son modèle : `agency_id`, activation de la RLS, politique `tenant_isolation`, droits du rôle `agencysuite_app`, contraintes nommées `uk_/ck_/ix_/fk_` (modèles : V14 ou V18).

3. Colonnes des entités métier : `created_by`, `updated_by` (`AuthoredAgencyEntity`), `archived_at` pour l'archivage, `version` pour le verrouillage optimiste.
4. Entité Java : hérite de `AuthoredAgencyEntity` (donc `AgencyScopedEntity`, `@TenantId`).
5. Vérifie avec l'agent `test-runner` que le test de garde de `TenantIsolationTest` passe, puis ajoute les tests d'isolation de l'endpoint.
