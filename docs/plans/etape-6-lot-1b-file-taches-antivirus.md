# Étape 6, lot 1b — File de tâches PostgreSQL et antivirus ClamAV

Date : 8 décembre 2026. Références : ADR-10 (file de tâches dans PostgreSQL, révisée le 07/12), ADR-12 (ClamAV, quarantaine, fermé par défaut), ADR-06 (multi-tenant), ADR-38 (audit). Suite du lot 1a (stockage S3 et chiffrement, commit `8b4b6de`).

Comme au lot 1a : briques internes prouvées par des tests, **aucun écran, aucun endpoint**. Le traitement réel d'un fichier déposé (tâche « analyser ce fichier », statuts `PENDING` → `CLEAN` / `INFECTED`) viendra au lot 2 avec les tables `stored_file` ; ici, on livre la file et le client antivirus.

Règle de travail : fichiers modifiés **avec l'outil d'édition**, jamais par script (`node -e`, `sed -i`, PowerShell). Commandes shell réservées à l'exécution.

## 1. File de tâches (`shared/tasks`)

### 1.1 Table `background_task` (migration V13)

Colonnes indicatives :
- `id`, `agency_id` (NOT NULL : toute tâche V1 appartient à une agence), `type` (code technique, par exemple `FILE_SCAN`), `payload` JSONB ;
- `status` : `PENDING`, `RUNNING`, `DONE`, `FAILED` ;
- `attempts`, `max_attempts`, `run_after` (prochaine exécution possible), `locked_until` (fin du bail), `locked_by` (identifiant d'instance, sans nom de machine ni adresse) ;
- `last_error_code` (code court, **jamais** un message d'exception, qui peut contenir une donnée personnelle) ;
- `created_at`, `updated_at`, `finished_at`, `version`.

Index pour la prise en charge (`status`, `run_after`) ; RLS `tenant_isolation` comme les autres tables (test de garde existant) ; clé étrangère vers `agency`.

**Charge utile** : identifiants seulement (par exemple `{"fileId": "…"}`). Aucun nom, e-mail, numéro, nom de fichier. Le dire dans la Javadoc et le vérifier par un test qui refuse une charge utile contenant autre chose que des identifiants et des codes, si c'est simple ; sinon, règle documentée.

### 1.2 Enregistrer une tâche

`TaskQueue.enqueue(type, payload)` (noms à adapter) :
- dans la **transaction de l'appelant** (`Propagation.MANDATORY`) : la tâche existe si et seulement si la donnée qui la déclenche est enregistrée (test : transaction annulée → aucune tâche) ;
- agence prise dans le périmètre courant (`@TenantId`), jamais passée en paramètre.

### 1.3 Prendre et exécuter les tâches

- Un exécuteur planifié (`@Scheduled` à délai fixe, par exemple 2 s, configurable) prend un lot de tâches prêtes : `status = PENDING AND run_after <= now()`, **ou** `RUNNING` dont le bail a expiré (instance arrêtée en cours de route), avec `FOR UPDATE SKIP LOCKED`, puis les passe en `RUNNING` avec un bail (`locked_until`), dans une transaction courte.
- **Prise en charge en périmètre plateforme** : l'exécuteur doit voir les tâches de toutes les agences. C'est une **troisième exception documentée** au multi-tenant (ADR-06), limitée à la seule requête de prise en charge, qui ne lit que `id`, `agency_id`, `type`, `payload`, `attempts`. Si une autre approche respecte mieux l'esprit de l'ADR-06 (fonction SQL dédiée, par exemple), la proposer dans le compte rendu au lieu de l'implémenter sans accord.
- **Exécution dans le périmètre de l'agence de la tâche** (`TenantContext`), avec un acteur `SYSTEM` (`ActorContext`), dans sa propre transaction. Jamais en périmètre plateforme.
- Succès → `DONE`, `finished_at`. Échec → `attempts + 1`, `run_after = now() + délai croissant` (par exemple 10 s, 1 min, 5 min, 30 min, 2 h, avec une part aléatoire), retour à `PENDING` ; au-delà de `max_attempts` (5 par défaut) → `FAILED`. Journal : type, identifiant de tâche, agence, tentative, code d'erreur ; **jamais** la charge utile ni le message de l'exception.
- Gestionnaires : interface `TaskHandler` (un type par gestionnaire, découverts par Spring). Type inconnu → `FAILED` immédiat avec un code. Les gestionnaires doivent être **rejouables sans effet double** (une tâche peut être exécutée deux fois si une instance meurt après le travail et avant le `DONE`) : le dire dans la Javadoc.
- Parallélisme borné (par exemple 4 tâches à la fois, configurable) ; arrêt propre de l'application : plus de nouvelle prise, tâches en cours terminées ou rendues à l'expiration du bail.
- Propriété pour couper l'exécuteur (`agencysuite.tasks.worker-enabled`), utile aux tests qui appellent l'exécution à la main. Activé par défaut.
- Purge : tâches `DONE` de plus de 7 jours supprimées par l'exécuteur lui-même (durée configurable) ; `FAILED` conservées (à surveiller). Pas d'écran dans ce lot.

### 1.4 Tests

- Enregistrement dans la transaction : validée → tâche présente ; annulée → absente ; sans transaction → refus.
- Exécution dans le bon périmètre : le gestionnaire voit les données de **son** agence et rien d'une autre (test avec deux agences) ; acteur `SYSTEM`.
- Deux exécuteurs en parallèle sur 50 tâches : chaque tâche exécutée **une seule fois** (`SKIP LOCKED`).
- Échec puis succès ; échecs jusqu'à `FAILED` ; délai croissant respecté (horloge injectée, pas d'attente réelle) ; bail expiré repris.
- Type inconnu → `FAILED`.
- Journaux : ni charge utile ni message d'exception (journaux capturés).
- RLS de `background_task` en SQL direct ; `ModularityTests` vert.

## 2. Antivirus (`shared/antivirus`)

### 2.1 Client clamd

Interface `VirusScanner` : `scan(InputStream)` → résultat `CLEAN`, `INFECTED` (nom de la signature) ou une exception « antivirus indisponible ». Implémentation par le protocole **clamd `INSTREAM`** sur TCP (morceaux préfixés par leur longueur sur 4 octets, morceau vide pour finir, réponse `stream: OK` / `stream: <signature> FOUND` / `... ERROR`) : **vérifier le protocole et les messages exacts dans la documentation de ClamAV 1.5** (page `clamd`, commande `INSTREAM`) et citer la source. Pas de bibliothèque tierce si le protocole tient en une classe.

- Délais de connexion et de lecture configurables ; flux en continu, jamais tout le fichier en mémoire.
- Limite de taille de clamd (`StreamMaxLength`) : **vérifier sa valeur par défaut** dans la documentation ; la régler explicitement au-dessus de 25 Mo dans notre configuration ClamAV, et traiter la réponse de dépassement comme une erreur (jamais comme `CLEAN`).
- **Fermé par défaut** : toute réponse inattendue, coupure, délai dépassé ou `ERROR` → exception « indisponible » ; jamais `CLEAN` par défaut.
- Commande `PING` pour savoir si clamd répond (servira à `/actuator/health` au lot 2).
- Configuration : `CLAMAV_HOST`, `CLAMAV_PORT` (défaut `localhost`, `3310`), délais. Aucun secret.
- Journal : résultat et nom de signature (pas une donnée personnelle), jamais le contenu ni un nom de fichier.

### 2.2 Tests

- **Faux serveur clamd** dans les tests (petit serveur TCP qui suit le protocole) : `OK`, `FOUND`, `ERROR`, dépassement de taille, coupure au milieu, réponse inconnue, délai dépassé → résultats attendus ; vérification des morceaux reçus (taille, fin).
- **Vrai ClamAV** : test d'intégration avec l'image figée (Testcontainers), avec la chaîne de test **EICAR** → `INFECTED` et un contenu neutre → `CLEAN`. Si le téléchargement des signatures rend ce test trop long ou instable en CI, le marquer pour ne tourner qu'à la demande (profil Maven ou étiquette JUnit) et l'expliquer.
- **EICAR jamais écrit sur disque ni versionné** tel quel : l'antivirus du poste (Windows) mettrait le fichier en quarantaine, voire bloquerait le build. Le construire en mémoire au moment du test (par exemple à partir de deux moitiés).

## 3. Environnements

- **Local** : ClamAV reste dans le profil `full` de `deploy/docker-compose.yml` (environ 1 à 1,5 Go de mémoire). Figer la version (pas `stable`), régler `StreamMaxLength`, volume des signatures conservé. README : comment le démarrer et le tester (`PING`).
- **Recette** (`deploy/recette/compose.yaml`) : ajouter ClamAV, version figée, **jamais publié**. Il doit joindre le backend par le réseau `data` (interne) **et** télécharger ses signatures (`freshclam`) : lui donner un second réseau avec accès sortant, sans port publié, et le documenter. Durcissement comme les autres services, exceptions notées (ClamAV écrit ses signatures, donc pas de `read_only` sur ce volume). Limite mémoire adaptée (mesurer). Le backend **ne dépend pas** de ClamAV pour démarrer (`depends_on` sans condition de santé) : sans antivirus, les fichiers resteront en quarantaine, l'application tourne.
- Variables `CLAMAV_HOST` et `CLAMAV_PORT` dans les `.env.example` concernés.

## 4. Hors périmètre

Pas de table de fichiers, pas de tâche « analyser un fichier » branchée sur un vrai dépôt (lot 2), pas d'écran ni d'endpoint, pas d'e-mails par la file (plus tard), pas de RabbitMQ, pas d'indicateur de santé (lot 2).

## 5. Contrôles avant le compte rendu

- `.\mvnw.cmd verify` vert (avant 619), `ModularityTests` vert.
- Pile locale avec le profil `full` : ClamAV répond à `PING`, EICAR détecté par le test d'intégration.
- Pile de recette locale (projet Compose jetable, comme au lot 1a) : ClamAV démarre, télécharge ses signatures, n'a aucun port publié, joignable depuis le backend ; backend `healthy` même si ClamAV est arrêté ; V13 appliquée avec `agencysuite_owner`. Supprimer ensuite cette pile jetable, et elle seulement.
- `git status` : aucun secret, aucun `.env`, aucun fichier EICAR.

## 6. Compte rendu

`revue/etape6-lot1b-compte-rendu.md` et `revue/etape6-lot1b.diff`. Préciser : sources (protocole clamd, `StreamMaxLength`, image ClamAV), version figée, mémoire mesurée de ClamAV, durée du test d'intégration, choix fait pour la prise en charge en périmètre plateforme, écarts par rapport au plan.

Commit proposé (sans ligne d'attribution) : `feat(shared): PostgreSQL task queue (V13) and ClamAV INSTREAM scanner`.
