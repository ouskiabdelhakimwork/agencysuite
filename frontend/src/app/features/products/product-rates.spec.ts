import { HttpErrorResponse } from '@angular/common/http';
import { registerAppLocales } from '../../core/i18n/locale-data';
import { rateError } from './product-rates';

function overlap(): HttpErrorResponse {
  return new HttpErrorResponse({
    status: 409,
    error: {
      type: 'urn:agencysuite:problem:rate-overlap',
      title: 'x',
      detail: 'x',
      conflictingRateId: '0190a1b2-0000-7000-8000-00000000000a',
      validFrom: '2027-01-01',
      validTo: '2027-03-31',
    },
  });
}

describe('rateError', () => {
  beforeAll(() => registerAppLocales());

  it.each([
    ['fr', '1 janv. 2027', '31 mars 2027'],
    ['en', 'Jan 1, 2027', 'Mar 31, 2027'],
    // Arabe : jour/mois/annee en chiffres latins, sans mois en lettres.
    ['ar', '01/01/2027', '31/03/2027'],
  ] as const)('gives the dates of the conflicting rate as written in %s', (lang, from, to) => {
    expect(rateError(overlap(), lang, 'EUR')).toEqual({
      key: 'suppliers.rates.overlap',
      params: { from, to },
    });
  });
});
