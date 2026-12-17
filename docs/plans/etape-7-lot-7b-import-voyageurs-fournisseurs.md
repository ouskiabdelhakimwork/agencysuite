# Étape 7, lot 7b — Import des voyageurs et des fournisseurs (serveur)

Date : 17 décembre 2026. Références : US-302, US-303 ; plan du lot 7a (`etape-7-lot-7a-import-clients.md`, § 3 à 8 et § 11) qui **reste la règle commune** ; ADR-41 (doublons signalés) ; RG-14 (date et lieu de naissance sous `identity.read`) ; modèle de données § 4 et § 5. Base : `3fd28a1`.

Serveur seulement. On **réutilise le moteur du 7a** (dépôt, antivirus, lecture, correspondance, aperçu, confirmation, paquets, purge, journal) : ce lot ajoute deux types de fiches et règle trois points laissés par le 7a2. Si le moteur doit être généralisé (aujourd'hui pensé pour `CUSTOMER`), le faire proprement par un petit contrat par type de fiche (colonnes, conversion d'une ligne, doublons, création) plutôt que par des `if` sur le type. Si le diff dépasse ce qu'une revue peut lire, **proposer un découpage avant de coder** (par exemple 7b1 voyageurs + points du 7a2, 7b2 fournisseurs).

Règles du `CLAUDE.md` inchangées.

## 0. À vérifier avant de coder (et me dire en quelques lignes)

1. Ce que `crm` et `supplier` exposent aujourd'hui, et les interfaces publiques étroites à ajouter (`TravelerImportApi` dans `crm`, `SupplierImportApi` dans `supplier`), sur le modèle de `CustomerImportApi` : valider, chercher les doublons, créer, avec un résultat plutôt qu'une exception. Aucune classe interne ouverte.
2. `dataexchange` dépendra de `shared`, `crm`, `iam` et `supplier` (autorisé par l'ADR : `dataexchange` → modules socle).
3. **Dates Excel** : comment le lecteur du 7a1 rend une cellule date (numéro de série) ; la fonction de POI qui convertit un numéro de série en date en tenant compte du système 1900 ou 1904 du classeur (vérifier son nom exact dans la version 6.0.1) ; où lire l'indicateur 1904 en lecture en flux.
4. **Connexions** (point du 7a2) : comment `TaskQueue` règle la concurrence par type de tâche, et pourquoi une tâche d'application tient 2 connexions.

Si un point contredit le plan, s'arrêter et proposer.

## 1. Voyageurs (`TRAVELER`)

- **Champs** : nom, prénom, nom en arabe, prénom en arabe, sexe, date de naissance, lieu de naissance, nationalité, e-mail, téléphone, régime alimentaire, contact d'urgence (nom, téléphone), notes, **client de rattachement** (facultatif).
- **Mêmes règles que la saisie** : la ligne devient la requête de création de l'API, validée comme elle. Au moins un nom (latin ou arabe), comme à la saisie.
- **Date et lieu de naissance (RG-14)** : sans `identity.read`, l'enregistrement d'une correspondance qui associe une colonne à ces champs est refusé (400 `import-field-not-allowed`, champs en codes). Le gérant a la permission, mais la règle doit tenir si `data.import` est un jour donnée à un autre rôle. Les valeurs de ces champs n'apparaissent dans l'aperçu que pour qui a `identity.read`.
- **Dates** :
  - cellule numérique d'Excel : numéro de série converti par POI selon le système du classeur (1900 ou 1904) ;
  - texte : `jj/mm/aaaa` ou `aaaa-mm-jj` seulement ; tout autre format est une erreur sur le champ (`invalid-date-format`), **jamais deviné** (`03/04/2001` n'est jamais lu en mois/jour) ;
  - date future ou avant 1900 : erreur (même règle que la saisie si elle existe, sinon la signaler).
- **Nationalité** : code ISO alpha-2 ou nom du pays en français, anglais ou arabe (comme le pays d'un client) ; un code alpha-3 (`MAR`) aussi, converti.
- **Sexe** : code ou libellé dans les trois langues (`F`, `M`, `Femme`, `ذكر`…).
- **Client de rattachement** : désigné par son **e-mail ou son ICE**, correspondance exacte après normalisation, dans l'agence ; inconnu → erreur sur le champ (`unknown-customer`) ; client archivé → erreur (`customer-archived`) ; plusieurs clients possibles → erreur (`ambiguous-customer`). Jamais par le nom.
- **Doublons** : même règle qu'à la saisie (même nom et même date de naissance, ou même e-mail, ou même téléphone ; le nom seul ne suffit pas), avec la base et dans le fichier. L'aperçu montre le voyageur existant **sans sa date de naissance** pour qui n'a pas `identity.read`.
- **Modèle** `.xlsx` des voyageurs : comme celui des clients (feuille « Instructions », listes déroulantes, colonnes date en texte `jj/mm/aaaa` conseillé).

## 2. Fournisseurs (`SUPPLIER`)

- **Champs** : type, nom, ICE, e-mail, téléphone, nom du contact, adresse, ville, pays, devise par défaut (code ISO 4217), conditions de paiement, notes.
- Mêmes règles que la saisie ; type par code ou libellé dans les trois langues ; devise : code ISO seulement (`EUR`, `MAD`…), validé comme dans l'API.
- **Doublons** : même règle qu'à la saisie (ICE, e-mail ou téléphone), avec la base et dans le fichier.
- **Modèle** `.xlsx` des fournisseurs.
- Les prestations et tarifs ne sont pas importés (US-306, P2).

## 3. Points laissés par le lot 7a2

1. **`createdBy`** (identifiant de l'auteur du dépôt) dans toutes les réponses d'import, pour que l'écran du 7d masque « Choisir les colonnes » et « Confirmer » aux autres gérants.
2. **Test de la branche `import-row-failed`** (exception imprévue sur une seule ligne : la ligne passe en erreur, les autres continuent, rien n'est perdu).
3. **Connexions** : une tâche d'application ne doit pas garder une connexion pendant tout son paquet en plus de celle de chaque ligne. Retirer la transaction englobante (chaque ligne garde sa propre transaction), **et** limiter l'application à une tâche à la fois si `TaskQueue` le permet par type. Dire dans le compte rendu combien de connexions un import tient au plus, et laisser la taille du pool Hikari inchangée (à régler avec la production).

## 4. Journal

Mêmes actions qu'au 7a (`IMPORT_STARTED`, `IMPORT_REJECTED`, `IMPORT_APPLIED`, `IMPORT_FAILED`, `IMPORT_CANCELLED`, `IMPORT_EXPIRED`), avec le type de fiche dans les détails. Jamais de nom de fichier ni de valeur.

## 5. Tests

- **Voyageurs** : chaque champ en erreur avec son code ; dates en numéro de série (système 1900 **et** 1904), en texte aux deux formats permis, formats refusés (`03/04/01`, `3 avril 2001`, `04/03/2001` lu seulement en jour/mois) ; nationalité par code alpha-2, alpha-3 et nom ; noms arabes ; client de rattachement par e-mail et par ICE, inconnu, archivé, ambigu ; doublons base et fichier ; correspondance avec date de naissance refusée sans `identity.read` ; aperçu sans date de naissance pour qui n'a pas `identity.read`.
- **Fournisseurs** : types en trois langues, devise invalide, doublons base et fichier.
- **Isolation** : un client de rattachement d'une autre agence est « inconnu » ; un doublon n'est jamais cherché chez une autre agence ; l'agence B ne voit aucun import de A.
- **Points du 7a2** : `createdBy` dans les réponses ; branche `import-row-failed` ; nombre de connexions tenues par une application (test ou mesure documentée).
- `ModularityTests` vert : `dataexchange` → `shared`, `crm`, `iam`, `supplier` ; `crm` et `supplier` ne dépendent pas de `dataexchange`.

## 6. Contrôles avant le compte rendu

Tests ciblés pendant le lot ; `verify` complet si la mémoire le permet, sinon la CI fait foi. Relecture par l'agent `reviewer`. Pas de parcours sur la pile réelle (prévu au 7d).

## 7. Compte rendu et commit

`revue/etape7-lot7b-compte-rendu.md` et `revue/etape7-lot7b.diff` : contrats ajoutés pour le 7d (types de fiche, champs, codes d'erreur de ligne), fonction de date retenue et sa source, nombre de connexions, écarts au plan.

Commit proposé, sans ligne d'attribution : `feat(dataexchange): import travelers and suppliers (US-302, US-303)`.

## 8. Corrections du 17/12/2026

En cas de contradiction avec les sections précédentes, cette section l'emporte.

**Décisions** :
- **Noms d'un voyageur** : mêmes règles que la saisie, donc **nom et prénom latins obligatoires** ; noms arabes facultatifs (remplace « au moins un nom (latin ou arabe) » du § 1).
- **`identity.read` dans les tâches** : aucun paramètre de contournement entre `dataexchange` et `crm`. La tâche reconstruit le contexte de l'auteur (`UserContext` avec ses permissions, lues par `IamApi` au début de chaque exécution, comme la vérification de `data.import`), et `crm` contrôle `identity.read` comme pour une requête HTTP, sans changer sa règle. Si `UserContext` ne peut pas être ouvert proprement dans une tâche : s'arrêter et proposer.
- **Exemples de colonnes** : sans `identity.read`, **aucun** exemple de colonne d'un import de voyageurs n'est renvoyé.
- **Connexions** : option dans `shared.tasks` pour traiter les lignes hors transaction, la fin du paquet restant atomique avec le passage à `DONE` ; pas de limite par type de tâche. Tests et nombre de connexions dans le compte rendu.
- **Dates numériques** : seules les cellules au **format date** sont converties (système 1900 ou 1904 du classeur) ; un nombre simple donne `invalid-date-format`. Tests : 1900, 1904, nombre simple.

**Découpage** :
- **7b1** : moteur généralisé, voyageurs, points du 7a2. Commit : `feat(dataexchange): import travelers (US-302, US-303)`. Compte rendu : `revue/etape7-lot7b1-compte-rendu.md` et `revue/etape7-lot7b1.diff`.
- **7b2** : fournisseurs. Commit : `feat(dataexchange): import suppliers (US-302, US-303)`. Compte rendu : `revue/etape7-lot7b2-compte-rendu.md` et `revue/etape7-lot7b2.diff`.
