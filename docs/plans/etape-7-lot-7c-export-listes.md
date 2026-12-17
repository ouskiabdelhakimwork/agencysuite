# Étape 7, lot 7c — Export Excel des listes (serveur)

Date : 17 décembre 2026. Références : US-305 ; CDC § 5.15 ; décision du 15/12/2026 (quiconque voit la liste peut l'exporter, avec les mêmes droits ; chaque export journalisé) ; RG-14 (date et lieu de naissance sous `identity.read`) ; ADR-15 (montants) ; plans des lots 7a et 7b (modèles d'import).

Serveur seulement. Règles du `CLAUDE.md` inchangées. Si le diff dépasse ce qu'une revue peut lire, proposer un découpage avant de coder.

## 0. À vérifier avant de coder (et me dire en quelques lignes)

1. **Écriture `.xlsx` en flux sans fichier en clair sur le disque.** `SXSSFWorkbook` écrit par défaut des fichiers temporaires **en clair** : interdit (données personnelles sur le poste et le serveur). Vérifier dans POI 6.0.1, avec la source : une variante à fichiers temporaires chiffrés (paquet `org.apache.poi.poifs.crypt.temp`, à confirmer), ou une écriture entièrement en mémoire bornée par la limite de lignes, ou une autre bibliothèque qui écrit directement dans le flux de sortie. Proposer le choix avec la mémoire mesurée pour la limite retenue.
2. Les filtres et la pagination des quatre listes (clients, voyageurs, fournisseurs, demandes) : comment réutiliser **exactement** la même requête que l'écran, sans la recopier.
3. Les permissions de lecture de ces listes aujourd'hui.

Si un point contredit le plan, s'arrêter et proposer.

## 1. Points notés au lot 7b2 (à faire en premier)

1. **Droit d'écriture de la fiche importée** : importer des clients ou des voyageurs exige aussi `crm.write`, des fournisseurs `supplier.write` (« mêmes règles que la saisie »). Contrôle au dépôt (403 `permission-denied`, propriété `permission`) **et** au début de chaque paquet dans les tâches, comme `data.import`. Tests.
2. **Thème du classeur** : borné comme la feuille de styles (10 Mio, refus `import-archive-refused`). Test.
3. Dire dans le compte rendu pourquoi le `verify` du 7b2 comptait 1 420 tests alors que celui du 7b1 en comptait 1 482 (et le nombre donné par la CI).

## 2. Export

| Appel | Contenu |
|---|---|
| `GET /api/v1/exports/customers?…` | Liste des clients avec **les mêmes filtres et le même tri** que l'écran |
| `GET /api/v1/exports/travelers?…` | Voyageurs |
| `GET /api/v1/exports/suppliers?…` | Fournisseurs |
| `GET /api/v1/exports/requests?…` | Demandes |

- **Droits** : la même permission que la lecture de la liste ; rien de plus que ce que l'écran montre. Date et lieu de naissance : **colonnes absentes** sans `identity.read`. Archivés : seulement si le filtre de l'écran les demande.
- **Format** : `.xlsx` seulement (pas de CSV dans ce lot). Une feuille, ligne de titres figée, titres **identiques à ceux du modèle d'import** dans la langue de l'utilisateur, pour qu'un export puisse être réimporté.
- **Cellules** :
  - texte : toujours en cellule de type texte, **jamais une formule** (un nom commençant par `=`, `+`, `-` ou `@` reste du texte ; un téléphone `+212…` reste intact) ;
  - dates : vraies dates Excel au format `jj/mm/aaaa` (relues par l'import) ;
  - montants (budget d'une demande) : montant et devise dans deux colonnes ; montant en nombre seulement s'il tient exactement (au plus 15 chiffres significatifs), sinon en texte ; jamais d'arrondi ;
  - listes (type, statut, source…) : libellé traduit dans la langue de l'utilisateur, jamais le code brut ;
  - responsable : nom du membre (annuaire de l'équipe), pas son identifiant.
- **Limite** : 10 000 lignes par export ; au-delà, 422 `export-too-large` avec le nombre de lignes, et un message qui invite à filtrer. Pas d'export asynchrone dans ce lot (il viendra avec l'export complet, US-107).
- **Réponse** : `Content-Disposition: attachment` avec un nom comme `clients-2026-12-17.xlsx` (sans donnée personnelle), `Cache-Control: no-store`, `X-Content-Type-Options: nosniff`.
- **Aucun fichier en clair sur le disque** (§ 0.1) ; rien n'est conservé après l'envoi.

## 3. Journal

`DATA_EXPORTED` : type de liste, nombre de lignes, et si un filtre de recherche était actif (vrai/faux) — **jamais le texte cherché** ni une valeur. Un export refusé (trop grand, droit manquant) n'est pas tracé.

## 4. Tests

- Chaque liste : mêmes lignes que l'écran pour un même filtre (recherche, statut, archivés, tri) ; titres identiques au modèle d'import ; un export de clients, voyageurs ou fournisseurs se **réimporte** sans erreur (test aller-retour).
- Cellules : texte qui commence par `=`, `+`, `-`, `@` reste du texte ; téléphone `+212…` intact ; date relue comme date ; montant exact ; libellés traduits FR, AR, EN.
- Droits : date et lieu de naissance absents sans `identity.read` ; 403 sans la permission de lecture.
- **Isolation** : l'agence B n'exporte jamais une ligne de A.
- Limite : 10 001 lignes → 422.
- Journal : une entrée par export réussi, sans texte cherché.
- Mémoire et disque : aucun fichier temporaire en clair (test qui vérifie le dossier temporaire, ou preuve par la conception retenue au § 0.1).

## 5. Compte rendu et commit

`revue/etape7-lot7c-compte-rendu.md` et `revue/etape7-lot7c.diff` : choix d'écriture et sa source, mémoire mesurée, contrats pour le 7d (appels, nom du fichier, codes d'erreur), écarts.

Commit proposé, sans ligne d'attribution : `feat(dataexchange): export lists to Excel (US-305)`.
