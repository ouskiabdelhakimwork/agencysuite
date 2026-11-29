/**
 * Pays proposes dans les formulaires (nationalite, pays du client) : codes ISO 3166-1 alpha-2
 * acceptes par le serveur (`Locale.getISOCountries()` de Java, verifie par @ValidCountryCode),
 * libelles dans la langue de l'interface (Intl.DisplayNames), Maroc en tete.
 *
 * EH n'est pas propose (point a valider dans le chat projet, voir le compte rendu du lot).
 */
// prettier-ignore
export const COUNTRY_CODES = [
  'AD', 'AE', 'AF', 'AG', 'AI', 'AL', 'AM', 'AO', 'AQ', 'AR', 'AS', 'AT', 'AU', 'AW', 'AX', 'AZ',
  'BA', 'BB', 'BD', 'BE', 'BF', 'BG', 'BH', 'BI', 'BJ', 'BL', 'BM', 'BN', 'BO', 'BQ', 'BR', 'BS',
  'BT', 'BV', 'BW', 'BY', 'BZ', 'CA', 'CC', 'CD', 'CF', 'CG', 'CH', 'CI', 'CK', 'CL', 'CM', 'CN',
  'CO', 'CR', 'CU', 'CV', 'CW', 'CX', 'CY', 'CZ', 'DE', 'DJ', 'DK', 'DM', 'DO', 'DZ', 'EC', 'EE',
  'EG', 'ER', 'ES', 'ET', 'FI', 'FJ', 'FK', 'FM', 'FO', 'FR', 'GA', 'GB', 'GD', 'GE', 'GF', 'GG',
  'GH', 'GI', 'GL', 'GM', 'GN', 'GP', 'GQ', 'GR', 'GS', 'GT', 'GU', 'GW', 'GY', 'HK', 'HM', 'HN',
  'HR', 'HT', 'HU', 'ID', 'IE', 'IL', 'IM', 'IN', 'IO', 'IQ', 'IR', 'IS', 'IT', 'JE', 'JM', 'JO',
  'JP', 'KE', 'KG', 'KH', 'KI', 'KM', 'KN', 'KP', 'KR', 'KW', 'KY', 'KZ', 'LA', 'LB', 'LC', 'LI',
  'LK', 'LR', 'LS', 'LT', 'LU', 'LV', 'LY', 'MA', 'MC', 'MD', 'ME', 'MF', 'MG', 'MH', 'MK', 'ML',
  'MM', 'MN', 'MO', 'MP', 'MQ', 'MR', 'MS', 'MT', 'MU', 'MV', 'MW', 'MX', 'MY', 'MZ', 'NA', 'NC',
  'NE', 'NF', 'NG', 'NI', 'NL', 'NO', 'NP', 'NR', 'NU', 'NZ', 'OM', 'PA', 'PE', 'PF', 'PG', 'PH',
  'PK', 'PL', 'PM', 'PN', 'PR', 'PS', 'PT', 'PW', 'PY', 'QA', 'RE', 'RO', 'RS', 'RU', 'RW', 'SA',
  'SB', 'SC', 'SD', 'SE', 'SG', 'SH', 'SI', 'SJ', 'SK', 'SL', 'SM', 'SN', 'SO', 'SR', 'SS', 'ST',
  'SV', 'SX', 'SY', 'SZ', 'TC', 'TD', 'TF', 'TG', 'TH', 'TJ', 'TK', 'TL', 'TM', 'TN', 'TO', 'TR',
  'TT', 'TV', 'TW', 'TZ', 'UA', 'UG', 'UM', 'US', 'UY', 'UZ', 'VA', 'VC', 'VE', 'VG', 'VI', 'VN',
  'VU', 'WF', 'WS', 'YE', 'YT', 'ZA', 'ZM', 'ZW',
] as const;

/** Pays mis en tete de liste. */
export const HOME_COUNTRY = 'MA';

export interface CountryOption {
  readonly code: string;
  readonly name: string;
}

const displayNames = new Map<string, Intl.DisplayNames>();
const options = new Map<string, readonly CountryOption[]>();

function names(lang: string): Intl.DisplayNames {
  let result = displayNames.get(lang);
  if (!result) {
    result = new Intl.DisplayNames([lang], { type: 'region', fallback: 'none' });
    displayNames.set(lang, result);
  }
  return result;
}

/** Nom du pays dans la langue donnee, ou null si le code est vide ou inconnu. */
export function countryName(code: string | null | undefined, lang: string): string | null {
  if (!code || !/^[A-Z]{2}$/.test(code)) {
    return null;
  }
  try {
    return names(lang).of(code) ?? null;
  } catch {
    return null;
  }
}

/** Pays du formulaire : Maroc en tete, puis les autres par nom dans la langue donnee. */
export function countryOptions(lang: string): readonly CountryOption[] {
  let result = options.get(lang);
  if (!result) {
    const all = COUNTRY_CODES.map((code) => ({ code, name: countryName(code, lang) ?? code }));
    const home = all.filter((c) => c.code === HOME_COUNTRY);
    const others = all
      .filter((c) => c.code !== HOME_COUNTRY)
      .sort((a, b) => a.name.localeCompare(b.name, lang));
    result = [...home, ...others];
    options.set(lang, result);
  }
  return result;
}
