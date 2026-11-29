/**
 * Devises proposees dans les formulaires (devise par defaut d'un fournisseur, devise d'un
 * tarif) : une courte liste en tete, puis toutes les devises ISO 4217 connues du navigateur
 * (`Intl.supportedValuesOf('currency')`), libelles dans la langue de l'interface
 * (`Intl.DisplayNames`). Le serveur verifie le code (@ValidCurrencyCode).
 */
export const CURRENCY_SHORTLIST = ['MAD', 'EUR', 'USD', 'SAR', 'TRY', 'GBP'] as const;

/** Devise par defaut d'un nouveau fournisseur (defaut du serveur). */
export const DEFAULT_CURRENCY = 'MAD';

export interface CurrencyOption {
  readonly code: string;
  /** « MAD — dirham marocain » ; le code seul si le navigateur ne connait pas son nom. */
  readonly label: string;
}

const namesCache = new Map<string, Intl.DisplayNames>();
const optionsCache = new Map<string, readonly CurrencyOption[]>();

function names(lang: string): Intl.DisplayNames {
  let result = namesCache.get(lang);
  if (!result) {
    result = new Intl.DisplayNames([lang], { type: 'currency', fallback: 'none' });
    namesCache.set(lang, result);
  }
  return result;
}

export function currencyName(code: string | null | undefined, lang: string): string | null {
  if (!code || !/^[A-Z]{3}$/.test(code)) {
    return null;
  }
  try {
    return names(lang).of(code) ?? null;
  } catch {
    return null;
  }
}

/** Codes connus du navigateur ; la courte liste seulement s'il ne sait pas les enumerer. */
export function knownCurrencies(): readonly string[] {
  try {
    return Intl.supportedValuesOf('currency');
  } catch {
    return CURRENCY_SHORTLIST;
  }
}

function option(code: string, lang: string): CurrencyOption {
  const name = currencyName(code, lang);
  return { code, label: name ? `${code} — ${name}` : code };
}

/** Courte liste dans son ordre, puis les autres devises par nom dans la langue donnee. */
export function currencyOptions(lang: string): readonly CurrencyOption[] {
  let result = optionsCache.get(lang);
  if (!result) {
    const shortlist: readonly string[] = CURRENCY_SHORTLIST;
    const others = knownCurrencies()
      .filter((code) => !shortlist.includes(code))
      .map((code) => ({ code, name: currencyName(code, lang) ?? code }))
      .sort((a, b) => a.name.localeCompare(b.name, lang))
      .map(({ code }) => option(code, lang));
    result = [...shortlist.map((code) => option(code, lang)), ...others];
    optionsCache.set(lang, result);
  }
  return result;
}

/**
 * Options d'une liste deroulante : celles de {@link currencyOptions}, plus la devise deja
 * enregistree si le navigateur ne la connait pas (elle ne doit pas disparaitre du formulaire).
 */
export function currencyOptionsWith(
  lang: string,
  current: string | null | undefined,
): readonly CurrencyOption[] {
  const all = currencyOptions(lang);
  return current && !all.some((o) => o.code === current) ? [...all, option(current, lang)] : all;
}
