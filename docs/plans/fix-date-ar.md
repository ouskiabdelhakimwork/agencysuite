# Correctif — Format des dates en arabe

Date : 14 décembre 2026. Références : ADR-16 (i18n FR/AR/EN, RTL), revue du lot 3b de l'étape 6 (§ 8.10 du compte rendu), `frontend/src/app/core/i18n/locale-data.ts`.

Frontend seulement. **Aucune modification du backend.** Petit lot : si l'inventaire (§ 3) montre plus d'une trentaine d'endroits à changer, ou un cas que ce plan ne prévoit pas, s'arrêter et le dire **avant** de coder.

Règles inchangées : outil d'édition seulement, jamais de script qui réécrit un fichier ; aucune donnée réelle ; captures avec mes comptes fictifs (je saisis les mots de passe) ; pas de commit sans mon accord.

## 1. Le problème

`DATE_TIME_FORMAT = 'short'` avec la locale Angular `ar` donne en arabe un affichage du type « 4:14 .2026/12/14 م » :
- les morceaux de la date sont séparés par des marques de direction (RLM) de la locale `ar`, donc dans une page de droite à gauche, l'année passe devant ;
- l'heure est sur 12 heures avec « ص / م », et la ponctuation se retrouve au mauvais endroit ;
- une ligne de tableau ne se lit plus d'un coup d'œil.

## 2. Décision (14/12/2026)

| Langue | Date et heure | Date seule |
|---|---|---|
| Français | `14/12/2026 16:14` | inchangé (`mediumDate`, ex. `10 juil. 2027`) |
| Arabe | **`14/12/2026 16:14`** (identique au français) | **`10/07/2027`** (chiffres latins, isolé LTR, pas de mois en lettres) |
| Anglais | inchangé (format `short` en-US) | inchangé (`mediumDate`, ex. `Jul 10, 2027`) |

**Correction du 14/12/2026 : option 1 retenue, seul l'arabe change pour la date seule ; le français et l'anglais gardent le mois en lettres.**

- Arabe : **chiffres latins** (comme les montants et les tailles), **jour/mois/année**, **24 heures**, pas de « ص / م ». C'est l'usage courant au Maroc sur les documents commerciaux. **À confirmer avec l'agence pilote** (question d'atelier).
- La date est un bloc **isolé de gauche à droite** : dans une page arabe, elle reste « 14/12/2026 16:14 », à sa place dans la ligne, sans casser l'ordre du texte autour.
- Pas de nom de mois dans ce lot. Si un écran affiche aujourd'hui un mois en toutes lettres, le signaler dans le compte rendu sans le changer.
- Le fuseau horaire reste celui du navigateur : le `TODO` existant sur le fuseau de l'agence est **hors lot**.

## 3. Inventaire d'abord

Lister dans le compte rendu tous les affichages de date du frontend : `| date`, `DATE_TIME_FORMAT`, `formatDate`, `toLocale*String`, `Intl.DateTimeFormat`. Pour chacun, indiquer l'écran et le format actuel. Les champs de saisie de date (`<input type="date">`) sont **hors lot** : c'est le navigateur qui les affiche.

## 4. Réalisation attendue

- **Un seul point central** dans `core/i18n/` qui formate une date selon la langue courante et le mode (`dateTime` ou `date`). Il suit le changement de langue sans rechargement, comme `BytesPipe`.
- **Un seul composant d'affichage**, par exemple `<app-date-time [value]="…" mode="date">`, qui rend un `<time>` :
  - avec l'attribut `datetime` en ISO 8601 ;
  - avec `dir="ltr"` (isolé du texte autour) ;
  - avec la date formatée.
- Si un endroit ne peut afficher qu'une chaîne (attribut, `title`, message traduit avec paramètre), utiliser la fonction centrale et le justifier dans le compte rendu.
- Remplacer tous les affichages de l'inventaire. **Supprimer `DATE_TIME_FORMAT`** une fois qu'il n'est plus utilisé : il ne doit rester qu'une manière de faire.
- Ne pas toucher au tri ni aux filtres par date : seul l'affichage change.

## 5. Tests (Vitest)

- Fonction centrale : FR, AR, EN ; modes `dateTime` et `date` ; minuit, midi, 23:59 ; jours et mois à un chiffre (`05/03/2026 09:07`) ; valeur nulle ou invalide (« — », comme ailleurs) ; aucun caractère de contrôle bidirectionnel dans le texte produit.
- Changement de langue : l'affichage suit sans recharger.
- Composant : `<time>` avec `datetime` ISO et `dir="ltr"`.
- Les tests d'écrans existants qui vérifiaient une date sont adaptés, pas supprimés.
- Parité des traductions, `prettier --check` propre, `npm test`, `npm run build`.

## 6. Contrôle à la main

Sur la pile locale, en arabe puis en français, à 1366 px et 360 px : Documents (liste et corbeille), journal d'activité, liste et fiche des demandes, fiche client. Captures avant/après de deux écrans au moins dans `revue/fix-date-ar/`.

## 7. Compte rendu et commit

`revue/fix-date-ar-compte-rendu.md` et `revue/fix-date-ar.diff` : inventaire, choix faits, écarts, captures.

Commit proposé, sans ligne d'attribution : `fix(frontend): readable date and time format in Arabic`.
