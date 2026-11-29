# Étape 5, lot 5 : écrans Clients, Contacts et Voyageurs (frontend Angular)

> Plan rédigé dans le chat projet. À implémenter par Claude Code en suivant `CLAUDE.md`.
> User story : US-401 (fiche client particulier ou entreprise) et fiche voyageur.
> Références :
> - API des lots 5.1 (clients, contacts), 5.2 (voyageurs, date et lieu de naissance protégés, liens), 5.4 (`GET /api/v1/team`) et du correctif `validation-failed` ;
> - écrans de l'étape 3, lot 6 (utilisateurs et journal) : **modèle à suivre** pour l'organisation des fichiers, les composants, le style, les services HTTP, les tests ;
> - ADR-16 (i18n FR/AR/EN, RTL), ADR-37 (OIDC), conventions frontend de `CLAUDE.md` ;
> - décisions du 28/11/2026 : écrans pensés pour l'**ordinateur** (tablette et téléphone utilisables, sans optimisation) ; un seul plan, un seul développeur.
>
> Périmètre : **frontend uniquement**. Aucun changement du backend. Si un besoin d'API manque, **arrête-toi et signale-le** au lieu de modifier le backend.

## 1. Objectif

1. Liste et fiche **client**, avec onglets Informations, Contacts (entreprises) et Voyageurs.
2. Liste et fiche **voyageur**, avec la date et le lieu de naissance masqués sans `identity.read`, et les clients rattachés.
3. Alerte de **doublon probable** à la création et à la modification (clients et voyageurs).
4. Conflit de version (`stale-version`) géré sans perdre la saisie.
5. Nom du responsable affiché grâce à l'annuaire de l'équipe.
6. Libellés du journal d'audit pour **toutes** les actions ajoutées à l'étape 5.

## 2. Décisions de conception (à respecter)

### 2.1 Organisation

- Reprends exactement l'organisation des écrans de l'étape 3, lot 6 : même découpage en dossiers par fonctionnalité, mêmes conventions de composants (`standalone`, signaux, `ChangeDetectionStrategy` utilisée dans le projet), même façon d'écrire les services HTTP et les tests. N'introduis **aucune** nouvelle bibliothèque d'interface, de formulaires ou d'état.
- Deux fonctionnalités : `customers` et `travelers`. Le code partagé (fenêtre de doublon, affichage du responsable, pagination, champ de recherche) va là où le projet range déjà les composants partagés.
- Types TypeScript écrits à la main pour les réponses de l'API, au plus près des DTO Java. La génération du client depuis OpenAPI reste dans la dette.

### 2.2 Routes, menu et accès

- Routes : `/customers`, `/customers/new`, `/customers/:id`, `/travelers`, `/travelers/new`, `/travelers/:id`, sous le garde `authGuard` existant. **Pas** de `requiresModule` (CRM au socle) ; **pas** de `requiresPermission` sur la lecture.
- `/customers/new` et `/travelers/new` : garde `requiresPermission('crm.write')`.
- Menu : entrées « Clients » et « Voyageurs », visibles par tout utilisateur d'agence.
- Boutons d'écriture (Nouveau, Modifier, Archiver, Restaurer, contacts, rattachements) **masqués** sans `crm.write`. Le serveur reste la vraie barrière : un 403 inattendu affiche le message traduit habituel.

### 2.3 Listes

- Champ de recherche : appel déclenché après une courte pause de saisie (300 ms) et annulation de l'appel précédent ; recherche vide = liste complète.
- Filtres :
  - clients : type (particulier, entreprise), responsable (liste tirée de `/api/v1/team`), onglets « Actifs » / « Archivés » (`archived=false|true`) ;
  - voyageurs : onglets « Actifs » / « Archivés ».
- Tri par défaut : nom. Tri secondaire proposé : « Derniers créés », « Derniers modifiés ».
- Pagination de 25 lignes, avec le total.
- **État dans l'URL** (`?q=&type=&ownerUserId=&archived=&page=&sort=`) : un retour arrière ou un lien partagé retrouve la même liste.
- Clic sur une ligne → fiche.
- Colonnes clients : nom, type, ville, téléphone, e-mail, responsable. Voyageurs : nom, prénom, nom en arabe, nationalité, téléphone, e-mail.

### 2.4 Fiche client

- En-tête : nom, type, responsable, bandeau « Client archivé » avec « Restaurer » si archivé.
- Onglet **Informations** : lecture, puis mode édition (bouton « Modifier »). Champs ICE, IF, RC affichés et saisissables **seulement pour une entreprise** ; passer d'entreprise à particulier avertit que ICE, IF et RC seront effacés, et le 409 `customer-has-contacts` affiche son message.
- Onglet **Contacts** (entreprises seulement) : liste avec le principal en premier ; ajout, modification, suppression (fenêtre de confirmation existante, jamais `window.confirm`) ; case « Contact principal ».
- Onglet **Voyageurs** : voyageurs rattachés (`GET /api/v1/travelers?customerId=…`), bouton « Rattacher un voyageur » (recherche dans les voyageurs, puis `PUT …/customers/{customerId}`), bouton « Détacher », bouton « Créer le voyageur à partir du client » (ouvre `/travelers/new` prérempli : pour un particulier, le nom est découpé au premier espace en nom / prénom, **à vérifier par l'utilisateur** ; e-mail et téléphone repris ; rattachement automatique au client).
- Archiver : fenêtre de confirmation.

### 2.5 Fiche voyageur

- Champs latins et arabes. Les champs arabes sont saisis et affichés en `dir="rtl"`, **quelle que soit** la langue de l'interface.
- **Date et lieu de naissance** :
  - avec `identity.read` : affichés et modifiables ;
  - sans : affichés « Masqué » quand `birthDateHidden` ou `birthPlaceHidden` vaut `true`, « — » sinon ; champs désactivés dans le formulaire et **jamais envoyés** (le serveur refuserait par un 403) ;
  - la permission se lit dans `CurrentUserService`, comme pour les autres écrans.
- Nationalité : liste des pays (codes ISO alpha-2), libellés dans la langue de l'interface (`Intl.DisplayNames`), Maroc en tête.
- Clients rattachés : liste avec lien vers la fiche, « Rattacher un client » et « Détacher » ; un 409 `customer-archived` affiche son message.

### 2.6 Doublon probable

- Sur un 409 `possible-duplicate` (clients et voyageurs, création et modification) : fenêtre listant les `candidates` (nom, critères communs traduits : e-mail, téléphone, ICE, nom et date de naissance), avec pour chacun « Ouvrir cette fiche » (nouvel onglet du navigateur, la saisie en cours est gardée) et un bouton global « Enregistrer quand même » qui renvoie la même requête avec `confirmDuplicate: true`.
- La date de naissance n'est jamais affichée dans cette fenêtre (le serveur ne la renvoie pas).

### 2.7 Conflit de version

- Sur un 409 `stale-version` : message traduit « La fiche a été modifiée par quelqu'un d'autre » avec un bouton « Recharger ». **Le formulaire garde la saisie** tant que l'utilisateur n'a pas cliqué ; recharger remplace la saisie par la fiche à jour.

### 2.8 Erreurs et formats

- Erreurs : toujours par `problemDetail()` existant (détail affiché seulement pour les types `urn:agencysuite:problem:`).
- Téléphones : affichés tels que renvoyés (E.164), isolés en gauche-à-droite (`dir="ltr"` ou `<bdi>`) dans l'interface arabe ; même règle pour l'ICE, les e-mails et les dates.
- Dates : `DatePipe` avec les locales déjà enregistrées.

### 2.9 Responsable

- Service `team` qui charge `/api/v1/team` une fois par session (et à la demande après une erreur) ; affichage du `fullName`, ou « Utilisateur inconnu » si l'identifiant n'est pas dans l'annuaire (utilisateur désactivé) ; « — » si `fullName` est vide.
- Le champ responsable du formulaire client propose les membres de l'annuaire ; par défaut, l'utilisateur courant à la création.

### 2.10 Journal d'audit

Ajoute à `AUDIT_ACTIONS` et aux trois fichiers de traduction : `CUSTOMER_ARCHIVED`, `CUSTOMER_RESTORED`, `TRAVELER_ARCHIVED`, `TRAVELER_RESTORED`, `SUPPLIER_ARCHIVED`, `SUPPLIER_RESTORED`, `PRODUCT_ARCHIVED`, `PRODUCT_RESTORED`, `REQUEST_STATUS_CHANGED`. Si l'écran du journal affiche un lien vers l'objet, ajoute le lien pour `CUSTOMER` et `TRAVELER` seulement (fournisseurs et demandes au lot 6).

### 2.11 Traductions

- Toutes les chaînes dans `fr.json`, `ar.json`, `en.json` ; le test de parité des clés existant doit rester vert.
- Libellés des enums (types de client, sources, sexe, critères de doublon) dans les traductions ; une valeur inconnue reçoit un libellé neutre, jamais le code brut.
- L'arabe est une première version, à faire relire (jalon externe déjà prévu).

## 3. Tests (Vitest)

| Test | Ce qu'il vérifie |
|---|---|
| Services HTTP clients, contacts, voyageurs, équipe | Paramètres de liste (q, filtres, page, tri), corps envoyés, `confirmDuplicate`, `version` |
| Liste clients | Recherche avec pause et annulation, filtres et onglets, état dans l'URL, pagination, bouton « Nouveau » masqué sans `crm.write` |
| Fiche client | Champs ICE/IF/RC selon le type, onglet Contacts seulement pour une entreprise, contact principal, bandeau archivé, boutons masqués sans `crm.write` |
| Doublon | Fenêtre sur 409 `possible-duplicate`, critères traduits, « Enregistrer quand même » renvoie avec `confirmDuplicate: true` |
| Conflit de version | La saisie est gardée, « Recharger » la remplace |
| Fiche voyageur | Date et lieu « Masqué » et champs désactivés sans `identity.read`, jamais envoyés ; affichés et envoyés avec la permission ; champs arabes en RTL |
| « Créer le voyageur à partir du client » | Préremplissage et rattachement automatique |
| Journal | Libellés des 9 nouvelles actions |
| Traductions | Parité des clés FR/AR/EN (test existant) |

## 4. Contrôles manuels (développeur, dans le navigateur)

1. En français, créer un client entreprise, deux contacts, changer le principal ; créer un second client avec le même téléphone → fenêtre de doublon, « Enregistrer quand même ».
2. Archiver puis restaurer un client ; le journal affiche les libellés traduits.
3. Depuis un client particulier, « Créer le voyageur à partir du client » → voyageur prérempli et rattaché.
4. Passer l'interface en **arabe** : menus et tableaux en RTL, téléphones et ICE lisibles de gauche à droite, nom arabe du voyageur correct.
5. Ouvrir la même fiche dans deux onglets, modifier dans le premier puis dans le second → message de conflit, saisie gardée, « Recharger ».
6. Retirer `identity.read` au rôle MANAGER dans psql (commandes du lot 5.2) → date et lieu « Masqué », champs désactivés ; remettre la permission.
7. Avec un compte ACCOUNTANT : listes et fiches visibles, aucun bouton d'écriture.
8. Navigateur étroit (≈ 800 px) : écrans utilisables, tableaux défilants.

## 5. Hors périmètre

Écrans fournisseurs, catalogue, tarifs et demandes (lot 6), onglet « Demandes » de la fiche client (lot 6), historique complet du client (US-402), fusion de doublons (US-403), import Excel (étape 7), pièces d'identité et OCR (étape 4), optimisation mobile, recherche globale.

## 6. Compte rendu attendu

Dans `revue/etape5-lot5-compte-rendu.md` et `revue/etape5-lot5.diff` (`git add -N frontend` puis `git diff -- frontend`) :
- build (`ng build`), lint s'il existe, tests Vitest (avant / après) ;
- fichiers créés et modifiés ;
- écarts au plan et pourquoi, et tout besoin d'API manquant (sans modifier le backend) ;
- points à valider, en particulier les traductions arabes ;
- contrôles manuels de la section 4 ;
- contrôle des secrets et des données (données fictives uniquement) ;
- message de commit proposé, sans ligne d'attribution :

```
feat(frontend): customers, contacts and travelers screens with duplicate warning and protected identity fields
```
