---
paths:
  - "backend/src/main/**"
---

# Backend : structure et règles détaillées

## Structure d'un module
```
<module>/
  package-info.java  @ApplicationModule(displayName, allowedDependencies) — dépendances autorisées
  <Module>Api.java   interface publique appelée par les autres modules
  <Événement>.java   événements publiés (records), à la racine du paquet
  api/            contrôleurs REST + DTO (records)
  application/    services de cas d'usage (transactions ici), ports vers l'extérieur, exceptions métier
  domain/         entités, règles métier
  infrastructure/ repositories, adaptateurs externes (ex. infrastructure/keycloak), web, sécurité
```
- Un module n'importe que le `<Module>Api` ou les événements d'un autre module, jamais ses entités ni ses repositories (Spring Modulith, `ModularityTests` à chaque build).
- Les dépendances autorisées de `package-info.java` reprennent le tableau de la section 2 de `03-decisions-architecture.md`, plus `shared`.
- Les contrôleurs ne contiennent aucune logique métier.
- Chaque module publie un événement quand une entité recherchable ou auditée est créée, modifiée ou supprimée.
  - **Audit** : écouteur **synchrone et dans la transaction** (`@EventListener` + `AuditTrail` en `Propagation.MANDATORY`). Une trace n'existe que si l'action est enregistrée, et inversement (ADR-38).
  - **Traitements secondaires** (recherche, notifications) : écouteurs **après le commit** (`@ApplicationModuleListener`).
- Système externe (Keycloak, e-mails, stockage, OCR) : **port** dans `application/` (sans type externe) et **adaptateur** dans `infrastructure/` ; les tests remplacent l'adaptateur par une fausse implémentation.

## Multi-tenant (détail)
- `agency_id` lu dans le jeton (claim `organization`, alias = UUID de l'agence) ou dans le lien sécurisé pour les accès externes.
- Toute entité d'agence hérite de `AgencyScopedEntity` (`@TenantId`) : Hibernate remplit et filtre `agency_id`.
- Le périmètre d'exécution est ouvert par `TenantScopeFilter` à partir du jeton (agence ou plateforme) ; les tâches asynchrones ouvrent leur propre périmètre.
- Un service ou une API interne n'ouvre jamais de périmètre lui-même ; dans un périmètre agence, il refuse toute autre agence. **Seule exception** : `ManagerProvisioning`.
- Passages étroits documentés (ADR-06) : fonctions SQL `SECURITY DEFINER` `claim_background_tasks` (V13, réécrite par V16), `purge_background_tasks` (V13) et `agencies_with_file_maintenance` (V15), qui ne rendent que des identifiants et des codes ; toute nouvelle fonction de ce type se décide dans le chat projet.
- On n'écrit jamais une ligne d'agence depuis le périmètre plateforme. **Seule exception** : `audit_log` (ADR-38).
- Identifiant d'une autre agence dans une URL → **404**, jamais 403. Pas de `JdbcTemplate` ni de SQL hors Hibernate sur les tables métier (le code de test peut utiliser le compte propriétaire pour nettoyer `audit_log`).

## Règles obligatoires (suite)
- **Permissions** : une nouvelle permission s'ajoute par migration, avec sa répartition dans les rôles ; MANAGER les reçoit toutes (testé).
- **Entités métier** (depuis l'étape 5) : héritent de `AuthoredAgencyEntity` (`created_by`, `updated_by` depuis `ActorContext`) ; archivage par `archived_at` plutôt que suppression ; `version` obligatoire dans tout `PUT`, conflit → 409 `stale-version`.
- **Dépendances entre modules métier** : un module ne dépend que de `shared` sauf décision contraire ; il référence un utilisateur ou un objet d'un autre module par son identifiant ; le frontend fait la correspondance identifiant → nom (annuaire de l'équipe).
- **Audit** : `AuditableEvent` de `shared/audit` pour les modules autres que `iam`, nouvelle action ajoutée à `AuditAction`, libellé ajouté au frontend. Les `details` ne contiennent que des codes techniques, jamais d'e-mail, de nom, de numéro de document ni d'adresse IP. Une action refusée n'est pas tracée.
- **Systèmes externes sans transaction commune** (Keycloak…) : contrôles chez nous d'abord, puis l'appel externe, puis l'écriture chez nous ; en cas d'échec après l'appel externe, **compensation** (ex. suppression du compte créé). Pour couper un accès : écrire chez nous d'abord (effet immédiat), puis synchroniser l'externe ; la réponse indique si la synchronisation a réussi.
- **Keycloak** : uniquement par le port `IdentityProviderAdmin` et son adaptateur ; ne jamais envoyer `attributes` dans une mise à jour d'utilisateur (Keycloak efface alors l'e-mail et le nom) ; ne jamais journaliser le jeton du compte de service, le secret ni la réponse brute de Keycloak.
- **Montants** : toute conversion de devise passe par un taux explicite, figé et stocké avec le montant. Dans l'API, `MoneyJson` avec montant en **chaîne** ; aucun arrondi à la saisie (trop de décimales → 400).
- **Doublons et unicité** : doublon probable = alerte 409 `possible-duplicate` (candidats de la même agence, jamais la date de naissance), `confirmDuplicate: true` pour passer outre ; règle sur plusieurs lignes (chevauchement) contrôlée sous verrou pessimiste sur la ligne parente (ADR-41).
- **Téléphones et e-mails** : normalisés par `shared/contact` (E.164, région MA ; minuscules).
- **Dates** : `Instant` en UTC en base ; affichage dans le fuseau de l'agence (`Africa/Casablanca` par défaut ; navigateur en attendant le paramétrage).
- **Statuts** : enums techniques ; jamais de libellé affiché tiré directement de l'enum (passer par `status_label` ou les traductions) ; une valeur inconnue reçoit un libellé neutre, jamais le code brut.
- **Erreurs** : RFC 9457 (`application/problem+json`) ; `type` en `urn:agencysuite:problem:<code>` ; titre et détail traduits côté serveur (FR/AR/EN). Erreurs de validation en `errors: [{field, code}]` (ADR-40), sans jamais la valeur reçue. Seules les exceptions métier dédiées deviennent des 4xx. Pas de gestionnaire global sur `IllegalArgumentException`, `RuntimeException` ou `DataIntegrityViolationException` : une violation de contrainte n'est reconnue que par son nom. Toute erreur imprévue reste une 500, sans message interne, trace ni SQL.
- **Fonction provisoire désactivée par défaut** : fermée par défaut, activable seulement par une propriété présente dans la configuration de test ou locale, journalise un avertissement au démarrage et porte un marqueur `TODO(etape-N)`.
- **Clés de chiffrement des agences** : jamais journalisées ni exposées par l'API. Une sauvegarde contenant des secrets ou des mots de passe hachés est supprimée dès qu'elle n'est plus utile.
- **Données chiffrées** : passer par `shared.crypto` ; recherche sur un numéro de document uniquement par index aveugle ; numéros d'identité jamais copiés dans `search_entry`.
- **Stockage de fichiers** : uniquement via le protocole S3 standard (SDK AWS pour Java), sans API propre à un fournisseur ; SeaweedFS en local et en test, offre de l'hébergeur en production.
- **Logs** (application **et** services tiers comme Keycloak) : `agency_id` et identifiant de requête dans chaque ligne ; un identifiant pseudonyme (`sub`, UUID) est admis.
- **Pièces d'identité** : accès vérifié par la permission `identity.read`, chaque lecture journalisée. Aucune vraie pièce d'identité dans le dépôt : uniquement des spécimens fictifs.
- **Liens sécurisés** : jeton aléatoire d'au moins 128 bits, stocké haché ; finalité et cible vérifiées à chaque appel ; limitation de débit sur `/public`. Par WhatsApp, on n'envoie qu'un lien, jamais un document.
- **Données de démonstration** : uniquement fictives ; aucune donnée réelle, même anonymisée, dans `/resources/demo`. E-mails de test en `@example.test`.
- **PDF** : modèles HTML rendus par Chromium (ADR-13) via l'interface `PdfRenderer` ; un seul modèle par document pour FR/AR/EN (propriétés CSS logiques) ; aucune ressource externe (polices et images embarquées), données toujours échappées ; police libre couvrant l'arabe (famille Noto, licence OFL).
- **Texte bidirectionnel (interface et PDF)** : dans un contenu arabe, tout montant, code, numéro, date, version, nom latin ou adresse e-mail est isolé en gauche-à-droite (`<bdi>` ou `direction: ltr; unicode-bidi: isolate`), y compris dans une phrase traduite.
- **Encodage** : fichiers en UTF-8 (y compris `.properties` et les diffs de revue).
- **Tâche au nom d'un utilisateur** : elle revérifie à chaque exécution que l'auteur est actif et a la permission requise ; sinon échec définitif, sans rien créer.
- **XML** (Office, imports) : uniquement par un parseur sans DTD ni entités externes (`XMLHelper` de POI, `OoxmlClassifier`) ; les journaux d'une bibliothèque qui peuvent citer le contenu d'un fichier sont coupés (cas de POI).

## Compléments (repris de l'ancien CLAUDE.md)
- Périmètre via `TenantContext` (ScopedValue) : `runAsAgency` / `callAsAgency`, `runAsPlatform` / `callAsPlatform` (back-office éditeur seulement, ouvert uniquement par `TenantScopeFilter` avec jeton du realm `platform` et `platform_user` ACTIVE). Sans périmètre, rien n'est visible : les tâches asynchrones ouvrent leur périmètre. Dans un périmètre agence, une API interne refuse toute autre agence (vide ou `false`).
- Tâches de la file prises et purgées par les fonctions SQL `claim_background_tasks` et `purge_background_tasks` (V13), jamais par le périmètre plateforme.
- Tables de référence sans `agency_id` (`plan`, `module`, `permission`, `system_role`, `system_role_permission`) : lecture seule pour `agencysuite_app`, sans RLS, modifiées uniquement par migration.
- Hibernate en `ddl-auto: validate` : `VARCHAR` (pas CHAR/TEXT) pour les `String`, `TIMESTAMPTZ` pour `Instant` ; UUID v7 (`BaseEntity` / `Uuids.v7()`), `@Version Long` ; enums en `VARCHAR` + `CHECK`, `@Enumerated(EnumType.STRING)`. Montants `NUMERIC(19,4)` + devise, conversion seulement avec un taux explicite et figé.
- Documentation OpenAPI (annotations springdoc) sur chaque endpoint.
- Erreurs de saisie : `400 validation-failed` ; messages traduits dans `resources/i18n/messages*.properties` (FR par défaut, AR, EN), clés `problem.<code>.title` et `problem.<code>.detail`.
- Validation des entrées par Bean Validation, pas de concaténation SQL, erreurs sans détails internes (OWASP).
- Un module n'est créé dans le code qu'à l'étape où il est développé.
