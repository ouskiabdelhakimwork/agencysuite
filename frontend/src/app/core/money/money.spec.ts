import { FormControl } from '@angular/forms';
import ar from '../../../../public/i18n/ar.json';
import en from '../../../../public/i18n/en.json';
import fr from '../../../../public/i18n/fr.json';
import {
  AMOUNT_ERROR_KEYS,
  AMOUNT_ERRORS,
  AMOUNT_NO_DECIMALS,
  amountValidator,
  currencyDigits,
  formatMoney,
  parseAmount,
} from './money';

/** Format natif de reference, pour des valeurs representables exactement en `number`. */
function native(lang: string, currency: string, value: number): string {
  return new Intl.NumberFormat(lang, {
    style: 'currency',
    currency,
    numberingSystem: 'latn',
  }).format(value);
}

describe('money', () => {
  describe('currencyDigits', () => {
    it('follows ISO 4217 through Intl, 2 for an unreadable code', () => {
      expect(currencyDigits('MAD')).toBe(2);
      expect(currencyDigits('EUR')).toBe(2);
      expect(currencyDigits('JPY')).toBe(0);
      expect(currencyDigits('TND')).toBe(3);
      expect(currencyDigits('not a code')).toBe(2);
    });
  });

  describe('formatMoney', () => {
    it.each([
      ['fr', 'MAD', '1250.50', 1250.5],
      ['fr', 'EUR', '1250.5', 1250.5],
      ['fr', 'JPY', '1250', 1250],
      ['fr', 'TND', '12.345', 12.345],
      ['ar', 'MAD', '1250.50', 1250.5],
      ['ar', 'EUR', '95.5', 95.5],
      ['ar', 'JPY', '1250', 1250],
      ['ar', 'TND', '12.345', 12.345],
      ['en', 'MAD', '1250.50', 1250.5],
      ['en', 'EUR', '95.50', 95.5],
      ['en', 'JPY', '1250', 1250],
      ['en', 'TND', '12.3', 12.3],
    ])(
      'formats %s %s %s like Intl, with the currency decimals',
      (lang, currency, amount, value) => {
        expect(formatMoney({ amount, currency }, lang)).toBe(native(lang, currency, value));
      },
    );

    describe.each(['fr', 'ar', 'en'])('signs in %s', (lang) => {
      it.each([
        ['-0.50', 'EUR', -0.5],
        ['-1250.00', 'MAD', -1250],
        ['-5', 'JPY', -5],
      ])('places the sign of %s %s like Intl', (amount, currency, value) => {
        expect(formatMoney({ amount, currency }, lang)).toBe(native(lang, currency, value));
      });

      it('shows no sign for a zero amount, even written -0.00', () => {
        expect(formatMoney({ amount: '0.00', currency: 'EUR' }, lang)).toBe(native(lang, 'EUR', 0));
        expect(formatMoney({ amount: '-0.00', currency: 'EUR' }, lang)).toBe(
          native(lang, 'EUR', 0),
        );
        expect(formatMoney({ amount: '0.00', currency: 'EUR' }, lang)).not.toContain('-');
      });
    });

    it('keeps the sign and every digit of a large negative amount', () => {
      expect(formatMoney({ amount: '-123456789012345.6789', currency: 'EUR' }, 'en')).toBe(
        '-€123,456,789,012,345.6789',
      );
      expect(formatMoney({ amount: '-0.0001', currency: 'EUR' }, 'fr')).toBe(
        native('fr', 'EUR', -1).replace('1,00', '0,0001'),
      );
    });

    it('uses latin digits in Arabic', () => {
      expect(formatMoney({ amount: '1250.50', currency: 'MAD' }, 'ar')).toMatch(/1,250\.50/);
      expect(formatMoney({ amount: '1250.50', currency: 'MAD' }, 'ar')).not.toMatch(/[٠-٩]/);
    });

    it('keeps every digit of a large amount (no number conversion)', () => {
      // 123456789012345.6789 n'est pas representable en number : 123456789012345.67 au mieux.
      expect(formatMoney({ amount: '123456789012345.6789', currency: 'EUR' }, 'en')).toBe(
        '€123,456,789,012,345.6789',
      );
      expect(formatMoney({ amount: '999999999999999.99', currency: 'MAD' }, 'fr')).toBe(
        native('fr', 'MAD', 999999999999999).replace(',00', ',99'),
      );
    });

    it('shows more decimals than the currency only when they are stored', () => {
      expect(formatMoney({ amount: '95.5000', currency: 'EUR' }, 'en')).toBe('€95.5000');
    });

    it('renders an unreadable amount raw rather than guessing', () => {
      expect(formatMoney({ amount: '12abc', currency: 'EUR' }, 'fr')).toBe('12abc EUR');
      expect(formatMoney({ amount: '10', currency: 'not a code' }, 'fr')).toBe('10 not a code');
    });
  });

  describe('parseAmount', () => {
    it('keeps the typed string, a comma becoming a point', () => {
      expect(parseAmount('95,50', 'EUR')).toEqual({ amount: '95.50' });
      expect(parseAmount('95.50', 'EUR')).toEqual({ amount: '95.50' });
      expect(parseAmount(' 1 250,5 ', 'MAD')).toEqual({ amount: '1250.5' });
      expect(parseAmount('1 250,5', 'MAD')).toEqual({ amount: '1250.5' });
      expect(parseAmount('1250', 'JPY')).toEqual({ amount: '1250' });
      expect(parseAmount('12.345', 'TND')).toEqual({ amount: '12.345' });
      const result = parseAmount('123456789012345.67', 'EUR');
      expect(result).toEqual({ amount: '123456789012345.67' });
      expect(typeof (result as { amount: unknown }).amount).toBe('string');
    });

    it('refuses more decimals than the currency, trailing zeros excepted', () => {
      expect(parseAmount('95.555', 'EUR')).toEqual({ error: 'tooManyDecimals' });
      expect(parseAmount('95,555', 'MAD')).toEqual({ error: 'tooManyDecimals' });
      expect(parseAmount('95.500', 'EUR')).toEqual({ amount: '95.500' });
      expect(parseAmount('1250.5', 'JPY')).toEqual({ error: 'tooManyDecimals' });
      expect(parseAmount('1250.0', 'JPY')).toEqual({ amount: '1250.0' });
      expect(parseAmount('12.3456', 'TND')).toEqual({ error: 'tooManyDecimals' });
    });

    it('refuses zero, more than 15 integer digits and malformed input', () => {
      expect(parseAmount('0', 'EUR')).toEqual({ error: 'notPositive' });
      expect(parseAmount('0,00', 'EUR')).toEqual({ error: 'notPositive' });
      expect(parseAmount('1234567890123456', 'EUR')).toEqual({ error: 'tooLarge' });
      expect(parseAmount('123456789012345', 'EUR')).toEqual({ amount: '123456789012345' });
      for (const input of ['', '-5', '12a', '1.2.3', '1,2,3', '.5', '5.', '1e3', '+5']) {
        expect(parseAmount(input, 'EUR')).toEqual({ error: 'malformed' });
      }
    });
  });

  describe('amountValidator', () => {
    it('validates in the current currency, with the allowed decimals for the message', () => {
      let currency = 'EUR';
      const control = new FormControl(
        '95.555',
        amountValidator(() => currency),
      );
      expect(control.errors).toEqual({ amountDecimals: { max: 2 } });

      currency = 'TND';
      control.updateValueAndValidity();
      expect(control.errors).toBeNull();

      control.setValue('abc');
      expect(control.errors).toEqual({ amountMalformed: { max: 3 } });
      control.setValue('0');
      expect(control.errors).toEqual({ amountNotPositive: { max: 3 } });
      control.setValue('  ');
      expect(control.errors).toBeNull();

      // Devise sans decimales : message dedie plutot que « 0 decimales au plus ».
      currency = 'JPY';
      control.setValue('1250.5');
      expect(control.errors).toEqual({ amountNoDecimals: { max: 0 } });
    });
  });

  describe('AMOUNT_ERROR_KEYS', () => {
    it('has a message for every error the validator can raise', () => {
      const names = [...Object.values(AMOUNT_ERRORS), AMOUNT_NO_DECIMALS].sort();
      expect(Object.keys(AMOUNT_ERROR_KEYS).sort()).toEqual(names);
    });

    it.each(Object.entries({ fr, ar, en }))(
      '%s translates each amount error under common.form',
      (_lang, file) => {
        const messages = file.common.form as Record<string, unknown>;
        for (const [name, key] of Object.entries(AMOUNT_ERROR_KEYS)) {
          expect(key).toBe(`common.form.${name}`);
          expect(typeof messages[name], key).toBe('string');
        }
      },
    );
  });
});
