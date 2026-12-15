import { contrastRatio } from '../design/contrast';

/**
 * Couleurs de l'identité visuelle de l'agence (US-108) : format `#RRGGBB`, couleur du texte posé
 * dessus, seuil de lisibilité de la couleur principale.
 *
 * COPIE de `ColorContrast` (backend, module `platform`, `domain/ColorContrast.java`), qui reste la
 * RÉFÉRENCE : le serveur refuse ce que l'écran laisse passer par erreur, et l'écran n'affiche le
 * message « trop claire » avant l'envoi que pour épargner un aller-retour. Même formule WCAG 2.x
 * (luminance relative, rapport `(L1 + 0,05) / (L2 + 0,05)`), mêmes cas de test
 * (`brand-colors.spec.ts` rejoue ceux de `ColorContrastTest`). La luminance et le contraste sont ceux
 * de `core/design/contrast.ts`, dont le seuil de linéarisation (0,03928 au lieu de 0,04045 en Java)
 * donne le même résultat sur les 256 valeurs d'un canal 8 bits (vérifié par le test).
 *
 * À maintenir avec le serveur : si une règle change dans `ColorContrast.java`, elle change ici.
 */

export const WHITE = '#FFFFFF';
export const BLACK = '#000000';

/** Couleur du texte posé sur une couleur de l'agence : toujours l'une de ces deux. */
export type BrandTextColor = typeof WHITE | typeof BLACK;

/** Contraste minimal d'une couleur principale sur fond blanc (boutons, éléments actifs). */
export const MIN_PRIMARY_CONTRAST_ON_WHITE = 3;

const FORMAT = /^#[0-9A-Fa-f]{6}$/;

/** La couleur en majuscules si elle est au format `#RRGGBB` (casse libre), sinon `null`. */
export function normalizeBrandColor(value: string | null | undefined): string | null {
  return typeof value === 'string' && FORMAT.test(value) ? value.toUpperCase() : null;
}

/**
 * Couleur du texte posé sur `background` : blanc ou noir, celle qui donne le plus grand contraste
 * (le blanc en cas d'égalité). Le meilleur des deux est toujours d'au moins 4,58 pour 1.
 */
export function textColorOn(background: string): BrandTextColor {
  return contrastRatio(background, WHITE) >= contrastRatio(background, BLACK) ? WHITE : BLACK;
}

/** Vrai si la couleur reste lisible sur fond blanc (contraste d'au moins 3 pour 1). */
export function isReadableOnWhite(hex: string): boolean {
  return contrastRatio(hex, WHITE) >= MIN_PRIMARY_CONTRAST_ON_WHITE;
}
