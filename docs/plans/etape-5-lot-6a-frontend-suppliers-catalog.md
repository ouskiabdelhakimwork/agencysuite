# Étape 5, lot 6a : écrans Fournisseurs, Prestations et Tarifs (frontend Angular)

> Plan rédigé dans le chat projet. À implémenter par Claude Code en suivant `CLAUDE.md`.
> User story : US-601 (fournisseurs et prestations avec tarifs par saison et base, dans la devise du fournisseur).
> Références :
> - API du lot 5.3 (`/api/v1/suppliers`, `/api/v1/products`, `/api/v1/products/{id}/rates`, `Money` en chaîne, `LocalizedText`, `rate-overlap`, `supplier-archived`, `product-archived`) ;
> - **écrans du lot 5.5 (clients et voyageurs) : modèle à suivre**, et composants partagés de `core/ui/` (`search-box`, `pagination`, `duplicate-dialog`, `field-error`, `notice`, `confirm-dialog`) ;
> - piège Angular 22 relevé au lot 5.5 : un composant enfant qui lit l'état d'un formulaire doit suivre `control.events` (comme `FieldError`).
>
> Périmètre : **frontend uniquement**, aucune nouvelle dépendance. Si un besoin d'API manque, arrête-toi et signale-le.

## 1. Objectif

1. Liste et fiche **fournisseur**, avec doublon probable, archivage et onglet **Prestations**.
2. Fiche **prestation** : nom et description en FR / AR / EN, tarifs groupés par base.
3. Saisie des **tarifs** : période, base, montant exact en chaîne dans la devise du contrat, message clair en cas de chevauchement.

## 2. Décisions de conception

### 2.1 Routes, menu, accès

- Routes : `/suppliers`, `/suppliers/new`, `/suppliers/:id`, `/products/:id`, sous `authGuard`, sans `requiresModule` (socle).
- `/suppliers/new` : `requiresPermission('supplier.write')`.
- Menu : entrée « Fournisseurs », visible par tout utilisateur d'agence.
- Écriture (fournisseur, prestation, tarif) : boutons masqués sans **`supplier.write`** (et non `crm.write`).

### 2.2 Liste des fournisseurs

- Recherche (300 ms), filtres type et ville (champ texte), onglets « Actifs » / « Archivés », tri nom / derniers créés / derniers modifiés, pagination de 25, état dans l'URL (mêmes règles qu'au lot 5.5).
- Colonnes : nom, type, ville, pays, devise, téléphone, nombre de prestations (`productCount`).

### 2.3 Fiche fournisseur

- Onglet **Informations** : lecture puis édition ; type, nom, ICE (15 chiffres, facultatif), contact, e-mail, téléphone, adresse, ville, pays (liste du lot 5.5), **devise par défaut** (liste courte en tête : MAD, EUR, USD, SAR, TRY, GBP ; puis toutes les devises ISO connues du navigateur via `Intl.supportedValuesOf('currency')`, libellés `Intl.DisplayNames`), conditions de paiement, notes.
- Changer la devise par défaut : texte d'aide « Les tarifs existants gardent leur devise. »
- Doublon probable (ICE, e-mail, téléphone) : `duplicate-dialog` du lot 5.5.
- Bandeau « Fournisseur archivé » + « Restaurer ».
- Onglet **Prestations** : liste des prestations du fournisseur (`GET /api/v1/products?supplierId=…&supplierArchived=…` selon l'état du fournisseur), onglets « Actives » / « Archivées », bouton « Nouvelle prestation » (refusé par le serveur si le fournisseur est archivé : afficher le message `supplier-archived`, et masquer le bouton dans ce cas).

### 2.4 Fiche prestation

- En-tête : nom dans la langue de l'interface, **repli** sur une autre langue disponible (ordre : langue de l'interface, puis fr, en, ar) ; type ; lien vers le fournisseur.
- Formulaire : type ; **nom** en trois champs (FR, AR en `dir="rtl"`, EN), au moins un obligatoire (message de validation clair) ; description en trois zones de texte ; conditions d'annulation (texte interne).
- Helper partagé `localizedText(text, lang)` pour ce repli, réutilisable aux étapes suivantes.
- Archiver / restaurer avec confirmation ; bandeau « Prestation archivée ».

### 2.5 Tarifs

- Tableau groupé par **base** (Single, Double, Triple, Quadruple, Par personne, Par unité), trié par date de début ; colonnes : période (du … au …), libellé, montant et devise.
- Filtre « Valables le » (date) → paramètre `on`. Onglets « Actifs » / « Archivés ».
- Ajout et modification dans une fenêtre ou une ligne d'édition :
  - base, date de début, date de fin (fin ≥ début, contrôle dans le navigateur), libellé ;
  - **montant** : champ texte, décimales selon la devise (`Intl.NumberFormat(...).resolvedOptions().maximumFractionDigits`), jamais converti en `number` : la chaîne saisie est envoyée telle quelle (point décimal ; une virgule saisie est remplacée par un point avant l'envoi) ;
  - devise : celle du fournisseur par défaut, modifiable.
- Affichage des montants : `Intl.NumberFormat` dans la langue de l'interface **à partir de la chaîne** (découpage en partie entière et décimale, sans passer par un `number` qui perdrait la précision au-delà de 15 chiffres) ; montant isolé en gauche-à-droite dans l'interface arabe. Prévois un helper `formatMoney({amount, currency}, lang)` réutilisable (devis, factures).
- Conflit `rate-overlap` : message traduit « Cette période chevauche le tarif du … au … » avec mise en évidence de la ligne en conflit (`conflictingRateId`).
- `product-archived`, `stale-version`, `validation-failed` (raison `TOO_MANY_DECIMALS` traduite) : messages habituels.
- Archiver un tarif : confirmation ; restaurer : le 409 `rate-overlap` s'affiche comme ci-dessus.

### 2.6 Traductions

- Libellés des types de fournisseurs, types de prestations, bases ; nouveaux messages d'erreur ; tout en FR / AR / EN, parité verte.
- Vocabulaire : « Prestation » (comme le journal), « Tarif », « Base » ; en arabe « خدمة » pour prestation (lot 5.5), à faire relire.

## 3. Tests (Vitest)

| Test | Ce qu'il vérifie |
|---|---|
| Services HTTP fournisseurs, prestations, tarifs | Paramètres, corps, `confirmDuplicate`, `version`, `on`, montant en chaîne |
| `formatMoney` et saisie du montant | Formats FR / AR / EN, MAD / EUR / JPY / TND, aucun passage par `number`, virgule → point, trop de décimales refusées |
| `localizedText` | Repli de langue |
| Liste fournisseurs | Recherche, filtres, onglets, URL, pagination, « Nouveau » masqué sans `supplier.write` |
| Fiche fournisseur | Doublon, archivage, onglet Prestations, bouton masqué si archivé ou sans permission |
| Fiche prestation | Au moins une langue, champ arabe RTL, repli du titre |
| Tarifs | Groupement par base, filtre `on`, chevauchement avec ligne mise en évidence, décimales, devise par défaut du fournisseur |

## 4. Contrôles manuels

1. Créer « Riad Atlas Test » en EUR, une prestation avec nom FR et AR, deux tarifs Double sans chevauchement, puis un troisième en chevauchement → message et ligne mise en évidence.
2. Saisir `95,50` → envoyé `95.50` ; `95.555` → refusé.
3. Interface en arabe : montants lisibles, nom arabe correct, tableau en RTL.
4. Archiver le fournisseur : bouton « Nouvelle prestation » masqué ; restaurer.
5. Compte ACCOUNTANT : tout est lisible, aucun bouton d'écriture.

## 5. Hors périmètre

Demandes (lot 6b), prix de vente et marge, allotements, import Excel des grilles, contrats en fichiers.

## 6. Compte rendu

`revue/etape5-lot6a-compte-rendu.md` et `revue/etape5-lot6a.diff` (`git add -N frontend` puis `git diff -- frontend`), au format habituel. Commit proposé, sans ligne d'attribution :

```
feat(frontend): suppliers, products and seasonal rates screens with exact money input
```
