import { contrastRatio, parseHexColor } from '../design/contrast';
import { BLACK, BrandTextColor, WHITE, normalizeBrandColor, textColorOn } from './brand-colors';

/**
 * Thème de marque d'une agence (US-108) : à partir de sa couleur principale et de sa couleur
 * secondaire, les valeurs des variables CSS de marque de `styles/_tokens.scss`. Fonction pure ; elle
 * sert à l'application des couleurs sur `<html>` (BrandingService) et à l'aperçu de l'écran
 * « Identité visuelle ».
 *
 * Seules les variables de BRAND_CSS_VARIABLES sont remplacées. Les couleurs de sens (succès, erreur,
 * avertissement, statuts), les surfaces et le texte courant ne changent jamais (ADR-44).
 *
 * Aucune hypothèse sur la clarté des couleurs : le texte posé sur une couleur est le blanc ou le
 * noir qui donne le plus grand contraste, et chaque variable dérivée est choisie pour que sa paire
 * texte / fond atteigne le seuil de `core/design/contrast-pairs.ts` (4,5:1 pour du texte, 3:1 pour
 * un élément graphique), quelle que soit la couleur secondaire, claire ou sombre. Le test rejoue
 * ces paires sur un large échantillon de couleurs.
 */

/** Variables CSS remplacées sur `<html>` quand l'agence a choisi ses couleurs. */
export const BRAND_CSS_VARIABLES = [
  // Couleur principale : boutons principaux, éléments actifs, marque, texte posé dessus.
  '--brand-primary',
  '--brand-primary-strong',
  '--on-primary',
  // Couleur secondaire : fond du menu latéral et de l'en-tête mobile, texte posé dessus.
  '--brand-secondary',
  '--on-secondary',
  // Menu latéral, dérivées de la couleur secondaire.
  '--nav-text',
  '--nav-section',
  '--nav-active-bg',
  '--nav-accent',
  // Avatar et jauges, dérivée de la couleur secondaire.
  '--accent-soft',
  // Anneaux de focus : sur fond clair (la couleur secondaire si elle est assez sombre) et sur le
  // fond de la couleur secondaire.
  '--focus-ring',
  '--focus-ring-on-dark',
] as const;

export type BrandCssVariable = (typeof BRAND_CSS_VARIABLES)[number];

/** Valeurs des variables à remplacer ; vide : le thème du produit reste en place. */
export type BrandTheme = Readonly<Partial<Record<BrandCssVariable, string>>>;

/** Couleurs de l'agence, comme les renvoie `GET /api/v1/me/branding` (nulles : thème du produit). */
export interface BrandColors {
  readonly primary: string | null;
  readonly primaryText: string | null;
  readonly secondary: string | null;
  readonly secondaryText: string | null;
}

/** Seuil de lisibilité d'un texte normal (WCAG AA) : celui des paires de `contrast-pairs.ts`. */
const TEXT_CONTRAST = 4.5;
/** Seuil d'un élément graphique (WCAG 1.4.11). */
const GRAPHIC_CONTRAST = 3;
/** Texte du menu : on vise plus que le minimum tant que la couleur de fond le permet. */
const NAV_TEXT_COMFORT = 7;
/** Part de la couleur de texte mêlée à la couleur secondaire pour teinter l'élément actif, du plus au moins marqué. */
const ACTIVE_TINTS = [0.2, 0.15, 0.1, 0.06, 0.03] as const;
/** Part de blanc ajoutée à la couleur secondaire pour l'avatar d'une couleur secondaire sombre. */
const AVATAR_LIGHTENINGS = [0.15, 0.1, 0.05] as const;
/** Pas de recherche d'un mélange (5 %). */
const MIX_STEPS = 20;

/** Couleur `from` mêlée à `to` pour `ratio` de `to` (0 à 1), en sRGB, en majuscules. */
function mix(from: string, to: string, ratio: number): string {
  const [a, b] = [parseHexColor(from), parseHexColor(to)];
  const channel = (i: number) => Math.round(a[i] + (b[i] - a[i]) * ratio);
  return (
    '#' +
    [0, 1, 2]
      .map((i) => channel(i).toString(16).padStart(2, '0'))
      .join('')
      .toUpperCase()
  );
}

/**
 * Le mélange de `from` vers `to` le plus discret (pas de 5 %) dont le contraste avec `against`
 * atteint `minimum` ; `to` lui-même si aucun mélange n'y arrive.
 */
function softest(from: string, to: string, against: string, minimum: number): string {
  for (let step = 0; step < MIX_STEPS; step++) {
    const candidate = mix(from, to, step / MIX_STEPS);
    if (contrastRatio(candidate, against) >= minimum) {
      return candidate;
    }
  }
  return to;
}

/**
 * Élément actif du menu : son fond (la couleur secondaire teintée vers la couleur de texte, tant
 * que le texte y reste lisible) et la couleur de sa puce. La puce prend la couleur principale
 * quand elle se détache du menu et de ce fond (3:1) : on choisit alors la teinte la plus marquée qui
 * le permet ; sinon la teinte la plus marquée qui garde le texte lisible, et une puce de la couleur
 * du texte.
 */
function activeItem(
  primary: string,
  secondary: string,
  text: string,
  navText: string,
): { readonly background: string; readonly accent: string } {
  const primaryShowsOnMenu = contrastRatio(primary, secondary) >= GRAPHIC_CONTRAST;
  let readable: string | null = null;
  for (const ratio of ACTIVE_TINTS) {
    const candidate = mix(secondary, text, ratio);
    if (
      contrastRatio(text, candidate) < TEXT_CONTRAST ||
      contrastRatio(navText, candidate) < TEXT_CONTRAST
    ) {
      continue;
    }
    readable ??= candidate;
    if (primaryShowsOnMenu && contrastRatio(primary, candidate) >= GRAPHIC_CONTRAST) {
      return { background: candidate, accent: primary };
    }
  }
  // Une couleur secondaire de luminance moyenne n'a aucune marge : pas de teinte, l'élément actif
  // se reconnaît à sa puce et à `aria-current`.
  return { background: readable ?? secondary, accent: text };
}

/**
 * Fond de l'avatar (texte blanc dessus, 4,5:1) : un peu plus clair que la couleur secondaire si elle
 * est sombre, assombrie jusqu'à porter du texte blanc si elle est claire.
 */
function avatarBackground(secondary: string): string {
  if (contrastRatio(WHITE, secondary) >= TEXT_CONTRAST) {
    return (
      AVATAR_LIGHTENINGS.map((ratio) => mix(secondary, WHITE, ratio)).find(
        (candidate) => contrastRatio(WHITE, candidate) >= TEXT_CONTRAST,
      ) ?? secondary
    );
  }
  for (let step = 1; step < MIX_STEPS; step++) {
    const candidate = mix(secondary, BLACK, step / MIX_STEPS);
    if (contrastRatio(WHITE, candidate) >= TEXT_CONTRAST) {
      return candidate;
    }
  }
  return BLACK;
}

function isTextColor(value: unknown): value is BrandTextColor {
  return value === WHITE || value === BLACK;
}

/**
 * Valeurs des variables de marque pour ces couleurs, ou `{}` (thème du produit) si l'une des deux
 * manque ou n'est pas au format `#RRGGBB`. La couleur de texte du serveur est reprise si c'est du
 * blanc ou du noir ; sinon elle est recalculée (même formule).
 */
export function brandTheme(colors: BrandColors | null): BrandTheme {
  const primary = normalizeBrandColor(colors?.primary);
  const secondary = normalizeBrandColor(colors?.secondary);
  if (colors === null || primary === null || secondary === null) {
    return {};
  }
  const onPrimary = isTextColor(colors.primaryText) ? colors.primaryText : textColorOn(primary);
  const onSecondary = isTextColor(colors.secondaryText)
    ? colors.secondaryText
    : textColorOn(secondary);

  const navText = softest(secondary, onSecondary, secondary, NAV_TEXT_COMFORT);
  const navSection = softest(secondary, onSecondary, secondary, TEXT_CONTRAST);
  const active = activeItem(primary, secondary, onSecondary, navText);

  return {
    '--brand-primary': primary,
    '--brand-primary-strong': primary,
    '--on-primary': onPrimary,
    '--brand-secondary': secondary,
    '--on-secondary': onSecondary,
    '--nav-text': navText,
    '--nav-section': navSection,
    '--nav-active-bg': active.background,
    '--nav-accent': active.accent,
    '--accent-soft': avatarBackground(secondary),
    // Anneau sur fond clair : la couleur secondaire si elle y est bien visible, sinon le texte.
    '--focus-ring': contrastRatio(secondary, WHITE) >= TEXT_CONTRAST ? secondary : 'var(--text)',
    '--focus-ring-on-dark': onSecondary,
  };
}
