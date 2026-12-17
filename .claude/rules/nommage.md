---
paths:
  - "backend/src/**"
  - "frontend/src/**"
  - "frontend/public/i18n/**"
---

# Nommage

| Élément | Convention | Exemple |
|---|---|---|
| Paquet racine, groupId | `ma.agencysuite` | `ma.agencysuite.quote.application` |
| Code, tables, colonnes, API | Anglais | `booking_file`, `QuoteService` |
| Tables et colonnes | snake_case | `invoice_line.vat_rate` |
| Contraintes | `uk_<table>_<colonne>`, `ck_<table>_<règle>`, `ix_<table>_<colonne>`, `fk_<table>_<sens>` | `uk_agency_subdomain` |
| Classes | PascalCase | `InvoiceNumberGenerator` |
| Endpoints | kebab-case, pluriel, versionnés | `GET /api/v1/booking-files/{id}` |
| Endpoints back-office éditeur | préfixe `/api/v1/backoffice/` | `POST /api/v1/backoffice/agencies` |
| Endpoints de l'utilisateur connecté | préfixe `/api/v1/me/` | `GET /api/v1/me/modules` |
| Endpoints externes (liens sécurisés) | préfixe `/public/v1/` | `POST /public/v1/secure-links/{token}/signature` |
| Types d'erreur | `urn:agencysuite:problem:<code>` | `urn:agencysuite:problem:module-not-enabled` |
| Permissions | `<module>.<action>` | `billing.issue`, `ticketing.write`, `privacy.manage` |
| Actions d'audit | `<OBJET>_<VERBE_AU_PASSÉ>` (enum `AuditAction`) | `USER_INVITED`, `MODULE_ENABLED` |
| Clés de traduction | `<module>.<écran>.<élément>` ; modules `module.<CODE>.name` ; rôles `role.<CODE>.name` / `.description` ; audit `audit.action.<ACTION>` ; erreurs `problem.<code>.title` / `.detail` | `quote.editor.addLine` |
| Routes Angular des modules | code en minuscules avec tirets | `OMRA_HAJJ` → `/omra-hajj` |
| Routes Angular d'administration | préfixe `/administration/` | `/administration/utilisateurs` |
| Branches | `feature/US-702-quote-lines`, `fix/…` | |
| Commits | Conventional Commits, référence à la story, **sans ligne d'attribution** | `feat(quote): add margin calculation (US-702)` |
