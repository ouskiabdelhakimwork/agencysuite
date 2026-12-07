/**
 * Contraste de couleurs selon WCAG 2.x (formule de la luminance relative). Sert au test des jetons
 * de design (design-tokens.spec.ts) et resservira à US-108 pour valider les couleurs choisies par
 * une agence avant de les appliquer.
 */

/** Seuil AA pour un texte normal. */
export const WCAG_AA_TEXT = 4.5;

/** Seuil AA pour un texte large (au moins 24 px, ou 18,66 px en gras). */
export const WCAG_AA_LARGE_TEXT = 3;

/** Composantes 0-255 d'une couleur `#rgb` ou `#rrggbb` ; erreur sinon. */
export function parseHexColor(hex: string): readonly [number, number, number] {
  const match = /^#([0-9a-f]{3}|[0-9a-f]{6})$/i.exec(hex.trim());
  if (!match) {
    throw new Error(`Couleur hexadécimale invalide : « ${hex} »`);
  }
  const digits =
    match[1].length === 3
      ? match[1]
          .split('')
          .map((c) => c + c)
          .join('')
      : match[1];
  return [0, 2, 4].map((i) => parseInt(digits.slice(i, i + 2), 16)) as [number, number, number];
}

function linear(channel: number): number {
  const c = channel / 255;
  return c <= 0.03928 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
}

/** Luminance relative (0 = noir, 1 = blanc). */
export function relativeLuminance(hex: string): number {
  const [r, g, b] = parseHexColor(hex);
  return 0.2126 * linear(r) + 0.7152 * linear(g) + 0.0722 * linear(b);
}

/** Rapport de contraste entre deux couleurs, de 1 (identiques) à 21 (noir sur blanc). */
export function contrastRatio(foreground: string, background: string): number {
  const [lighter, darker] = [relativeLuminance(foreground), relativeLuminance(background)].sort(
    (a, b) => b - a,
  );
  return (lighter + 0.05) / (darker + 0.05);
}
