import {
  CURRENCY_SHORTLIST,
  currencyName,
  currencyOptions,
  currencyOptionsWith,
} from './currencies';

describe('currencies', () => {
  it('lists the shortlist first, in order, then every other ISO currency', () => {
    const options = currencyOptions('fr');
    expect(options.slice(0, 6).map((o) => o.code)).toEqual([...CURRENCY_SHORTLIST]);
    const codes = options.map((o) => o.code);
    expect(codes).toContain('JPY');
    expect(codes).toContain('TND');
    expect(new Set(codes).size).toBe(codes.length);
    expect(options.length).toBeGreaterThan(100);
  });

  it('labels each currency with its code and its name in the interface language', () => {
    const mad = (lang: string) => currencyOptions(lang).find((o) => o.code === 'MAD')?.label;
    expect(mad('fr')).toBe(
      `MAD — ${new Intl.DisplayNames(['fr'], { type: 'currency' }).of('MAD')}`,
    );
    expect(mad('ar')).toBe(
      `MAD — ${new Intl.DisplayNames(['ar'], { type: 'currency' }).of('MAD')}`,
    );
    expect(mad('en')).toBe('MAD — Moroccan Dirham');
  });

  it('keeps a saved currency the browser does not know', () => {
    expect(currencyOptionsWith('fr', 'EUR')).toBe(currencyOptions('fr'));
    expect(currencyOptionsWith('fr', null)).toBe(currencyOptions('fr'));
    const options = currencyOptionsWith('fr', 'XXQ');
    expect(options.at(-1)).toEqual({ code: 'XXQ', label: 'XXQ' });
  });

  it('names only well-formed codes', () => {
    expect(currencyName('mad', 'fr')).toBeNull();
    expect(currencyName('', 'fr')).toBeNull();
    expect(currencyName('XXQ', 'fr')).toBeNull();
  });
});
