# Polices de l'interface

Polices **libres (SIL Open Font License 1.1)**, hébergées avec l'application : la CSP n'autorise que
`font-src 'self'` et aucun appel n'est fait à un service de polices externe. Format woff2,
sous-ensembles latin et arabe seulement, `font-display: swap` (déclarations dans `../_fonts.scss`).

| Fichier                                    | Famille                      | Usage                           | Source                               | Licence                    |
| ------------------------------------------ | ---------------------------- | ------------------------------- | ------------------------------------ | -------------------------- |
| `dm-sans-latin-wght-normal.woff2`          | DM Sans (variable, 100–1000) | titres latins                   | `@fontsource-variable/dm-sans` 5.3.1 | `OFL-dm-sans.txt`          |
| `inter-latin-wght-normal.woff2`            | Inter (variable, 100–900)    | texte latin, chiffres, montants | `@fontsource-variable/inter` 5.3.1   | `OFL-inter.txt`            |
| `noto-sans-arabic-arabic-400-normal.woff2` | Noto Sans Arabic 400         | texte arabe                     | `@fontsource/noto-sans-arabic` 5.3.1 | `OFL-noto-sans-arabic.txt` |
| `noto-sans-arabic-arabic-700-normal.woff2` | Noto Sans Arabic 700         | titres et libellés gras arabes  | `@fontsource/noto-sans-arabic` 5.3.1 | `OFL-noto-sans-arabic.txt` |

Les fichiers sont ceux des paquets Fontsource (conversion woff2 et découpage par sous-ensemble faits
par le projet Fontsource), copiés tels quels. Les paquets ne sont **pas** des dépendances du projet.
Les textes de licence accompagnent les fichiers, comme l'exige l'OFL.

Pour remplacer ou ajouter une police : copier le fichier et sa licence ici, déclarer la
`@font-face` dans `../_fonts.scss`, mettre à jour ce tableau.
