# Étape 6, lot 4 — Identité visuelle de l'agence (US-108)

Date : 14 décembre 2026. Références : US-108, CDC § 4 (« Identité visuelle »), ADR-44, ADR-06 et ADR-12 (stockage S3 et chiffrement par enveloppe, lots 1a à 2b), lot « habillage » (variables CSS des couleurs), lot 3a (téléchargement en blob), correctif `fix-date-ar`.

**Décisions du 14/12/2026** :
- écran **« Identité visuelle »** dans la section Administration du menu (à côté de Utilisateurs et Journal), visible avec `settings.manage` ;
- **couleur secondaire = fond du menu latéral** (aujourd'hui bleu nuit), texte du menu blanc ou noir calculé ;
- **le logo de l'agence remplace le carré « AS » et le nom AgencySuite dans l'en-tête** ; une mention discrète « AgencySuite » reste en bas du menu ;
- logo **réenregistré en PNG** par le serveur, **chiffré avec la clé de l'agence**, **sans passage par l'antivirus** (le décodage puis le réenregistrement neutralisent le contenu) ;
- l'écran de connexion Keycloak reste à la marque du produit (décision du 05/12/2026).

**Corrections du 15/12/2026** (après vérification du code, avant le lot 4a) :
- chemins de l'agence courante sous **`/api/v1/me/branding…`** (convention de `/api/v1/me/modules`), et non `/api/v1/agency/branding…` ; back-office sous **`/api/v1/backoffice/agencies/{agencyId}/branding[/colors]`** ;
- **back-office : lecture de l'identité et modification des couleurs seulement, aucun appel de logo** (ni GET, ni PUT, ni DELETE). Raison : le service de chiffrement exige un périmètre agence, et aucune nouvelle exception au périmètre agence n'est accordée. Le logo se gère côté agence, par le gérant ;
- la colonne **`agency.primary_color`** (V1, jamais utilisée par le code, les DTO, le frontend, les tests ni les données de démonstration) est vidée, **renommée `brand_primary_color`** avec un `CHECK` de format en majuscules, et son ancien mappage est retiré de l'entité `Agency` ;
- `settings.manage` n'existait pas : ajoutée dans V17, **MANAGER seulement** ; back-office sans `@RequiresPermission` (chaîne de sécurité de la plateforme) ;
- détection du type du logo par **Tika appelé directement dans `platform`** (`files` ne peut pas être utilisé par `platform`) : **dette assumée**, la détection de type existe à deux endroits ; les 3 actions du journal sont ajoutées à `AuditAction` (module `iam`, sans migration) ;
- Caddy : la limite de 10 MB de recette laisse passer 1 Mio, **aucune route à ajouter** ; `blob:` dans `img-src` seulement au lot 4b.

Découpage : **lot 4a = serveur**, **lot 4b = écrans**. Chaque lot a son compte rendu et son commit.

Règles inchangées : outil d'édition seulement, jamais de script qui réécrit un fichier ; aucune donnée réelle (agences et images fictives, images de test **construites en mémoire**, jamais EICAR sur le disque, jamais un vrai logo d'entreprise) ; aucun secret dans le dépôt ; journaux sans données personnelles ; ne pas arrêter un processus qu'on n'a pas lancé ; pas de commit sans mon accord. Si un point de ce plan contredit le code existant (noms d'endpoints, permission, emplacement du service de stockage), **s'arrêter et le dire avant de coder**.

---

## Lot 4a — Serveur

### 1. Données (migration V17)

Sur la table `agency` (module `platform`, pas de `@TenantId`, RLS sur `id`) :
- `brand_primary_color` : la colonne `primary_color` de V1 (jamais utilisée) est mise à NULL, **renommée** `brand_primary_color`, son ancien `CHECK` (qui acceptait les minuscules) est remplacé par un `CHECK` de format en majuscules, et son mappage est retiré de l'entité `Agency` au profit du nouveau ;
- `brand_secondary_color` (nouvelle colonne) : même format ; `#RRGGBB` en majuscules, nuls = thème du produit ; contrainte `CHECK` sur le format ;
- `brand_logo_key` : clé de l'objet S3, nulle sans logo ;
- `brand_logo_version` : entier, augmenté à chaque dépôt ou suppression (sert au cache du navigateur).

Vérifier que la permission `settings.manage` existe et qu'elle est donnée au rôle Gérant. Si elle n'existe pas, l'ajouter dans la même migration, comme les autres permissions (même mécanisme que `files.manage`), et le dire dans le compte rendu.

### 2. API

Suivre les conventions de nommage existantes (préfixes, `/me`, back-office). Vérifié le 15/12/2026 : l'agence de l'utilisateur connecté s'atteint sous `/api/v1/me/…` (`/api/v1/me/modules`), le back-office sous `/api/v1/backoffice/agencies/{agencyId}/…`.

**Agence de l'utilisateur connecté**
| Appel | Droit | Rôle |
|---|---|---|
| `GET /api/v1/me/branding` | tout utilisateur de l'agence | couleurs (ou nul), couleur du texte calculée pour chacune (`#FFFFFF` ou `#000000`), version du logo (ou nul) |
| `GET /api/v1/me/branding/logo` | tout utilisateur de l'agence | le PNG ; 404 sans logo |
| `PUT /api/v1/me/branding/colors` | `settings.manage` | `{ primary, secondary }` ; les deux nuls = retour au thème du produit |
| `PUT /api/v1/me/branding/logo` | `settings.manage` | corps brut (`application/octet-stream`), comme le dépôt de fichiers |
| `DELETE /api/v1/me/branding/logo` | `settings.manage` | retour au logo du produit |

**Back-office (éditeur, périmètre plateforme)** : **couleurs seulement, aucun appel de logo** (le service de chiffrement exige un périmètre agence, et aucune exception n'est accordée). Sous le préfixe existant du back-office des agences, sans `@RequiresPermission` (la chaîne de sécurité de la plateforme suffit, comme pour l'activation d'un module, US-102) :

| Appel | Rôle |
|---|---|
| `GET /api/v1/backoffice/agencies/{agencyId}/branding` | même réponse que pour l'agence (couleurs, couleurs de texte, version du logo) ; 404 si l'agence est inconnue |
| `PUT /api/v1/backoffice/agencies/{agencyId}/branding/colors` | mêmes règles de couleurs que ci-dessus ; touche cette agence et elle seule |

Aucun utilisateur d'agence n'y a accès (403).

Le logo est servi avec `Content-Type: image/png`, `X-Content-Type-Options: nosniff`, `Cache-Control: private` et un `ETag` égal à la version. Si l'appel porte `?v=<version courante>`, ajouter `max-age=31536000, immutable`. Jamais `public` : le logo n'est servi qu'aux utilisateurs de l'agence.

### 3. Couleurs

- Format `#RRGGBB`, insensible à la casse, enregistré en majuscules. Tout autre format est refusé (400, champ nommé, valeur non renvoyée).
- Luminance relative et contraste selon la formule WCAG 2.x, dans une petite classe pure et testée.
- **Couleur du texte** posée sur chaque couleur : blanc ou noir, celui qui donne le plus grand contraste. Il est toujours ≥ 4,5:1 pour l'un des deux : le vérifier par un test sur un échantillon large.
- **Couleur principale refusée** si son contraste sur fond blanc est < 3:1 (422, code d'erreur traduisible, par exemple `brand-color-too-light`).
- Couleur secondaire : pas de refus (son texte est calculé). Le signaler si un cas pose problème.
- On ne peut pas envoyer une seule couleur nulle : les deux sont fixées ensemble, ou les deux remises au thème du produit.

### 4. Logo

Traitement dans l'ordre, **sans jamais écrire le fichier en clair sur le disque** (`ImageIO.setUseCache(false)` ou équivalent, lecture bornée en mémoire) :
1. Corps limité à **1 Mio** (413 au-delà, lecture interrompue).
2. Type reconnu **sur le contenu** (Tika, comme pour les fichiers, mais appelé directement dans `platform` : dette assumée, la détection existe à deux endroits) : PNG ou JPEG seulement. SVG, GIF, WebP, faux PNG, etc. : 415 avec un code d'erreur clair.
3. **Dimensions lues avant le décodage** (lecteur ImageIO, en-tête seulement) : entre **64 × 64** et **4 096 × 4 096** pixels, sinon refus (422). On évite ainsi une image piège qui ferait exploser la mémoire.
4. Décodage. Un JPEG que Java ne sait pas lire (CMYK par exemple) est refusé avec un message clair, jamais une erreur 500.
5. **Réduction dans un cadre de 512 × 512** en gardant les proportions, sans agrandir une petite image ; transparence conservée pour un PNG ; redimensionnement de bonne qualité.
6. **Réécriture en PNG** sans aucune métadonnée.
7. Chiffrement avec la clé de l'agence (service d'enveloppe du lot 1a), puis écriture dans S3 sous `branding/<agency_id>/logo-<version>.png`. **Pas de quota, pas de dossier, pas d'antivirus.**
8. Mise à jour de la ligne `agency`. L'ancien objet est supprimé **après validation de la transaction**. Choisir entre une suppression directe (journal d'avertissement en cas d'échec) et une tâche de la file `background_task`, et justifier le choix. Un objet orphelin ne doit jamais être servi.

Réutiliser le service de stockage chiffré existant. Si les dépendances entre modules l'empêchent, s'arrêter et proposer.

**Caddy (recette)** : vérifier que la limite de taille des requêtes laisse passer 1 Mio sur `PUT /api/v1/me/branding/logo` (agence seulement : pas de logo côté back-office). Vérifié le 15/12/2026 : la limite de 10 MB s'applique à tout sauf au dépôt de fichiers, donc 1 Mio passe et **aucune route n'est ajoutée**. Rien dans `deploy/`.

### 5. Journal d'activité

Trois actions, avec l'auteur (gérant ; l'éditeur ne peut modifier que les couleurs, donc seulement `AGENCY_BRANDING_UPDATED`) :
- `AGENCY_BRANDING_UPDATED` : détails = anciennes et nouvelles couleurs ;
- `AGENCY_LOGO_UPDATED` : détails = version ;
- `AGENCY_LOGO_REMOVED`.

Jamais le contenu ni le nom du fichier déposé. Les actions de l'éditeur sont journalisées comme celles du back-office (US-102).

### 6. Tests

- **Isolation** :
  - le gérant de l'agence A lit et modifie l'identité de A, jamais celle de B ;
  - l'agence B ne reçoit jamais le logo de A ;
  - un utilisateur d'agence reçoit 403 sur les appels du back-office ;
  - l'éditeur lit et modifie les **couleurs** de l'agence choisie et d'elle seule ; **aucun appel de logo n'existe côté back-office**.
- **Droits** : Comptable et Commercial lisent l'identité visuelle, mais reçoivent 403 en modification.
- **Couleurs** : formats valides et invalides ; seuil de 3:1 (une couleur juste au-dessus, une juste au-dessous) ; couleur du texte ≥ 4,5:1 sur un échantillon large ; retour au thème du produit.
- **Logo**, toutes les images construites en mémoire :
  - PNG et JPEG acceptés ;
  - SVG, faux PNG (texte), GIF refusés ;
  - plus de 1 Mio refusé ;
  - image trop petite ou trop grande refusée, **dimensions refusées sans décodage** ;
  - grand PNG réduit à 512 px au plus avec proportions gardées ; petit PNG non agrandi ; transparence gardée ;
  - **métadonnées absentes** du PNG produit (PNG d'entrée avec des blocs `tEXt`, JPEG d'entrée avec un segment de commentaire ou EXIF) ;
  - objet stocké chiffré (illisible sans la clé) ;
  - version augmentée ; ancien objet supprimé ; suppression du logo puis 404.
- **Cache** : `ETag`, `Cache-Control` avec et sans `?v=`.
- **Journal** : les trois actions, sans contenu de fichier.
- Le reste de la suite reste vert.

### 7. Contrôles avant le compte rendu

- `./mvnw verify`, puis si la mémoire manque, la classe concernée et le reste en CI comme au lot 2a.
- Sur la pile locale : PNG fictif déposé, relu et comparé (dimensions, aucune métadonnée), couleurs modifiées puis remises par défaut, refus d'un SVG et d'une couleur trop claire, avec mon compte Gérant fictif et le compte Comptable (je saisis les mots de passe).
- Journaux sans nom de fichier, sans e-mail, sans jeton.
- `git status` : `backend/`, le plan, et la route Caddy seulement si elle a été nécessaire.

Compte rendu : `revue/etape6-lot4a-compte-rendu.md` et `revue/etape6-lot4a.diff`.
Commit proposé, sans ligne d'attribution : `feat(platform): agency branding, logo and colours (US-108)`.

---

## Lot 4b — Écrans

### 8. Application des couleurs et du logo

- Après `/me`, lire `GET /api/v1/me/branding` une fois par chargement. Si des couleurs sont définies, remplacer **seulement** les variables CSS du thème liées à la marque (créées au lot « habillage ») sur `<html>` :
  - **principale** : boutons primaires, liens et éléments actifs, avec sa couleur de texte ;
  - **secondaire** : fond du menu latéral, avec sa couleur de texte.
  Inventorier ces variables dans le compte rendu. **Les couleurs d'erreur, de succès, d'avertissement et de statut ne changent pas.**
- L'élément actif du menu latéral doit rester lisible quelle que soit la couleur secondaire : fond teinté et texte dérivés de la couleur de texte calculée, sans supposer un fond sombre.
- **Logo** : lu en blob avec le jeton, adresse temporaire (`URL.createObjectURL`), affiché dans l'en-tête à la place du carré « AS » et du nom AgencySuite. Hauteur fixe, largeur limitée, `alt` = nom de l'agence. Si le logo est absent ou en erreur, la marque du produit s'affiche comme aujourd'hui.
- Mention discrète « AgencySuite » en bas du menu latéral, traduite si nécessaire.
- Les nouvelles couleurs et le nouveau logo s'appliquent au prochain chargement chez les autres utilisateurs. Pour le gérant qui vient de les modifier : **tout de suite**.
- Aucun clignotement gênant au démarrage : thème du produit tant que la réponse n'est pas arrivée, puis bascule. Si la réponse tarde ou échoue, le thème du produit reste, sans message d'erreur.

### 9. Écran « Identité visuelle »

- Route chargée à la demande, gardée par `settings.manage` (garde existant) ; entrée « Identité visuelle » dans la section Administration, visible seulement avec cette permission.
- **Logo** : aperçu actuel, « Déposer un logo » (sélecteur de fichier, PNG ou JPEG), contrôles avant envoi (type, 1 Mio), message traduit du serveur en cas de refus, « Supprimer le logo » avec confirmation par la boîte de dialogue de l'application.
- **Couleurs** : pour chacune, `<input type="color">` et un champ texte `#RRGGBB` synchronisés.
  - **Aperçu en direct** : un bouton principal et un morceau du menu latéral avec un élément actif.
  - Couleur trop claire : le message s'affiche **avant** l'enregistrement, avec le même calcul que le serveur (une seule fonction TypeScript, commentée comme copie de la classe Java), le serveur restant la référence.
  - Boutons « Enregistrer » et « Revenir aux couleurs par défaut », avec confirmation.
- Le Comptable ne voit ni l'entrée ni l'écran ; un lien direct affiche l'écran « accès refusé » existant.
- **Back-office** : si un écran de fiche d'agence existe déjà côté éditeur, y ajouter la section **couleurs seulement** (pas de logo : l'API du back-office n'en a pas), en réutilisant le composant. Sinon, ne rien créer et le noter (l'API suffit en V1).

### 10. Traductions et sécurité

- FR, AR, EN, test de parité ; les 3 actions du journal ajoutées à `AUDIT_ACTIONS` ; nouveaux termes arabes listés pour relecture.
- **CSP de Caddy** : l'image du logo est une adresse `blob:`. Vérifier que `img-src` l'accepte dans Chrome et Firefox derrière le vrai Caddyfile de recette. Sinon, vous êtes autorisé à ajouter **uniquement `blob:` à `img-src`**. Aucun autre affaiblissement de la CSP.
- L'adresse temporaire est libérée (`revokeObjectURL`) quand le logo change et à la déconnexion.

### 11. Tests (Vitest)

Service d'API ; application et retrait des variables CSS ; couleurs d'erreur et de statut non touchées ; logo affiché, absent, en erreur, puis retour à la marque du produit ; calcul du contraste (mêmes cas que le serveur) ; écran : aperçu, refus avant envoi, enregistrement, retour par défaut, droits ; arabe en miroir ; parité des traductions ; `prettier --check`.

### 12. Contrôles et captures

- `npm test`, `npm run build`.
- Parcours sur la pile locale avec **deux agences fictives** aux couleurs nettement différentes (une couleur secondaire claire, une sombre), en FR et en AR, 1366 px et 360 px : en-tête, menu, écran Identité visuelle, un écran métier (liste des clients). Le Comptable de l'agence A voit les couleurs de A, jamais celles de B.
- Captures dans `revue/etape6-lot4b/`.

Compte rendu : `revue/etape6-lot4b-compte-rendu.md` et `revue/etape6-lot4b.diff`.
Commit proposé, sans ligne d'attribution : `feat(frontend): agency branding screen, logo and colours (US-108)`.
