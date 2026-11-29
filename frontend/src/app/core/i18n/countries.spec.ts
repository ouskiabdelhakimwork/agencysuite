import { COUNTRY_CODES, countryName, countryOptions } from './countries';

describe('countries', () => {
  it('lists unique ISO 3166-1 alpha-2 codes', () => {
    expect(new Set(COUNTRY_CODES).size).toBe(COUNTRY_CODES.length);
    expect(COUNTRY_CODES.every((code) => /^[A-Z]{2}$/.test(code))).toBe(true);
    expect(COUNTRY_CODES).toContain('MA');
  });

  it.each(['fr', 'ar', 'en'])('puts Morocco first, then sorts by name in %s', (lang) => {
    const options = countryOptions(lang);
    expect(options[0].code).toBe('MA');
    expect(options).toHaveLength(COUNTRY_CODES.length);
    const rest = options.slice(1).map((o) => o.name);
    expect(rest).toEqual([...rest].sort((a, b) => a.localeCompare(b, lang)));
    // Un nom par pays, jamais le code brut.
    expect(options.every((o) => o.name !== o.code)).toBe(true);
  });

  it('names countries in the interface language', () => {
    expect(countryName('MA', 'fr')).toBe('Maroc');
    expect(countryName('MA', 'en')).toBe('Morocco');
    expect(countryName('MA', 'ar')).toBe('المغرب');
    expect(countryName(null, 'fr')).toBeNull();
    expect(countryName('ma', 'fr')).toBeNull();
  });
});
