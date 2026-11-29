import { HttpErrorResponse } from '@angular/common/http';
import { convertToParamMap } from '@angular/router';
import { duplicateCandidates, listStateParams, readListState } from './crm';

function conflict(body: unknown): HttpErrorResponse {
  return new HttpErrorResponse({ error: body, status: 409 });
}

describe('crm', () => {
  describe('duplicateCandidates', () => {
    it('reads customer and traveler candidates, ignoring malformed entries', () => {
      const error = conflict({
        type: 'urn:agencysuite:problem:possible-duplicate',
        detail: 'Doublon probable',
        candidates: [
          { id: 'c1', name: 'Atlas Voyages', criteria: ['PHONE', 'EMAIL'] },
          {
            id: 't1',
            lastName: 'Bennani',
            firstName: 'Yasmine',
            criteria: ['NAME_AND_BIRTH_DATE'],
          },
          { name: 'sans identifiant' },
          'texte',
        ],
      });

      expect(duplicateCandidates(error)).toEqual([
        { id: 'c1', name: 'Atlas Voyages', criteria: ['PHONE', 'EMAIL'] },
        { id: 't1', name: 'Bennani Yasmine', criteria: ['NAME_AND_BIRTH_DATE'] },
      ]);
    });

    it('is null for any other error', () => {
      expect(
        duplicateCandidates(conflict({ type: 'urn:agencysuite:problem:stale-version' })),
      ).toBeNull();
      expect(duplicateCandidates(new Error('x'))).toBeNull();
    });
  });

  describe('list state in the URL', () => {
    it('reads the state, the URL page starting at 1', () => {
      const state = readListState(
        convertToParamMap({ q: 'atlas', archived: 'true', page: '3', sort: '-createdAt' }),
      );
      expect(state).toEqual({ q: 'atlas', archived: true, page: 2, sort: '-createdAt' });
    });

    it('falls back to the defaults for unexpected values', () => {
      const state = readListState(
        convertToParamMap({ archived: 'yes', page: '-4', sort: 'password' }),
      );
      expect(state).toEqual({ q: '', archived: false, page: 0, sort: 'name' });
    });

    it('omits the default values from the URL', () => {
      expect(listStateParams({ q: '', archived: false, page: 0, sort: 'name' })).toEqual({
        q: null,
        archived: null,
        page: null,
        sort: null,
      });
      expect(listStateParams({ q: 'x', archived: true, page: 1, sort: '-updatedAt' })).toEqual({
        q: 'x',
        archived: 'true',
        page: '2',
        sort: '-updatedAt',
      });
    });
  });
});
