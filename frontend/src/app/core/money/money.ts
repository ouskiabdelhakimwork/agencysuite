import { AbstractControl, ValidationErrors, ValidatorFn } from '@angular/forms';

/**
 * Montant exact (record MoneyJson du backend) : `amount` est une chaine decimale a point, jamais
 * un `number` JavaScript (un flottant perd la precision au-dela de 15 chiffres significatifs).
 * Utilise par les tarifs, et plus tard par les devis et les factures.
 */
export interface Money {
  readonly amount: string;
  /** Code ISO 4217 en majuscules. */
  readonly currency: string;
}

/** Montant decimal simple, comme MoneyJson.amount : `\d{1,15}(\.\d+)?` cote serveur. */
const DECIMAL = /^(-?)(\d+)(?:\.(\d+))?$/;

/** Nombre maximal de chiffres avant la virgule (NUMERIC(19,4)). */
export const MAX_INTEGER_DIGITS = 15;

const digitsCache = new Map<string, number>();

/**
 * Decimales autorisees par la devise (ISO 4217, d'apres Intl) : 2 pour MAD, EUR, USD ; 0 pour
 * JPY ; 3 pour TND, KWD. 2 pour un code que le navigateur ne connait pas. Le serveur reste la
 * reference (java.util.Currency) et refuse un montant trop precis.
 */
export function currencyDigits(currency: string): number {
  let digits = digitsCache.get(currency);
  if (digits === undefined) {
    try {
      digits =
        new Intl.NumberFormat('en', { style: 'currency', currency }).resolvedOptions()
          .maximumFractionDigits ?? 2;
    } catch {
      digits = 2;
    }
    digitsCache.set(currency, digits);
  }
  return digits;
}

/**
 * Montant formate dans la langue de l'interface (`Intl.NumberFormat`, chiffres latins), calcule
 * a partir de la chaine : la partie entiere passe par un `BigInt`, la partie decimale est
 * recopiee telle quelle. Aucun arrondi, aucun passage par `number`. Le signe est place par
 * Intl (meme position qu'en natif dans chaque langue) ; un montant nul, meme ecrit `-0.00`,
 * n'en a pas. Un montant illisible est rendu brut, suivi de la devise. A isoler en
 * gauche-a-droite dans l'interface arabe.
 */
export function formatMoney(money: Money, lang: string): string {
  const match = DECIMAL.exec(money.amount.trim());
  if (!match) {
    return `${money.amount} ${money.currency}`;
  }
  const [, sign, integer, fraction = ''] = match;
  const digits = Math.max(currencyDigits(money.currency), fraction.length);
  try {
    const format = new Intl.NumberFormat(lang, {
      style: 'currency',
      currency: money.currency,
      numberingSystem: 'latn',
      minimumFractionDigits: digits,
      maximumFractionDigits: digits,
    });
    const negative = sign === '-' && /[1-9]/.test(integer + fraction);
    const absolute = BigInt(integer);
    // BigInt n'a pas de zero negatif (-0n === 0n) : -0.50 est formate sur le modele de -1n,
    // dont Intl place le signe et la devise, puis son chiffre entier est remis a 0.
    const zeroInteger = negative && absolute === 0n;
    const value = negative ? (zeroInteger ? -1n : -absolute) : absolute;
    const decimals = fraction.padEnd(digits, '0');
    return format
      .formatToParts(value)
      .map((part) => {
        if (part.type === 'fraction') {
          return decimals;
        }
        return zeroInteger && part.type === 'integer' ? '0' : part.value;
      })
      .join('');
  } catch {
    return `${money.amount} ${money.currency}`;
  }
}

/** Raison d'un montant saisi refuse (memes cas que InvalidMoneyException.Reason). */
export type AmountError = 'malformed' | 'tooLarge' | 'tooManyDecimals' | 'notPositive';

export type AmountResult = { readonly amount: string } | { readonly error: AmountError };

/**
 * Montant saisi -> chaine envoyee au serveur, sans conversion en `number` : espaces retires,
 * virgule remplacee par un point, puis memes controles que le serveur (au plus 15 chiffres avant
 * la virgule, pas plus de decimales significatives que la devise, strictement positif).
 */
export function parseAmount(input: string, currency: string): AmountResult {
  const amount = input.replace(/[\s  ]/g, '').replace(/,/g, '.');
  const match = DECIMAL.exec(amount);
  if (!match || match[1] === '-') {
    return { error: 'malformed' };
  }
  const [, , integer, fraction = ''] = match;
  if (integer.length > MAX_INTEGER_DIGITS) {
    return { error: 'tooLarge' };
  }
  // Les zeros finaux ne comptent pas (95.500 EUR = 95.50 EUR), comme cote serveur.
  if (fraction.replace(/0+$/, '').length > currencyDigits(currency)) {
    return { error: 'tooManyDecimals' };
  }
  if (/^0+$/.test(integer) && /^0*$/.test(fraction)) {
    return { error: 'notPositive' };
  }
  return { amount };
}

/** Nom de l'erreur de formulaire pour chaque raison (cles a traduire par l'ecran). */
export const AMOUNT_ERRORS: Readonly<Record<AmountError, string>> = {
  malformed: 'amountMalformed',
  tooLarge: 'amountTooLarge',
  tooManyDecimals: 'amountDecimals',
  notPositive: 'amountNotPositive',
};

/**
 * Validateur d'un champ montant dans la devise donnee (lue a chaque validation : revalider le
 * champ quand la devise change). Champ vide : rien (Validators.required s'en charge).
 * `amountDecimals` porte `{ max }` pour le message ; une devise sans decimales (JPY) donne
 * `amountNoDecimals`.
 */
export function amountValidator(currency: () => string): ValidatorFn {
  return (control: AbstractControl): ValidationErrors | null => {
    const value = typeof control.value === 'string' ? control.value : '';
    if (value.trim() === '') {
      return null;
    }
    const code = currency();
    const result = parseAmount(value, code);
    if ('amount' in result) {
      return null;
    }
    const max = currencyDigits(code);
    const name =
      result.error === 'tooManyDecimals' && max === 0
        ? AMOUNT_NO_DECIMALS
        : AMOUNT_ERRORS[result.error];
    return { [name]: { max } };
  };
}

/** Erreur de formulaire d'un montant decimal dans une devise sans decimales. */
export const AMOUNT_NO_DECIMALS = 'amountNoDecimals';

/**
 * Cle de traduction du message de chaque erreur de montant, a donner a `FieldError.errorKeys` :
 * messages communs a tous les ecrans (`common.form.amount*`), `{ max }` en parametre des decimales.
 */
export const AMOUNT_ERROR_KEYS = {
  amountMalformed: 'common.form.amountMalformed',
  amountTooLarge: 'common.form.amountTooLarge',
  amountDecimals: 'common.form.amountDecimals',
  amountNotPositive: 'common.form.amountNotPositive',
  amountNoDecimals: 'common.form.amountNoDecimals',
} as const;
