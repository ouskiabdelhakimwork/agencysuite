import { CONTRAST_PAIRS } from '../design/contrast-pairs';
import { WCAG_AA_TEXT, contrastRatio } from '../design/contrast';
import { BLACK, WHITE, isReadableOnWhite, textColorOn } from './brand-colors';
import { BRAND_CSS_VARIABLES, BrandColors, BrandTheme, brandTheme } from './brand-theme';

function colors(primary: string, secondary: string): BrandColors {
  return {
    primary,
    primaryText: textColorOn(primary),
    secondary,
    secondaryText: textColorOn(secondary),
  };
}

function hex(r: number, g: number, b: number): string {
  return `#${[r, g, b].map((c) => c.toString(16).padStart(2, '0')).join('')}`.toUpperCase();
}

/** Valeurs hexadécimales du thème, nommées comme les jetons (sans `--`), plus le blanc fixe `on-color`. */
function tokensOf(theme: BrandTheme): Map<string, string> {
  const tokens = new Map<string, string>([['on-color', WHITE]]);
  for (const [name, value] of Object.entries(theme)) {
    if (value !== undefined && /^#[0-9A-F]{6}$/.test(value)) {
      tokens.set(name.slice(2), value);
    }
  }
  return tokens;
}

/** Paires de contrast-pairs.ts dont les deux jetons sont connus du thème : celles que l'agence peut changer. */
function brandPairs(tokens: Map<string, string>) {
  return CONTRAST_PAIRS.filter((p) => tokens.has(p.foreground) && tokens.has(p.background));
}

/** Échec lisible (couleurs et paire) si une paire du thème n'atteint pas son seuil ; sinon null. */
function failure(primary: string, secondary: string): string | null {
  const theme = brandTheme(colors(primary, secondary));
  const tokens = tokensOf(theme);
  for (const pair of brandPairs(tokens)) {
    const ratio = contrastRatio(tokens.get(pair.foreground)!, tokens.get(pair.background)!);
    const minimum = pair.minimum ?? WCAG_AA_TEXT;
    if (ratio < minimum) {
      return `${primary} / ${secondary} : ${pair.foreground} sur ${pair.background} (${pair.usage}) ${ratio.toFixed(2)} < ${minimum}`;
    }
  }
  return null;
}

describe('brand theme', () => {
  describe('which variables are replaced', () => {
    it('replaces nothing without colors, or with an incomplete or malformed pair', () => {
      expect(brandTheme(null)).toEqual({});
      expect(brandTheme({ ...colors('#1F5FAD', '#10213A'), primary: null })).toEqual({});
      expect(brandTheme({ ...colors('#1F5FAD', '#10213A'), secondary: null })).toEqual({});
      expect(brandTheme({ ...colors('#1F5FAD', '#10213A'), primary: 'red' })).toEqual({});
      expect(brandTheme({ ...colors('#1F5FAD', '#10213A'), secondary: '#FFF' })).toEqual({});
    });

    it('replaces exactly the brand variables, never a status color, a surface or the text', () => {
      const names = Object.keys(brandTheme(colors('#1F5FAD', '#10213A'))).sort();
      expect(names).toEqual([...BRAND_CSS_VARIABLES].sort());
      for (const forbidden of [
        '--danger',
        '--danger-bg',
        '--success',
        '--success-bg',
        '--warning',
        '--warning-bg',
        '--info',
        '--violet',
        '--neutral-bg',
        '--on-color',
        '--text',
        '--surface-card',
        '--surface-page',
      ]) {
        expect(names).not.toContain(forbidden);
      }
    });

    it('stores upper-case colors and keeps the server text colors', () => {
      const theme = brandTheme({
        primary: '#1f5fad',
        primaryText: WHITE,
        secondary: '#f5e663',
        secondaryText: BLACK,
      });
      expect(theme['--brand-primary']).toBe('#1F5FAD');
      expect(theme['--brand-primary-strong']).toBe('#1F5FAD');
      expect(theme['--on-primary']).toBe(WHITE);
      expect(theme['--brand-secondary']).toBe('#F5E663');
      expect(theme['--on-secondary']).toBe(BLACK);
    });

    it('computes the text color itself when the server value is missing or unexpected', () => {
      const theme = brandTheme({
        primary: '#1F5FAD',
        primaryText: null,
        secondary: '#F5E663',
        secondaryText: '#123456',
      });
      expect(theme['--on-primary']).toBe(WHITE);
      expect(theme['--on-secondary']).toBe(BLACK);
    });
  });

  describe('dark secondary color', () => {
    const theme = brandTheme(colors('#1F5FAD', '#10213A'));

    it('puts light text on the menu, softer for the section titles, and tints the active item', () => {
      expect(theme['--on-secondary']).toBe(WHITE);
      expect(theme['--focus-ring-on-dark']).toBe(WHITE);
      expect(theme['--nav-text']).not.toBe(WHITE);
      expect(theme['--nav-section']).not.toBe(theme['--nav-text']);
      expect(theme['--nav-active-bg']).not.toBe('#10213A');
    });

    it('keeps the secondary color as the focus ring on light surfaces', () => {
      expect(theme['--focus-ring']).toBe('#10213A');
    });

    it('lightens the avatar background a little, keeping white text readable', () => {
      expect(theme['--accent-soft']).not.toBe('#10213A');
      expect(contrastRatio(WHITE, theme['--accent-soft']!)).toBeGreaterThanOrEqual(4.5);
    });
  });

  describe('light secondary color', () => {
    const theme = brandTheme(colors('#1F5FAD', '#F5E663'));

    it('puts dark text on the menu and on the active item, whatever the background', () => {
      expect(theme['--on-secondary']).toBe(BLACK);
      expect(theme['--focus-ring-on-dark']).toBe(BLACK);
      expect(contrastRatio(theme['--nav-text']!, '#F5E663')).toBeGreaterThanOrEqual(4.5);
      expect(contrastRatio(BLACK, theme['--nav-active-bg']!)).toBeGreaterThanOrEqual(4.5);
    });

    it('does not use a light color as the focus ring on white', () => {
      expect(theme['--focus-ring']).toBe('var(--text)');
    });

    it('darkens the avatar background until white text is readable', () => {
      expect(contrastRatio(WHITE, theme['--accent-soft']!)).toBeGreaterThanOrEqual(4.5);
    });
  });

  describe('a primary color close to the secondary one', () => {
    it('draws the active bullet in the text color when the primary color would not stand out', () => {
      const theme = brandTheme(colors('#10213A', '#10213A'));
      expect(theme['--nav-accent']).toBe(WHITE);
    });

    it('draws it in the primary color when it stands out', () => {
      const theme = brandTheme(colors('#ED1C24', '#14163F'));
      expect(theme['--nav-accent']).toBe('#ED1C24');
    });
  });

  describe('contrast pairs of core/design/contrast-pairs.ts, replayed with the agency colors', () => {
    it('finds the pairs the agency can change (the test is not vacuous)', () => {
      const tokens = tokensOf(brandTheme(colors('#1F5FAD', '#10213A')));
      const names = brandPairs(tokens).map((p) => `${p.foreground} sur ${p.background}`);
      expect(names).toEqual(
        expect.arrayContaining([
          'on-primary sur brand-primary-strong',
          'on-primary sur brand-primary',
          'on-secondary sur brand-secondary',
          'nav-text sur brand-secondary',
          'nav-section sur brand-secondary',
          'on-secondary sur nav-active-bg',
          'nav-text sur nav-active-bg',
          'nav-accent sur brand-secondary',
          'nav-accent sur nav-active-bg',
          'on-color sur accent-soft',
        ]),
      );
    });

    it('holds for every secondary color of a 5 832-color grid and a spread of primary colors', () => {
      // Rouge du produit, bleu, gris juste lisible sur blanc, noir : les primaires qui comptent.
      const primaries = ['#ED1C24', '#1F5FAD', '#949494', '#000000'];
      let checked = 0;
      for (let r = 0; r <= 255; r += 15) {
        for (let g = 0; g <= 255; g += 15) {
          for (let b = 0; b <= 255; b += 15) {
            for (const primary of primaries) {
              expect(failure(primary, hex(r, g, b))).toBeNull();
              checked++;
            }
          }
        }
      }
      expect(checked).toBe(18 * 18 * 18 * primaries.length);
    }, 120_000);

    it('holds around the mid-luminance greys, where the text color has the least margin', () => {
      for (let grey = 0x60; grey <= 0x90; grey++) {
        expect(failure('#1F5FAD', hex(grey, grey, grey))).toBeNull();
      }
    });

    it('holds for every readable primary color of a 4 096-color grid, over four secondary colors', () => {
      const secondaries = ['#14163F', '#F5E663', '#777777', '#FFFFFF'];
      for (let r = 0; r <= 255; r += 17) {
        for (let g = 0; g <= 255; g += 17) {
          for (let b = 0; b <= 255; b += 17) {
            const primary = hex(r, g, b);
            if (!isReadableOnWhite(primary)) {
              continue;
            }
            for (const secondary of secondaries) {
              expect(failure(primary, secondary)).toBeNull();
            }
          }
        }
      }
    }, 120_000);
  });
});
