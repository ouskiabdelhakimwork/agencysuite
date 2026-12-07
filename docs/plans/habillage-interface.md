# Habillage de l'interface — rapprocher les écrans de la maquette

Date : 6 décembre 2026. Décision du 05/12/2026 (mémo produit, « Habillage de l'interface ») : lot placé entre le lot 3 de la recette et la première démonstration en ligne. Prépare US-108 (logo et couleurs par agence, ADR-44).

## 1. Objectif

Donner aux écrans **déjà construits** l'apparence de la maquette de la présentation commerciale : menu latéral foncé par sections, en-tête avec rôle et agence, cartes, tableaux, pastilles, boutons. Les couleurs passent par des **variables CSS**, pour qu'US-108 n'ait plus qu'à les remplacer par agence.

Règle absolue : **aucun faux bouton, aucune fausse donnée**. Ce qui n'est pas construit (recherche globale, « Ma journée », tableau de bord, devis, dossiers, facturation) n'apparaît pas. Les modules souscrits mais pas encore construits apparaissent avec une pastille « Bientôt » (section 4.3).

Hors périmètre : nouvelles fonctions, modification du backend, thème de l'écran de connexion Keycloak (lot séparé plus tard), logo par agence (US-108).

## 2. Références visuelles

`docs/maquettes/` (extraites de la présentation, données fictives) :
- `ecran-gerant.png` : menu complet par sections, cartes de chiffres, journal ;
- `ecran-commercial.png` : fil d'Ariane, titre et pastille d'état, cartes, boutons ;
- `ecran-operations.png` : fiche en deux colonnes, champs, pastilles « Vérifié » ;
- `ecran-comptable.png` : tableau, pastilles de statut, formulaire en carte ;
- `mobile-ma-journee.png` : en-tête mobile foncé, cartes empilées.

Ce sont des **références de style**, pas des écrans à reproduire : les contenus montrés (tableau de bord, taxi aérien, factures) ne sont pas construits.

## 3. Jetons de design (variables CSS)

Dans `frontend/src/styles.scss` (ou un fichier `styles/_tokens.scss` importé), sous `:root`. Valeurs relevées sur la maquette :

| Variable | Valeur maquette | Usage |
|---|---|---|
| `--brand-primary` | `#ed1c24` | Accent : élément actif du menu, boutons principaux, logo |
| `--brand-secondary` | `#14163f` | Menu latéral, titres, en-tête mobile |
| `--nav-active-bg` | `#3b1739` | Fond de l'élément actif du menu |
| `--nav-text` | `#aeb3d8` | Texte du menu |
| `--nav-section` | `#535788` | Titres de section du menu (MODULES, GESTION…) |
| `--surface-page` | `#f6f7fb` | Fond de la zone de contenu |
| `--surface-card` | `#ffffff` | Cartes, en-tête |
| `--surface-subtle` | `#f1f2f7` | Champs de recherche, fonds discrets |
| `--border` | `#e2e5ee` | Bordure des cartes et champs |
| `--divider` | `#eef0f5` | Séparateurs de lignes |
| `--text` | `#14163f` | Texte principal |
| `--text-muted` | `#7c82b8` | Libellés, fil d'Ariane, sous-titres |
| `--accent-soft` | `#2e3374` | Avatar, barres |
| `--success` / `--success-bg` | `#13804a` / vert pâle | Pastilles « Payée », « Vérifié », bouton de confirmation |
| `--danger` / `--danger-bg` | `#c4141b` / `#fde8e9` | Pastille du rôle, « Échue », erreurs |
| `--warning` / `--warning-bg` | ambre / ambre pâle (à relever sur la maquette) | « Brouillon », « Option 48 h », « Acompte reçu » |
| `--neutral-bg` | `#eceef8` | Pastilles neutres, piste des barres |

Seules `--brand-primary` et `--brand-secondary` (et celles qui en dérivent : fond actif, avatar) seront personnalisables par agence (US-108). Les couleurs de sens (`success`, `danger`, `warning`) restent fixes (ADR-44).

### 3.1 Contraste : la maquette ne passe pas partout (WCAG AA)

Calculs faits sur les valeurs relevées :

| Paire | Contraste | Seuil | Verdict |
|---|---|---|---|
| Texte blanc sur `#ed1c24` (bouton rouge) | 4,38:1 | 4,5:1 | **Insuffisant** |
| `--text-muted` `#7c82b8` sur blanc | 3,66:1 | 4,5:1 | **Insuffisant** |
| `--text-muted` sur `--surface-page` | 3,42:1 | 4,5:1 | **Insuffisant** |
| `--nav-section` `#535788` sur `#14163f` | 2,54:1 | 4,5:1 | **Insuffisant** |
| `--nav-text` sur `#14163f` | 8,42:1 | 4,5:1 | OK |
| Blanc sur `#c4141b` | 6,06:1 | 4,5:1 | OK |
| Blanc sur `#13804a` | 4,98:1 | 4,5:1 | OK |

Corriger **le moins possible** en gardant la teinte : assombrir ou éclaircir chaque couleur fautive jusqu'à 4,5:1 (texte normal). Pour les boutons rouges, introduire `--brand-primary-strong` (rouge plus sombre, par exemple autour de `#d3141c`, à calculer) pour le fond des boutons avec texte blanc ; `--brand-primary` reste pour les éléments sans texte (puce active, barre, logo). Écrire un **test** (Vitest) qui calcule le contraste de chaque paire texte/fond utilisée et échoue sous 4,5:1 : il resservira pour US-108.

## 4. Structure de l'application (coquille)

### 4.1 En-tête (64 px environ, blanc, bordure basse)

- À gauche : logo carré « AS » (fond `--brand-primary`) et nom du produit. Le nom vient d'**une seule** clé de traduction (`app.productName`) : la marque commerciale n'est pas choisie (question 11 du mémo).
- Pas de champ de recherche (la recherche globale n'existe pas).
- À droite : pastille du rôle principal (couleur danger pâle, comme la maquette), avatar rond avec initiales (`--accent-soft`), nom de l'utilisateur et nom de l'agence. Garder le sélecteur de langue et la déconnexion existants, intégrés proprement (menu de l'avatar ou icônes discrètes).

### 4.2 Menu latéral (fond `--brand-secondary`, largeur environ 260 px)

Sections, dans cet ordre, **filtrées comme aujourd'hui** (permissions et modules, ADR-07) :
1. Sans titre : Demandes, Clients, Voyageurs, Fournisseurs (selon les routes et droits existants).
2. **MODULES** : modules souscrits par l'agence (section 4.3).
3. **ADMINISTRATION** : Utilisateurs, Journal d'activité (permissions existantes).

Pas de « Ma journée », « Tableau de bord », « Devis », « Dossiers », « Facturation » ni section **GESTION** tant qu'ils n'existent pas.

Élément : petite puce carrée (`--nav-section` au repos, `--brand-primary` si actif), texte `--nav-text` ; actif : fond `--nav-active-bg`, coins arrondis, texte blanc, `aria-current="page"`.

### 4.3 Modules souscrits pas encore construits

Aujourd'hui, ils mènent à `module-placeholder`. Dans le menu : libellé du module, pastille « Bientôt » (clé de traduction), **non cliquable** (élément non interactif, `aria-disabled`), pour ne pas ouvrir une page vide pendant une démonstration. La route existante et son garde restent en place (accès direct par l'URL : page « bientôt » claire).

### 4.4 Zone de contenu

Fond `--surface-page`. En tête de chaque écran : fil d'Ariane discret (`--text-muted`) puis titre (environ 28 px, gras, `--text`), avec pastille d'état à côté quand l'écran en a une. Largeur de contenu confortable, marges cohérentes.

### 4.5 Petits écrans

Sous environ 1024 px : menu masqué, bouton menu dans l'en-tête, menu en panneau coulissant (fermé par Échap, clic à l'extérieur, changement de page). L'en-tête mobile reprend `mobile-ma-journee.png` (fond `--brand-secondary`). Pas d'optimisation des écrans métier au-delà (décision de l'étape 5).

## 5. Composants à harmoniser

Appliquer la maquette aux composants et écrans **existants** :
- **Cartes** : fond blanc, bordure `--border`, rayon 12 px, ombre très légère ou aucune, titres de section en petites capitales espacées (`--text-muted`).
- **Tableaux** (listes clients, voyageurs, fournisseurs, demandes en liste, utilisateurs, journal) : en-tête en petites capitales `--text-muted`, lignes séparées par `--divider`, montants alignés à droite (côté « fin » en arabe), survol discret.
- **Pastilles** (statuts, rôles, archivé) : variantes success, warning, danger, neutral.
- **Boutons** : principal (`--brand-primary-strong`, texte blanc), secondaire (blanc, bordure), confirmation (success), danger ; focus visible.
- **Champs** de formulaire : hauteur et rayon de la maquette, bordure `--border`, focus net, message d'erreur sous le champ (ADR-40, inchangé).
- **Vue en colonnes des demandes** : colonnes et cartes au même style.
- **Accueil** (`home`) : pas de faux tableau de bord. Une page d'accueil simple et vraie : « Bonjour, prénom », nom de l'agence, et des cartes-raccourcis vers les écrans existants que l'utilisateur a le droit de voir.

## 6. Polices

- Maquette : sans-serif géométrique pour les titres, sans-serif lisible pour le texte (de type Inter). Retenir des polices **libres (licence OFL)** et **hébergées avec l'application** : la CSP n'autorise que `font-src 'self'`, et aucun appel à un service de polices externe (vie privée, hébergement au Maroc).
- **L'arabe doit avoir sa propre police** (Inter n'a pas de glyphes arabes) : par exemple Noto Sans Arabic ou IBM Plex Sans Arabic (OFL), réglée par `:lang(ar)` ou la pile de polices. Vérifier le rendu des chiffres et des montants (chiffres latins, ADR-15) et l'isolation bidirectionnelle (inchangée).
- Format woff2, sous-ensembles latin et arabe seulement, `font-display: swap`. Licences copiées dans le dépôt à côté des fichiers. Indiquer le poids ajouté au build.
- Si une police choisie n'est pas disponible en OFL, le dire et proposer une autre.

## 7. Arabe (RTL)

- Menu latéral **à droite** en arabe, flèches et fils d'Ariane inversés, alignements par propriétés logiques (`margin-inline-start`, `inset-inline-end`…). Aucune propriété `left`/`right` nouvelle.
- Vérifier chaque écran en arabe : menu, en-tête, tableaux (montants), pastilles, formulaires, vue en colonnes.

## 8. Accessibilité

- Contraste AA (section 3.1) et test automatique.
- Focus visible partout (anneau net sur fond clair et sur le menu foncé).
- Navigation au clavier du menu et du panneau mobile ; lien « Aller au contenu » en tête de page.
- `aria-current` sur l'élément actif ; `nav` avec un libellé traduit.

## 9. Contraintes

- **Aucune nouvelle bibliothèque d'interface** (pas d'Angular Material ni de framework CSS) : SCSS et `@angular/cdk` déjà présent.
- Aucune couleur écrite en dur dans les composants : toujours une variable. Un test ou une vérification de lint signale les couleurs hexadécimales en dehors du fichier des jetons (au moins dans `src/app/`).
- Textes via les fichiers de traduction (FR, AR, EN), test de parité des clés vert.
- Budgets de build Angular respectés.
- Aucun changement de comportement : mêmes routes, mêmes gardes, mêmes appels API. Les tests existants restent verts ; les adapter seulement s'ils vérifient une structure HTML qui change, et le signaler.

## 10. Contrôles avant le compte rendu

- `npx ng test --watch=false` vert (nombre avant et après) ; `npm run build` sans avertissement ; `prettier --check` sur les fichiers modifiés.
- **Captures d'écran** (Chrome piloté comme au lot 2 de la recette, backend et Keycloak locaux, données fictives `@example.test`) en français **et** en arabe, au format ordinateur, de : accueil, liste et fiche client, liste voyageurs, liste et fiche fournisseur avec tarifs, demandes en colonnes et en liste, utilisateurs, journal ; plus le menu en mode mobile. Les ranger dans `revue/habillage/` (PNG, données fictives seulement).
- Pour chaque écran : comparaison rapide avec la maquette (ce qui est repris, ce qui diffère et pourquoi).
- Tableau des contrastes finaux de toutes les paires.

## 11. Compte rendu

`revue/habillage-compte-rendu.md` et `revue/habillage.diff` (frontend). Préciser les couleurs corrigées pour le contraste (avant, après), les polices et leur licence, le poids ajouté au build, les écrans adaptés, les écarts avec la maquette.

Commits proposés (sans ligne d'attribution), par exemple :
- `feat(frontend): design tokens, fonts and accessible contrast checks` ;
- `feat(frontend): application shell with sectioned sidebar and header` ;
- `style(frontend): cards, tables, badges and buttons aligned with the mockup`.

Ajouter `docs/maquettes/` et ce plan au premier commit.
