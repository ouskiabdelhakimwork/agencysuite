# Étape 5, lot 6b : écrans Demandes, vue en colonnes et liste (frontend Angular)

> Plan rédigé dans le chat projet. À implémenter par Claude Code en suivant `CLAUDE.md`, **après** le commit du lot 6a.
> User story : US-701 (demande avec sa source) ; la vue en colonnes anticipe une partie de US-404.
> Références :
> - API du lot 5.4 (`/api/v1/requests`, `POST /{id}/status`, transitions, `lostReason`, `invalid-status-transition`, `/api/v1/team`) ;
> - écrans des lots 5.5 et 6a et leurs composants partagés (`formatMoney`, `duplicate-dialog`, `confirm-dialog`, `search-box`, `pagination`) ;
> - décision du 29/11/2026 : **vue en colonnes** (une colonne par statut, cartes déplaçables), pour la démonstration commerciale ;
> - décision du 29/11/2026 : **`@angular/cdk`** ajouté au projet pour le glisser-déposer (voir 2.1).
>
> Périmètre : frontend uniquement. Si un besoin d'API manque, arrête-toi et signale-le.

## 1. Objectif

1. **Vue en colonnes** des demandes (Nouvelles, En chiffrage, Devis envoyé, Gagnées, Perdues) avec déplacement des cartes selon les transitions autorisées.
2. **Vue liste** (tableau filtrable) pour chercher et trier, avec bascule entre les deux vues.
3. Fiche demande (création, modification, changement de statut, raison de perte).
4. Onglet **Demandes** de la fiche client et création d'un client depuis le formulaire de demande.

## 2. Décisions de conception

### 2.1 Glisser-déposer : `@angular/cdk`

- Ajoute `@angular/cdk` à la **même version majeure et mineure** qu'Angular (`^22.3.0`), et n'utilise que son module `drag-drop`. Raisons : bibliothèque de l'équipe Angular, publiée avec Angular, prise en charge du RTL (`dir`), listes connectées, sans dépendance supplémentaire. Pas de bibliothèque de Kanban tierce.
- Vérifie qu'elle installe sans dépendance transitive inattendue (`npm ls @angular/cdk`) et note la taille ajoutée au bundle de l'écran dans le compte rendu (la vue doit rester chargée à la demande).

### 2.2 Vue en colonnes

- Route `/requests` (vue par défaut : colonnes) ; `?view=list` pour la liste. Bascule mémorisée dans l'URL.
- Une colonne par statut, dans l'ordre du tableau des transitions. Chaque colonne charge `GET /api/v1/requests?status=<statut>&size=25&sort=-statusChangedAt` ; bouton « Voir plus » en bas de colonne (page suivante). Le total s'affiche dans l'en-tête de colonne.
- Filtres communs au-dessus des colonnes : recherche (`q`), « Mes demandes » (`ownerUserId` = moi), responsable, canal. Ils s'appliquent à toutes les colonnes et vont dans l'URL.
- **Carte** : nom du client, destination, dates (ou note de dates), personnes (adultes + enfants), budget (`formatMoney`), responsable (initiales et nom au survol), canal (icône ou libellé court), ancienneté du statut (« depuis 3 j »). Clic → fiche.
- **Déplacement** :
  - pendant le glisser, seules les colonnes **autorisées** depuis le statut de la carte sont mises en évidence ; les autres refusent le dépôt (`cdkDropListEnterPredicate`) ;
  - dépôt dans « Perdues » : fenêtre de raison (obligatoire) et commentaire facultatif ; « Annuler » remet la carte à sa place ;
  - dépôt dans « Gagnées » : confirmation (« état final »), car le retour en arrière est impossible ;
  - appel `POST /api/v1/requests/{id}/status` avec la `version` de la carte ; **mise à jour optimiste** (la carte bouge tout de suite) et retour à sa place avec le message traduit en cas d'erreur (`invalid-status-transition`, `stale-version` : message + rechargement des deux colonnes concernées) ;
  - sans `crm.write`, les cartes ne sont pas déplaçables (`cdkDragDisabled`).
- **Accessibilité** : le glisser-déposer n'est jamais le seul moyen. Chaque carte a un menu « Changer le statut » (accessible au clavier) qui ne propose que les transitions autorisées, avec les mêmes fenêtres (raison de perte, confirmation de gain).
- Défilement horizontal des colonnes sur un écran étroit ; ordre des colonnes inversé en RTL (naturel avec les propriétés logiques et `dir`).
- La règle des transitions vit dans **un seul** fichier TypeScript, copie exacte du tableau du backend (`RequestStatus.canMoveTo`), avec un test qui vérifie toutes les paires (5 × 5). Le serveur reste la référence.

### 2.3 Vue liste

- Tableau : client, destination, dates, personnes, statut (pastille colorée), responsable, canal, créée le.
- Filtres : les mêmes que les colonnes, plus statut (cases à cocher, plusieurs valeurs → `status` répété) ; tri `-createdAt` (défaut), `-statusChangedAt`, `departureDate` ; pagination de 25 ; état dans l'URL.

### 2.4 Fiche demande

- Routes `/requests/new` (`requiresPermission('crm.write')`, paramètre facultatif `?customerId=`) et `/requests/:id`.
- Formulaire : client (champ de recherche dans les clients **actifs**, avec bouton « Nouveau client » qui ouvre une fenêtre de création rapide : type, nom, téléphone, e-mail, avec le doublon probable du lot 5.5 ; le client créé est sélectionné), canal, source, responsable (annuaire, utilisateur courant par défaut à la création, **obligatoire** à la modification), destination, dates (retour ≥ départ), note de dates, adultes, enfants (au moins une personne), budget (saisie de montant du lot 6a, MAD par défaut), description.
- En-tête : statut, depuis quand, et boutons des **seules transitions autorisées** (mêmes fenêtres qu'en 2.2). Pour une demande perdue : raison et commentaire affichés, bouton « Rouvrir ».
- `stale-version` : saisie gardée, « Recharger ».

### 2.5 Fiche client : onglet Demandes

- Liste des demandes du client (`?customerId=`), statut et dates, bouton « Nouvelle demande » (vers `/requests/new?customerId=…`, masqué si le client est archivé ou sans `crm.write`).

### 2.6 Menu et traductions

- Menu : « Demandes », visible par tout utilisateur d'agence ; idéalement en premier dans la section commerciale.
- Libellés : statuts, raisons de perte, canaux ; couleurs de statut cohérentes entre colonnes, pastilles et liste (variables CSS) ; ancienneté relative avec `Intl.RelativeTimeFormat`.
- FR / AR / EN, parité verte.

## 3. Tests (Vitest)

| Test | Ce qu'il vérifie |
|---|---|
| Transitions | Les 25 paires, identiques au backend |
| Service HTTP demandes | Filtres, `status` répété, corps de changement de statut |
| Vue en colonnes | Chargement par colonne, « Voir plus », filtres dans l'URL ; dépôt refusé sur une colonne non autorisée ; dépôt « Perdues » → fenêtre, annulation remet la carte ; « Gagnées » → confirmation ; erreur serveur → carte remise et message ; pas de glisser sans `crm.write` ; menu clavier avec les seules transitions autorisées |
| Vue liste | Filtres, tri, pagination, URL, bascule de vue |
| Fiche demande | Validations (dates, personnes), responsable par défaut puis obligatoire, budget exact, boutons de transition, raison de perte, réouverture, création rapide de client avec doublon |
| Onglet Demandes du client | Liste, bouton masqué si archivé ou sans permission |

Les tests du glisser-déposer peuvent appeler directement le gestionnaire de dépôt du composant (événement `CdkDragDrop` simulé) plutôt que reproduire la souris dans jsdom.

## 4. Contrôles manuels

1. Créer trois demandes (dont une depuis la fiche d'Atlas Pharma Test, et une avec un client créé dans la fenêtre rapide).
2. En colonnes : déplacer Nouvelle → En chiffrage → Devis envoyé ; essayer Nouvelle → Gagnées (refusé) ; déposer en Perdues (raison), annuler une fois puis valider ; rouvrir depuis la fiche.
3. Même déplacement au clavier par le menu de la carte.
4. Deux onglets du navigateur : déplacer la même carte dans les deux → message de conflit, colonnes rechargées.
5. Interface en arabe : colonnes de droite à gauche, glisser-déposer correct, montants lisibles.
6. Compte ACCOUNTANT : colonnes visibles, cartes non déplaçables, aucun bouton d'écriture.
7. Démonstration : avec une dizaine de demandes fictives, la vue est-elle lisible et convaincante ? Noter les remarques.

## 5. Hors périmètre

Devis et passage automatique en « Devis envoyé » (étape 6), conversion en dossier, opportunités et montants du pipeline (US-404 complet), tâches et relances, ordre manuel des cartes dans une colonne.

## 6. Compte rendu

`revue/etape5-lot6b-compte-rendu.md` et `revue/etape5-lot6b.diff` (`git add -N frontend` puis `git diff -- frontend`), au format habituel, avec la taille ajoutée par `@angular/cdk`. Commit proposé, sans ligne d'attribution :

```
feat(frontend): customer requests board and list with allowed-transition drag and drop (US-701)
```
