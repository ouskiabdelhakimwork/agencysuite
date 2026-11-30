# Étape 5, correctif transverse : erreurs de validation par champ et contrôle immédiat des téléphones

> Plan rédigé dans le chat projet. À implémenter par Claude Code en suivant `CLAUDE.md`, **avant** le lot 6b.
> Origine : contrôle manuel du lot 6a (29/11/2026). Un téléphone à 12 chiffres a été refusé par le serveur avec « Un ou plusieurs champs sont manquants ou invalides. », sans dire quel champ. Dette notée dès le lot 5.1 (écart 8).
> Décision du 29/11/2026 : le téléphone doit être signalé **pendant la saisie**, comme l'ICE.
> Périmètre : **backend (`shared/web`) et frontend**. Aucune migration.

## 1. Objectif

1. Le serveur indique **quels champs** sont refusés, avec un **code** stable, sans jamais renvoyer la valeur reçue.
2. L'écran affiche le message traduit **sous le champ concerné**.
3. Les champs téléphone sont vérifiés **dans le navigateur** pendant la saisie, avec une règle simple ; le serveur (libphonenumber) reste la référence.

## 2. Backend

### 2.1 Forme de la réponse

Les réponses 400 `urn:agencysuite:problem:validation-failed` produites par la validation des corps et des paramètres gagnent une propriété **`errors`** :

```json
{
  "type": "urn:agencysuite:problem:validation-failed",
  "title": "Données invalides",
  "status": 400,
  "detail": "Un ou plusieurs champs sont manquants ou invalides.",
  "errors": [
    { "field": "phone", "code": "INVALID_PHONE" },
    { "field": "name.fr", "code": "TOO_LONG" },
    { "field": null, "code": "INVALID" }
  ]
}
```

- `field` : chemin du champ **dans le corps JSON** tel que le frontend l'envoie (`phone`, `purchase.amount`, `name.fr`, `contacts[0].email` si un jour une liste est validée). `null` pour une erreur qui porte sur l'objet entier (contrainte de classe, par exemple les dates de retour avant le départ si elle est écrite au niveau de la classe).
- `code` : un code de la liste 2.2. **Jamais** la valeur reçue, ni le message de Bean Validation, ni le nom d'une classe Java.
- `type`, `title` et `detail` ne changent pas (traduits comme aujourd'hui). Une réponse sans erreur de champ identifiable garde `errors: []`.

### 2.2 Codes

| Contrainte | Code |
|---|---|
| `@NotNull`, `@NotBlank`, `@NotEmpty` | `REQUIRED` |
| `@Size`, `@Length` (dépassement) | `TOO_LONG` ; (trop court) `TOO_SHORT` |
| `@Pattern` | `INVALID_FORMAT` |
| `@Email` | `INVALID_EMAIL` |
| `@ValidPhoneNumber` | `INVALID_PHONE` |
| `@ValidCountryCode` | `INVALID_COUNTRY` |
| `@ValidCurrencyCode` | `INVALID_CURRENCY` |
| `@ValidLocalizedText` | `INVALID_LOCALIZED_TEXT` |
| `@Min`, `@Max`, `@Positive`, `@PositiveOrZero`, `@DecimalMin`, `@DecimalMax` | `OUT_OF_RANGE` |
| `@Past`, `@PastOrPresent`, `@Future`, `@FutureOrPresent` | `INVALID_DATE` |
| `@AssertTrue` / `@AssertFalse` | `INVALID` (avec le nom de la propriété si elle en a un, sinon `field: null`) |
| Toute autre contrainte | `INVALID` |

- La correspondance est faite par le **type de l'annotation** de la contrainte (`ConstraintViolation#getConstraintDescriptor().getAnnotation().annotationType()`, ou l'équivalent fourni par `FieldError` / `MessageSourceResolvable` de Spring), dans une table unique de `shared/web`. Pas d'analyse des messages.
- Les montants refusés par `InvalidMoneyException` gardent leur `reason` ; ajoute `errors` avec le champ du montant **si** l'endroit où l'exception est levée le connaît sans bricolage. Sinon, laisse comme aujourd'hui et signale-le.

### 2.3 Mécanisme

- Regarde d'abord comment les 400 `validation-failed` sont produits aujourd'hui (`spring.mvc.problemdetails.enabled`, clés `problemDetail.*` dans les messages, correctif `TypeMismatchException`). Garde ce mécanisme pour `type`, `title`, `detail`, et **ajoute seulement** la propriété `errors` pour `MethodArgumentNotValidException` et `HandlerMethodValidationException`.
- Si cela demande de remplacer le gestionnaire automatique de Spring par une classe à nous qui hérite de `ResponseEntityExceptionHandler` dans `shared/web`, vérifie que **toutes** les réponses existantes restent identiques (types, titres, détails traduits, `malformed-request`, `TypeMismatchException`, 404, 405…) : les tests existants doivent rester verts sans modification de leurs attentes.
- Aucun gestionnaire générique sur `IllegalArgumentException`, `RuntimeException`, `ConstraintViolationException` hors de ce qui existe déjà.
- Aucune valeur reçue dans les journaux.

### 2.4 Tests backend

| Test | Ce qu'il vérifie |
|---|---|
| `ValidationErrorsTest` (nouveau, `shared/web`) | Chaque code de 2.2 sur un contrôleur de test ; champ imbriqué (`purchase.amount`, `name.fr`) ; erreur de classe → `field: null` ; plusieurs erreurs ; **la valeur envoyée n'apparaît nulle part dans la réponse** ; titres et détails traduits FR / AR / EN inchangés |
| Tests métier existants | Un cas par module, durci : `SupplierApiTest` (téléphone invalide → `errors[0] = {phone, INVALID_PHONE}`), `CustomerApiTest` (e-mail invalide), `TravelerApiTest` (date de naissance future → `INVALID_DATE`), `RateApiTest` (montant mal formé), `RequestApiTest` (aucune personne → erreur de classe) |
| Non-régression | Toute la suite existante verte sans changer ses attentes sur `type`, `title`, `detail` |

## 3. Frontend

### 3.1 Erreurs du serveur sous les champs

- Nouveau helper partagé (à côté de `problemDetail()`) : `applyServerErrors(form, problem, fieldMap?)`. Pour chaque entrée de `errors` :
  - trouve le contrôle par son chemin (`phone`, `purchase.amount`, `name.fr`) ; `fieldMap` permet de traduire un chemin JSON vers un chemin de formulaire quand ils diffèrent ;
  - pose l'erreur `{ server: code }` sur ce contrôle et le marque touché ;
  - l'erreur `server` disparaît dès que l'utilisateur modifie ce champ ;
  - renvoie les erreurs **non rattachées** (champ inconnu ou `null`).
- `FieldError` affiche `server` avec la clé de traduction `common.validation.<CODE>` (FR / AR / EN pour tous les codes de 2.2). Code inconnu → message générique « Valeur invalide ».
- Le bandeau général « Un ou plusieurs champs sont manquants ou invalides. » ne s'affiche **que** s'il reste des erreurs non rattachées, ou si `errors` est absent.
- Applique ce helper à **tous** les formulaires existants : client, contact, voyageur, fournisseur, prestation, tarif, et création rapide (s'il y en a déjà).

### 3.2 Contrôle immédiat des téléphones

- Nouveau validateur partagé `phoneValidator()` (dossier des utilitaires de formulaire du projet) :
  - les espaces, points, tirets et parenthèses sont ignorés pour le contrôle ;
  - numéro marocain local : `0` puis 9 chiffres, le premier dans 5–8 (`0661000000`, `0524000000`) ;
  - numéro marocain international : `+212` ou `00212`, puis 9 chiffres, le premier dans 5–8 ;
  - autre numéro international : `+` (ou `00`) puis 8 à 15 chiffres ;
  - tout le reste est refusé ; champ vide accepté (le caractère obligatoire est géré par `Validators.required` quand il l'est).
- Erreur `phone`, message : « Numéro de téléphone invalide : 10 chiffres pour un numéro marocain, ou format international (+…). » (FR / AR / EN).
- La valeur envoyée au serveur reste **la saisie** (le serveur normalise en E.164) ; le validateur ne transforme rien.
- Appliqué à **tous** les champs téléphone : client, contact, voyageur, personne à prévenir du voyageur, fournisseur.
- Commentaire dans le validateur : règle de plausibilité, la référence est libphonenumber côté serveur ; pas de bibliothèque de téléphonie dans le navigateur (taille).

### 3.3 Tests frontend

| Test | Ce qu'il vérifie |
|---|---|
| `phoneValidator` | Cas valides et invalides du 3.2 (dont `069865987854`, `+21206…`, `0012…`), séparateurs ignorés, champ vide |
| `applyServerErrors` | Chemin simple et imbriqué, `fieldMap`, erreur `null` et champ inconnu renvoyés, effacement à la modification |
| Écrans | Un test par formulaire : téléphone invalide signalé avant l'envoi ; un 400 avec `errors` affiche le message sous le bon champ et pas le bandeau général ; un 400 sans `errors` garde le bandeau |
| Traductions | Parité FR / AR / EN verte |

## 4. Contrôles manuels

1. Nouveau fournisseur avec le téléphone `069865987854` → message sous le champ **avant** de cliquer ; le bouton d'enregistrement suit la règle habituelle des formulaires invalides.
2. Même chose sur un client, un contact et un voyageur (y compris la personne à prévenir).
3. Contourner le navigateur depuis la console (fonction `api` du lot 1) : `await api('POST', '/api/v1/suppliers', { type: 'HOTEL', name: 'Test Champ', phone: '0612' })` → 400 avec `errors: [{ field: 'phone', code: 'INVALID_PHONE' }]`, sans `0612` dans la réponse.
4. Un tarif avec un montant refusé par le serveur : le message s'affiche sous le champ montant si `errors` le permet, sinon le bandeau comme avant.
5. En arabe : messages sous les champs traduits.

## 5. Hors périmètre

Validation complète des numéros étrangers dans le navigateur, normalisation de l'affichage pendant la saisie, autres contrôles côté navigateur que le téléphone.

## 6. Compte rendu

`revue/fix-field-errors-compte-rendu.md` et `revue/fix-field-errors.diff` (`git add -N backend frontend` puis `git diff -- backend frontend`), au format habituel. Commit proposé, sans ligne d'attribution :

```
feat(api): field-level validation errors and immediate phone check in forms
```
