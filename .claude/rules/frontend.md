---
paths:
  - "frontend/**"
---

# Frontend Angular

- Aucun texte en dur dans les templates ; fr, ar et en ont exactement les mêmes clés (test de parité `i18n-keys.spec.ts`), et chaque action d'audit connue a son libellé.
- Mise en page compatible RTL (propriétés CSS logiques uniquement) ; la langue est appliquée via `lang` et `dir` sur `<html>` par `LanguageService` ; dates uniquement par `<app-date-time>` ou la fonction centrale de `core/i18n/date-time.ts` (arabe en chiffres latins `dd/MM/yyyy HH:mm`, isolé de gauche à droite ; jamais de `DatePipe` ni de données de langue `ar` d'Angular).
- Chaque appel vers `/api/` envoie `Accept-Language` et le jeton (`Authorization`), et rien d'autre ; les autres URL ne reçoivent ni l'un ni l'autre ; les intercepteurs ne dépendent d'aucun service qui injecte `TranslateService` ou `HttpClient` à sa construction.
- Les gardes de route (`authGuard`, `requiresModule`, `requiresPermission`) et le masquage des menus sont du confort d'affichage, fermés par défaut ; la protection réelle est côté serveur. Les gardes qui dépendent de la connexion sont posées sur une route parente.
- On n'affiche le `detail` d'une erreur serveur que si son `type` commence par `urn:agencysuite:problem:` ; sinon, un message générique traduit. Erreurs de champ par `serverFormError` / `applyServerErrors` (avec `fieldMap` pour les règles de classe comme `atLeastOnePerson` → `adults`) ; tout champ qui peut recevoir une erreur a un `app-field-error`.
- Une valeur venue de l'URL ou du serveur n'est jamais injectée en HTML (`innerHTML` interdit) ; une valeur inconnue n'est pas réaffichée ; aucun identifiant technique ni JSON brut à l'écran.
- Confirmation des actions sensibles par `ConfirmDialog` (`tone="danger"` par défaut, `tone="primary"` pour une action positive comme « Gagnée »), **jamais** `window.confirm` ni `alert`.
- Angular 22 rend les composants OnPush par défaut : un composant enfant qui lit l'état d'un formulaire (`touched`, `valid`, erreurs) doit suivre `control.events` (cas de `FieldError`).
- Listes : recherche après 300 ms avec annulation de l'appel précédent, filtres, page et tri dans l'URL (page comptée à partir de 1), saisie de recherche en `replaceUrl` ; une réponse arrivée après une plus récente est ignorée.
- Textes saisis en arabe (`*_ar`, `LocalizedText.ar`) en `dir="rtl" lang="ar"` ; téléphones, e-mails, ICE, montants et dates en `<bdi dir="ltr">`. Dans un contenu arabe, tout montant, code, numéro, date, version, nom latin ou e-mail est isolé en gauche-à-droite, y compris dans une phrase traduite.
- Boutons d'écriture masqués selon la permission (`crm.write`, `supplier.write`, `identity.read` pour la date et le lieu de naissance, qui ne sont alors **jamais envoyés**).
- Montants : `core/money` uniquement (`formatMoney`, `parseAmount`, `amountValidator`), jamais `number` ni `parseFloat`. Téléphones : `phoneValidator` (vraisemblance, le serveur fait foi).
- Jetons en `sessionStorage` (bibliothèque OIDC), rien de sensible dans `localStorage`.
- Jetons de couleur : un seul fichier où une couleur est écrite.
- Tests : Vitest (`npx ng test --watch=false`, via l'agent `test-runner`) ; au moins un test monte la vraie configuration (`appConfig`) ; Playwright pour les parcours P1 en FR et en AR (RTL).
