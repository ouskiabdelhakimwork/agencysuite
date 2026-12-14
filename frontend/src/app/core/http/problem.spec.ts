import { HttpErrorResponse } from '@angular/common/http';
import { problemCode, problemDetail, problemProperty, readBlobProblem } from './problem';

function error(body: unknown, status = 409): HttpErrorResponse {
  return new HttpErrorResponse({ error: body, status });
}

describe('problem', () => {
  it('reads the code and the translated detail of a backend problem', () => {
    const e = error({ type: 'urn:agencysuite:problem:last-manager', detail: 'Dernier gérant.' });

    expect(problemCode(e)).toBe('last-manager');
    expect(problemDetail(e)).toBe('Dernier gérant.');
  });

  it.each([
    ['another type', { type: 'about:blank', detail: 'Internal: SQL state 23505' }],
    ['no type', { detail: 'boom' }],
    ['an empty detail', { type: 'urn:agencysuite:problem:x', detail: '  ' }],
    ['a text body', 'java.lang.NullPointerException'],
    ['no body', null],
  ])('gives no detail for %s', (_label, body) => {
    expect(problemDetail(error(body))).toBeNull();
  });

  it('reads an extra property of a backend problem only', () => {
    const candidates = [{ id: 'c1', name: 'Atlas Voyages', criteria: ['PHONE'] }];
    const duplicate = error({ type: 'urn:agencysuite:problem:possible-duplicate', candidates });

    expect(problemProperty(duplicate, 'candidates')).toEqual(candidates);
    expect(problemProperty(duplicate, 'missing')).toBeUndefined();
    expect(problemProperty(duplicate, 'toString')).toBeUndefined();
    expect(
      problemProperty(error({ type: 'about:blank', candidates }), 'candidates'),
    ).toBeUndefined();
  });

  it('ignores errors that are not HTTP errors', () => {
    expect(problemCode(new Error('x'))).toBeNull();
    expect(problemDetail({ error: { type: 'urn:agencysuite:problem:x', detail: 'y' } })).toBeNull();
  });

  describe('readBlobProblem', () => {
    const blobError = (text: string, status = 409) =>
      new HttpErrorResponse({
        error: new Blob([text], { type: 'application/problem+json' }),
        status,
        statusText: 'Conflict',
      });

    it('reads the problem that Angular leaves in a Blob when the response type is blob', async () => {
      const e = blobError(
        JSON.stringify({ type: 'urn:agencysuite:problem:file-quarantined', detail: 'En analyse.' }),
      );
      // Sans lecture, le corps est un Blob : ni code ni message
      expect(problemCode(e)).toBeNull();

      const read = await readBlobProblem(e);

      expect(problemCode(read)).toBe('file-quarantined');
      expect(problemDetail(read)).toBe('En analyse.');
      expect((read as HttpErrorResponse).status).toBe(409);
    });

    it.each([
      ['a body that is not JSON', 'java.lang.NullPointerException'],
      ['an empty body', ''],
    ])('gives back the original error for %s', async (_label, text) => {
      const e = blobError(text, 500);

      expect(await readBlobProblem(e)).toBe(e);
    });

    it('gives back an error that carries no Blob, and anything that is not an HTTP error', async () => {
      const plain = error({ type: 'urn:agencysuite:problem:x' });
      const other = new Error('x');

      expect(await readBlobProblem(plain)).toBe(plain);
      expect(await readBlobProblem(other)).toBe(other);
    });
  });
});
