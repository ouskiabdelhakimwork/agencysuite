import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import { RateFields, RatesApi, amountRejection, rateOverlap } from './rates-api';

const PRODUCT_ID = '0190a1b2-0000-7000-8000-0000000000b1';
const RATE_ID = '0190a1b2-0000-7000-8000-0000000000e1';
const BASE = `/api/v1/products/${PRODUCT_ID}/rates`;

const FIELDS: RateFields = {
  basis: 'DOUBLE',
  validFrom: '2027-01-01',
  validTo: '2027-03-31',
  purchase: { amount: '95.50', currency: 'EUR' },
  label: 'Basse saison',
};

function problem(code: string, extra: Record<string, unknown> = {}): HttpErrorResponse {
  return new HttpErrorResponse({
    status: code === 'validation-failed' ? 400 : 409,
    error: { type: `urn:agencysuite:problem:${code}`, title: 'x', detail: 'x', ...extra },
  });
}

describe('RatesApi', () => {
  let api: RatesApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(RatesApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists the active rates of a product, all dates by default', async () => {
    const done = firstValueFrom(api.list(PRODUCT_ID));
    const req = http.expectOne((r) => r.url === BASE);
    expect(req.request.method).toBe('GET');
    expect(req.request.params.toString()).toBe('archived=false');
    req.flush([]);
    expect(await done).toEqual([]);
  });

  it('sends the "valid on" date, the basis and the archived tab', () => {
    void firstValueFrom(
      api.list(PRODUCT_ID, { archived: true, basis: 'SINGLE', on: '2027-02-14' }),
    );
    const params = http.expectOne((r) => r.url === BASE).request.params;
    expect(params.get('archived')).toBe('true');
    expect(params.get('basis')).toBe('SINGLE');
    expect(params.get('on')).toBe('2027-02-14');
  });

  it('sends the amount as a string, never as a number', () => {
    void firstValueFrom(api.create(PRODUCT_ID, FIELDS));
    const create = http.expectOne(BASE);
    expect(create.request.method).toBe('POST');
    expect(create.request.body).toEqual(FIELDS);
    expect(typeof create.request.body.purchase.amount).toBe('string');
    expect(JSON.stringify(create.request.body)).toContain('"amount":"95.50"');
  });

  it('updates with the version, archives and restores a rate', () => {
    void firstValueFrom(api.update(PRODUCT_ID, RATE_ID, { ...FIELDS, version: 3 }));
    const update = http.expectOne(`${BASE}/${RATE_ID}`);
    expect(update.request.method).toBe('PUT');
    expect(update.request.body).toEqual({ ...FIELDS, version: 3 });

    void firstValueFrom(api.archive(PRODUCT_ID, RATE_ID));
    expect(http.expectOne(`${BASE}/${RATE_ID}/archive`).request.method).toBe('POST');
    void firstValueFrom(api.restore(PRODUCT_ID, RATE_ID));
    expect(http.expectOne(`${BASE}/${RATE_ID}/restore`).request.method).toBe('POST');
  });

  it('reads the conflicting rate of a rate-overlap problem', () => {
    expect(
      rateOverlap(
        problem('rate-overlap', {
          conflictingRateId: RATE_ID,
          validFrom: '2027-02-01',
          validTo: '2027-02-28',
        }),
      ),
    ).toEqual({ conflictingRateId: RATE_ID, validFrom: '2027-02-01', validTo: '2027-02-28' });
    expect(rateOverlap(problem('rate-overlap'))).toBeNull();
    expect(rateOverlap(problem('stale-version'))).toBeNull();
  });

  it('reads the reason of a refused amount', () => {
    expect(amountRejection(problem('validation-failed', { reason: 'TOO_MANY_DECIMALS' }))).toBe(
      'TOO_MANY_DECIMALS',
    );
    expect(amountRejection(problem('validation-failed', { reason: 'SOMETHING' }))).toBeNull();
    expect(amountRejection(problem('validation-failed'))).toBeNull();
    expect(amountRejection(problem('rate-overlap', { reason: 'TOO_LARGE' }))).toBeNull();
  });
});
