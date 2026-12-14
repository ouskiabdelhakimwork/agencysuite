import { HttpErrorResponse } from '@angular/common/http';
import { convertToParamMap } from '@angular/router';
import { registerAppLocales } from '../../core/i18n/locale-data';
import {
  initials,
  needDateParts,
  needDates,
  peopleText,
  readRequestsState,
  relativeAge,
  requestsStateParams,
  statusChangeError,
} from './requests-shared';

const NOW = Date.parse('2026-11-30T12:00:00Z');
const OWNER = '0190a1b2-0000-7000-8000-000000000001';

function ago(ms: number): string {
  return new Date(NOW - ms).toISOString();
}

describe('requests shared', () => {
  beforeAll(() => registerAppLocales());

  describe('relativeAge', () => {
    const minute = 60_000;
    const hour = 60 * minute;
    const day = 24 * hour;

    it.each([
      [
        'fr',
        3 * day,
        new Intl.RelativeTimeFormat('fr', { numeric: 'auto', style: 'short' }).format(-3, 'day'),
      ],
      ['en', 3 * day, '3 days ago'],
      ['en', 1 * day, 'yesterday'],
      ['en', 5 * hour, '5 hr. ago'],
      ['en', 10 * minute, '10 min. ago'],
      ['en', 0, 'now'],
      ['en', 45 * day, 'last mo.'],
      ['en', 800 * day, '2 yr. ago'],
    ])('%s, %d ms -> %s', (lang, elapsed, expected) => {
      expect(relativeAge(ago(elapsed), NOW, lang)).toBe(expected);
    });

    it('keeps Latin digits in Arabic', () => {
      const text = relativeAge(ago(3 * day), NOW, 'ar');
      expect(text).toContain('3');
      expect(text).not.toMatch(/[٠-٩]/);
    });

    it('counts a future or unreadable instant as now', () => {
      expect(relativeAge(new Date(NOW + day).toISOString(), NOW, 'en')).toBe('now');
      expect(relativeAge('not a date', NOW, 'en')).toBe('now');
    });
  });

  it('takes the initials of the first two words', () => {
    expect(initials('Zineb Manager')).toBe('ZM');
    expect(initials('  ali  ben salah ')).toBe('AB');
    expect(initials('زينب العلوي')).toBe('زا');
    expect(initials('')).toBe('?');
    expect(initials(null)).toBe('?');
  });

  it('shows the dates, the departure alone, or the dates note', () => {
    const none = { departureDate: null, returnDate: null, datesNote: null };
    expect(
      needDates({ ...none, departureDate: '2027-07-10', returnDate: '2027-07-17' }, 'en'),
    ).toBe('Jul 10, 2027 – Jul 17, 2027');
    expect(needDates({ ...none, departureDate: '2027-07-10' }, 'fr')).toBe('10 juil. 2027');
    // Arabe : jour/mois/annee en chiffres latins, sans mois en lettres.
    expect(
      needDates({ ...none, departureDate: '2027-07-10', returnDate: '2027-07-17' }, 'ar'),
    ).toBe('10/07/2027 – 17/07/2027');
    expect(needDates({ ...none, datesNote: 'mi-juillet' }, 'fr')).toBe('mi-juillet');
    expect(needDates({ ...none, datesNote: '  ' }, 'fr')).toBeNull();
    expect(needDates(none, 'fr')).toBeNull();
  });

  it('gives the dates one by one, and none for a dates note', () => {
    const none = { departureDate: null, returnDate: null };
    expect(needDateParts({ departureDate: '2027-07-10', returnDate: '2027-07-17' }, 'fr')).toEqual([
      '10 juil. 2027',
      '17 juil. 2027',
    ]);
    expect(needDateParts({ ...none, departureDate: '2027-07-10' }, 'fr')).toEqual([
      '10 juil. 2027',
    ]);
    expect(needDateParts({ departureDate: '2027-07-10', returnDate: '2027-07-17' }, 'ar')).toEqual([
      '10/07/2027',
      '17/07/2027',
    ]);
    expect(needDateParts(none, 'fr')).toEqual([]);
    // Le retour sans depart n'est pas affiche (comme needDates).
    expect(needDateParts({ ...none, returnDate: '2027-07-17' }, 'fr')).toEqual([]);
  });

  it('shows the children only when there are some', () => {
    expect(peopleText({ adults: 2, children: 0 })).toBe('2');
    expect(peopleText({ adults: 2, children: 1 })).toBe('2 + 1');
  });

  describe('URL state', () => {
    it('defaults to the columns', () => {
      expect(readRequestsState(convertToParamMap({}))).toEqual({
        view: 'board',
        q: '',
        ownerUserId: null,
        channel: null,
        statuses: [],
        sort: '-createdAt',
        page: 0,
      });
    });

    it('reads the list state, ignoring unknown values and duplicates', () => {
      const state = readRequestsState(
        convertToParamMap({
          view: 'list',
          q: 'istanbul',
          ownerUserId: OWNER,
          channel: 'EMAIL',
          status: ['LOST', 'NEW', 'DONE', 'NEW'],
          sort: 'departureDate',
          page: '3',
        }),
      );
      expect(state).toEqual({
        view: 'list',
        q: 'istanbul',
        ownerUserId: OWNER,
        channel: 'EMAIL',
        statuses: ['NEW', 'LOST'],
        sort: 'departureDate',
        page: 2,
      });
      const bad = readRequestsState(
        convertToParamMap({
          view: 'grid',
          ownerUserId: 'me',
          channel: 'FAX',
          sort: 'x',
          page: '-1',
        }),
      );
      expect(bad).toMatchObject({
        view: 'board',
        ownerUserId: null,
        channel: null,
        sort: '-createdAt',
        page: 0,
      });
    });

    it('writes only what differs from the defaults, and nothing list-only for the columns', () => {
      const list = readRequestsState(
        convertToParamMap({
          view: 'list',
          status: ['NEW', 'WON'],
          sort: 'departureDate',
          page: '2',
          q: 'x',
        }),
      );
      expect(requestsStateParams(list)).toEqual({
        view: 'list',
        q: 'x',
        ownerUserId: null,
        channel: null,
        status: ['NEW', 'WON'],
        sort: 'departureDate',
        page: '2',
      });
      expect(requestsStateParams({ ...list, view: 'board' })).toEqual({
        view: null,
        q: 'x',
        ownerUserId: null,
        channel: null,
        status: null,
        sort: null,
        page: null,
      });
    });
  });

  it('translates a refused transition with the status labels', () => {
    const translate = { instant: (key: string) => `[${key}]` } as never;
    const error = new HttpErrorResponse({
      status: 409,
      error: { type: 'urn:agencysuite:problem:invalid-status-transition', from: 'NEW', to: 'WON' },
    });
    expect(statusChangeError(error, translate)).toEqual({
      key: 'crm.requests.errors.invalidTransition',
      params: { from: '[crm.requests.status.NEW]', to: '[crm.requests.status.WON]' },
      stale: true,
    });
    const stale = new HttpErrorResponse({
      status: 409,
      error: { type: 'urn:agencysuite:problem:stale-version', detail: 'x' },
    });
    expect(statusChangeError(stale, translate)).toEqual({
      key: 'crm.requests.errors.stale',
      stale: true,
    });
    expect(statusChangeError(new Error('x'), translate)).toEqual({ key: 'common.genericError' });
  });
});
