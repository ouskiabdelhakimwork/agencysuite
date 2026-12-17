# AgencySuite : instructions pour Claude Code

> Version allégée. Les règles détaillées sont dans `.claude/rules/` (chargées seulement quand Claude touche les fichiers concernés) et les procédures dans `.claude/skills/`. Référence complète : `06-conventions-code.md` (les deux doivent rester cohérents).

## Projet
SaaS multi-agences de gestion d'agence de voyage et MICE (Maroc). Monodépôt `ouskiabdelhakimwork/agencysuite` : `backend/` (Spring Boot 4.1, Java 25, Maven unique, Spring Modulith, paquet `ma.agencysuite`), `frontend/` (Angular 22, ngx-translate), `deploy/` (docker compose local : PostgreSQL 18, Keycloak 26, SeaweedFS, RabbitMQ, Mailpit, ClamAV, Gotenberg), `docs/` (plans, ADR), `revue/` (comptes rendus, ignoré par Git), `tools/`.
- `mvnw` depuis `backend/`, `npm`/`ng` depuis `frontend/`, `docker compose` depuis `deploy/`, jamais depuis la racine. `env.ps1` bascule la session PowerShell sur Java 25.

## Méthode de travail (duo)
1. Le chat projet décide et écrit le plan du lot dans `docs/plans/etape-<n>-lot-<m>-<sujet>.md`. Claude Code implémente ce plan (skill `/plan-lot`).
2. Lance les builds et les tests, corrige jusqu'au vert ; **vérifie avant de coder** tout appel à une API externe (Context7 s'il est disponible, sinon la documentation officielle ou le code source de la version utilisée).
3. Si le plan ne tient pas, ou si un droit large serait nécessaire : arrête-toi et explique au lieu d'improviser.
4. Fin de lot : `revue/<lot>-compte-rendu.md` et `revue/<lot>.diff` (skill `/compte-rendu-lot`). Commit seulement avec l'accord du développeur.
5. Un bug trouvé hors du périmètre du lot est signalé dans le compte rendu et corrigé dans un commit séparé.
6. `/clear` avant le lot suivant.

## Règles obligatoires (toujours)
- **Multi-tenant** : jamais d'`agency_id` venant du client (il vient du jeton, claim `organization`, ou du lien sécurisé) ; entités d'agence en `AgencyScopedEntity` (`@TenantId`) ; toute table à `agency_id` crée RLS + politique `tenant_isolation` dans la même migration (skill `/nouvelle-table`) ; un service n'ouvre jamais de périmètre lui-même (seule exception : `ManagerProvisioning`) ; jamais d'écriture d'une ligne d'agence depuis le périmètre plateforme (seule exception : `audit_log`) ; identifiant d'une autre agence → **404**, jamais 403 ; pas de `JdbcTemplate` ni de SQL hors Hibernate sur les tables métier. Toute nouvelle exception se décide dans le chat projet.
- **Accès** : un jeton valide ne suffit pas, l'utilisateur doit exister (`user_account` INVITED ou ACTIVE, `platform_user` ACTIVE) ; inconnu et désactivé reçoivent la même 403.
- **Modules et permissions** : `@RequiresModule` sur chaque contrôleur de module activable, `@RequiresPermission` sur chaque action protégée, module vérifié avant permission.
- **Modularité** : un module n'importe que le `<Module>Api` ou les événements d'un autre module (vérifié par `ModularityTests`).
- **Montants** : `Money` (BigDecimal + devise), jamais `double`/`float` ; `core/money` côté Angular, jamais `number` ni `parseFloat`.
- **Audit** : toute action sensible publie un événement tracé dans `audit_log`, sans donnée personnelle dans `details`.
- **Logs** : jamais de nom, passeport, CIN, e-mail, téléphone, adresse IP, jeton ni secret.
- **Secrets** : jamais dans le dépôt (`deploy/.env` ignoré, `.env.example` avec secrets vides).
- **Légal et fiscal** : seules les règles de `09-regles-metier-validees.md` sont validées ; n'invente pas d'API, de bibliothèque ni de règle métier.
- **Langues** : code, tables et API en anglais ; textes d'interface par fichiers de traduction (FR/AR/EN, RTL) ; documentation en français.
- **Git** : Conventional Commits avec la story (`feat(quote): ... (US-702)`), **aucune ligne d'attribution** (`Co-Authored-By`, `Claude-Session`…) ; identité Git locale du dépôt ; jamais d'écriture dans `.github/` : déposer le fichier proposé dans `workflows-a-deplacer/`.
- **Langue** : réponds en français.
- **Édition** : modifie les fichiers uniquement avec l'outil d'édition, jamais par script (`node -e`, `sed -i`, réécriture PowerShell…).
- **Processus** : n'arrête jamais un processus que tu n'as pas démarré (backend, `ng serve`, conteneurs du développeur) ; lance ta propre instance sur un autre port (`--server.port=8081`, `ng serve --port 4201`).
- **Données et comptes** : données fictives uniquement (`@example.test`), jamais de vraie pièce d'identité ; jamais d'usurpation de compte ni d'identifiant d'administration (Keycloak, base) sans accord explicite ; le développeur saisit lui-même ses mots de passe, qui ne sont écrits dans aucun fichier, script ni compte rendu.
- **Poste de l'employeur** : jamais la chaîne de test EICAR sur le disque (fichiers de test construits en mémoire) ; documents Office d'exemple nettoyés de leurs propriétés avant d'être versionnés.
- **Git** : jamais `revue/`, `CLAUDE.md.bak` ni `.claude/settings.local.json` dans un commit.

## Détails par sujet
`.claude/rules/` : `backend.md`, `migrations.md`, `tests-backend.md`, `frontend.md`, `nommage.md`, `deploy-ci.md`.

## Économie de contexte
- Recherche dans le code : agent `Explore` (Haiku). Passages des plans, ADR et documents : agent `spec-reader`. Tests et builds : agent `test-runner`. Relecture avant le compte rendu : agent `reviewer`.
- Lis les fichiers par plages, et les JSON de traduction par `Grep` sur la clé.
- Tests ciblés (`-Dtest=...`) pendant le lot, un seul `verify` complet à la fin.
