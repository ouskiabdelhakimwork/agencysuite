import { contrastRatio, parseHexColor, relativeLuminance } from './contrast';

describe('contrast', () => {
  it('parses six-digit and three-digit hexadecimal colors', () => {
    expect(parseHexColor('#14163f')).toEqual([20, 22, 63]);
    expect(parseHexColor('#FFF')).toEqual([255, 255, 255]);
    expect(parseHexColor(' #0a0 ')).toEqual([0, 170, 0]);
  });

  it.each(['', 'red', '#12', '#12345', '#1234567', '14163f', 'rgb(0 0 0)'])(
    'rejects %j as a color',
    (value) => {
      expect(() => parseHexColor(value)).toThrow();
    },
  );

  it('gives 0 for black and 1 for white', () => {
    expect(relativeLuminance('#000000')).toBe(0);
    expect(relativeLuminance('#ffffff')).toBeCloseTo(1, 10);
  });

  it('gives 21:1 for black on white, in either order, and 1:1 for identical colors', () => {
    expect(contrastRatio('#000000', '#ffffff')).toBeCloseTo(21, 5);
    expect(contrastRatio('#ffffff', '#000000')).toBeCloseTo(21, 5);
    expect(contrastRatio('#14163f', '#14163f')).toBe(1);
  });

  // Valeurs du plan « Habillage de l'interface », section 3.1 (calculées indépendamment).
  it.each([
    ['#ffffff', '#ed1c24', 4.38],
    ['#7c82b8', '#ffffff', 3.66],
    ['#7c82b8', '#f6f7fb', 3.42],
    ['#535788', '#14163f', 2.54],
    ['#aeb3d8', '#14163f', 8.42],
    ['#ffffff', '#c4141b', 6.06],
    ['#ffffff', '#13804a', 4.98],
  ])('matches the reference ratio of %s on %s (%d:1)', (fg, bg, expected) => {
    expect(contrastRatio(fg, bg)).toBeCloseTo(expected, 2);
  });
});
