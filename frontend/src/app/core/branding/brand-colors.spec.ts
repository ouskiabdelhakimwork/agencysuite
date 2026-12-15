import { contrastRatio } from '../design/contrast';
import { BLACK, WHITE, isReadableOnWhite, normalizeBrandColor, textColorOn } from './brand-colors';

/**
 * Couleurs de l'identité visuelle : mêmes cas que `ColorContrastTest` (backend, module `platform`),
 * dont ce fichier est la copie TypeScript. Si un cas change là-bas, il change ici.
 */
describe('brand colors', () => {
  describe('format', () => {
    it.each(['#1f5fad', '#1F5FAD', '#1f5FaD', '#000000', '#ffffff'])(
      'accepts %s in any case and stores it in upper case',
      (value) => {
        expect(normalizeBrandColor(value)).toBe(value.toUpperCase());
      },
    );

    it.each([
      '',
      null,
      undefined,
      'red',
      '#FFF',
      'FFFFFF',
      '#GGGGGG',
      ' #AABBCC',
      '#AABBCC ',
      '#AABBCC\n',
      '#AABBCCDD',
      '#AABBC',
      'rgb(1,2,3)',
      '#AABBCG',
      '##AABBC',
    ])('refuses %j', (value) => {
      expect(normalizeBrandColor(value)).toBeNull();
    });
  });

  describe('contrast', () => {
    it('is 21 for black on white in any order, and 1 for identical colors', () => {
      expect(contrastRatio(BLACK, WHITE)).toBeCloseTo(21, 9);
      expect(contrastRatio(WHITE, BLACK)).toBeCloseTo(21, 9);
      expect(contrastRatio('#1F5FAD', '#1F5FAD')).toBeCloseTo(1, 9);
    });

    it('matches the reference values of the WCAG formula', () => {
      // #767676 (4,54:1) est le gris le plus clair qui passe 4,5:1 sur blanc
      expect(contrastRatio('#767676', WHITE)).toBeCloseTo(4.54, 2);
    });

    it('linearizes every 8-bit channel like the server (threshold 0,04045)', () => {
      // Le serveur linéarise avec 0,04045, core/design/contrast.ts avec 0,03928 : aucune valeur
      // d'un canal 8 bits n'est entre les deux seuils, donc le résultat est identique.
      const serverLinear = (channel: number): number => {
        const c = channel / 255;
        return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
      };
      const luminance = (grey: number): number => {
        const hex = grey.toString(16).padStart(2, '0');
        return contrastRatio(`#${hex}${hex}${hex}`, BLACK) * 0.05 - 0.05;
      };
      for (let grey = 0; grey <= 255; grey++) {
        expect(luminance(grey), `gris ${grey}`).toBeCloseTo(serverLinear(grey), 12);
      }
    });
  });

  describe('text color', () => {
    it('is black on light colors and white on dark ones', () => {
      expect(textColorOn('#FFFFFF')).toBe(BLACK);
      expect(textColorOn('#F5E663')).toBe(BLACK);
      expect(textColorOn('#000000')).toBe(WHITE);
      expect(textColorOn('#10213A')).toBe(WHITE);
      expect(textColorOn('#1F5FAD')).toBe(WHITE);
    });

    it('is readable (4,5:1) and the better of the two on a large sample of 5 832 colors', () => {
      let checked = 0;
      for (let r = 0; r <= 255; r += 15) {
        for (let g = 0; g <= 255; g += 15) {
          for (let b = 0; b <= 255; b += 15) {
            const background = `#${[r, g, b].map((c) => c.toString(16).padStart(2, '0')).join('')}`;
            const text = textColorOn(background);
            const chosen = contrastRatio(background, text);
            const other = contrastRatio(background, text === WHITE ? BLACK : WHITE);
            expect(chosen, background).toBeGreaterThanOrEqual(4.5);
            expect(chosen, background).toBeGreaterThanOrEqual(other);
            checked++;
          }
        }
      }
      expect(checked).toBe(18 * 18 * 18);
    });

    it('is readable on every grey of the scale', () => {
      for (let grey = 0; grey <= 255; grey++) {
        const hex = grey.toString(16).padStart(2, '0');
        const background = `#${hex}${hex}${hex}`;
        expect(
          contrastRatio(background, textColorOn(background)),
          background,
        ).toBeGreaterThanOrEqual(4.5);
      }
    });
  });

  describe('primary color threshold (3 to 1 on white)', () => {
    it('accepts #949494 (3,03:1) and refuses #959595 (2,99:1)', () => {
      // Tolérance de 0,01 comme `within(0.01)` du test Java.
      expect(Math.abs(contrastRatio('#949494', WHITE) - 3.03)).toBeLessThanOrEqual(0.01);
      expect(isReadableOnWhite('#949494')).toBe(true);

      expect(Math.abs(contrastRatio('#959595', WHITE) - 2.99)).toBeLessThanOrEqual(0.01);
      expect(isReadableOnWhite('#959595')).toBe(false);
    });

    it('refuses white and yellow, accepts black and a blue', () => {
      expect(isReadableOnWhite('#FFFFFF')).toBe(false);
      expect(isReadableOnWhite('#FFFF00')).toBe(false);
      expect(isReadableOnWhite('#000000')).toBe(true);
      expect(isReadableOnWhite('#1F5FAD')).toBe(true);
    });
  });
});
