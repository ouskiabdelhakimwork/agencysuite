import { FormControl } from '@angular/forms';
import { isPlausiblePhone, phoneValidator } from './phone';

describe('phone', () => {
  it.each([
    ['a Moroccan mobile', '0661000000'],
    ['a Moroccan landline', '0524000000'],
    ['a Moroccan 07 and 08 number', '0712345678'],
    ['the Moroccan 08 range', '0808000000'],
    ['+212 then 9 digits', '+212661000000'],
    ['00212 then 9 digits', '00212524000000'],
    ['a French number', '+33612345678'],
    ['00 then 8 digits', '0012345678'],
    ['+ then 15 digits', '+123456789012345'],
  ])('accepts %s', (_label, value) => {
    expect(isPlausiblePhone(value)).toBe(true);
  });

  it.each([
    ['12 digits starting with 0 (lot 6a case)', '069865987854'],
    ['9 digits starting with 0', '066100000'],
    ['0 then a digit outside 5-8', '0412345678'],
    ['00 (no number)', '00'],
    ['0012, too short for an international number', '0012'],
    ['00 then 7 digits', '001234567'],
    ['+212 then a 0', '+212061000000'],
    ['+212 then 8 digits', '+21266100000'],
    ['+212 then 10 digits', '+2126610000000'],
    ['00212 then a 0', '002120612345678'],
    ['+ then 16 digits', '+1234567890123456'],
    ['+ alone', '+'],
    ['a number without 0 nor +', '661000000'],
    ['letters', '06abcdefgh'],
    ['a + in the middle', '06+1000000'],
    ['an extension', '0661000000 ext 2'],
  ])('refuses %s', (_label, value) => {
    expect(isPlausiblePhone(value)).toBe(false);
  });

  it.each([
    ['spaces', '06 61 00 00 00'],
    ['dots', '06.61.00.00.00'],
    ['dashes', '0661-000-000'],
    ['parentheses', '(+212) 6 61 00 00 00'],
    ['an international number with spaces', '+33 6 12 34 56 78'],
    ['surrounding spaces', '  0661000000  '],
  ])('ignores %s', (_label, value) => {
    expect(isPlausiblePhone(value)).toBe(true);
  });

  it('accepts an empty value, or spaces only (sent as null)', () => {
    expect(isPlausiblePhone('')).toBe(true);
    expect(isPlausiblePhone('   ')).toBe(true);
  });

  it('gives the "phone" error and keeps the value unchanged', () => {
    const control = new FormControl('06 98 65 98 78 54', phoneValidator());

    expect(control.errors).toEqual({ phone: true });
    expect(control.value).toBe('06 98 65 98 78 54');
    control.setValue('06 61 00 00 00');
    expect(control.errors).toBeNull();
    expect(control.value).toBe('06 61 00 00 00');
    control.setValue('');
    expect(control.errors).toBeNull();
  });
});
