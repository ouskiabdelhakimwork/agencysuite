import { HttpErrorResponse, provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import {
  LOST_REASONS,
  REQUEST_CHANNELS,
  REQUEST_SORTS,
  REQUEST_STATUSES,
  RequestFields,
  RequestsApi,
  isRequestStatus,
  statusTransition,
} from './requests-api';

const BASE = '/api/v1/requests';
const ID = '0190a1b2-0000-7000-8000-0000000000a1';
const CUSTOMER_ID = '0190a1b2-0000-7000-8000-0000000000c1';
const OWNER_ID = '0190a1b2-0000-7000-8000-000000000001';

const FIELDS: RequestFields = {
  customerId: CUSTOMER_ID,
  channel: 'WHATSAPP',
  source: 'REFERRAL',
  ownerUserId: OWNER_ID,
  destination: 'Istanbul',
  departureDate: '2027-07-10',
  returnDate: '2027-07-17',
  datesNote: null,
  adults: 2,
  children: 1,
  budget: { amount: '25000.50', currency: 'MAD' },
  description: null,
};

function conflict(body: unknown): HttpErrorResponse {
  return new HttpErrorResponse({ status: 409, error: body });
}

describe('RequestsApi', () => {
  let api: RequestsApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(RequestsApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists the first page, newest first, by default', async () => {
    const page = { items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 };
    const done = firstValueFrom(api.list());
    const req = http.expectOne((r) => r.url === BASE);
    expect(req.request.method).toBe('GET');
    expect(req.request.params.toString()).toBe('page=0&size=25&sort=-createdAt');
    req.flush(page);
    expect(await done).toEqual(page);
  });

  it('repeats the status and sends every filter, the page and the sort', () => {
    void firstValueFrom(
      api.list({
        statuses: ['NEW', 'QUOTING'],
        ownerUserId: OWNER_ID,
        customerId: CUSTOMER_ID,
        channel: 'EMAIL',
        q: '  istanbul ',
        page: 2,
        size: 10,
        sort: '-statusChangedAt',
      }),
    );
    const req = http.expectOne((r) => r.url === BASE);
    expect(req.request.params.getAll('status')).toEqual(['NEW', 'QUOTING']);
    expect(req.request.params.toString()).toBe(
      `status=NEW&status=QUOTING&ownerUserId=${OWNER_ID}&customerId=${CUSTOMER_ID}` +
        '&channel=EMAIL&q=istanbul&page=2&size=10&sort=-statusChangedAt',
    );
    req.flush({ items: [], page: 2, size: 10, totalElements: 0, totalPages: 0 });
  });

  it('leaves out a blank search and empty filters', () => {
    void firstValueFrom(api.list({ statuses: [], q: '   ', ownerUserId: null, channel: null }));
    const req = http.expectOne((r) => r.url === BASE);
    expect(req.request.params.keys()).toEqual(['page', 'size', 'sort']);
    req.flush({ items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 });
  });

  it('reads, creates and updates with the version', () => {
    void firstValueFrom(api.get(ID));
    http.expectOne({ method: 'GET', url: `${BASE}/${ID}` }).flush({});

    void firstValueFrom(api.create(FIELDS));
    const created = http.expectOne({ method: 'POST', url: BASE });
    expect(created.request.body).toEqual(FIELDS);
    // Montant en chaine dans le JSON, jamais un nombre.
    expect(JSON.stringify(created.request.body)).toContain('"amount":"25000.50"');
    created.flush({});

    void firstValueFrom(api.update(ID, { ...FIELDS, version: 4 }));
    const updated = http.expectOne({ method: 'PUT', url: `${BASE}/${ID}` });
    expect(updated.request.body).toEqual({ ...FIELDS, version: 4 });
    updated.flush({});
  });

  it('changes the status with the version, and the reason for LOST', () => {
    void firstValueFrom(api.changeStatus(ID, { version: 3, status: 'QUOTING' }));
    const moved = http.expectOne({ method: 'POST', url: `${BASE}/${ID}/status` });
    expect(moved.request.body).toEqual({ version: 3, status: 'QUOTING' });
    moved.flush({});

    void firstValueFrom(
      api.changeStatus(ID, {
        version: 4,
        status: 'LOST',
        lostReason: 'PRICE',
        lostComment: 'Budget trop juste',
      }),
    );
    const lost = http.expectOne({ method: 'POST', url: `${BASE}/${ID}/status` });
    expect(lost.request.body).toEqual({
      version: 4,
      status: 'LOST',
      lostReason: 'PRICE',
      lostComment: 'Budget trop juste',
    });
    lost.flush({});
  });

  it('reads the statuses of a refused transition, and nothing else', () => {
    const type = 'urn:agencysuite:problem:invalid-status-transition';
    expect(statusTransition(conflict({ type, detail: 'x', from: 'NEW', to: 'WON' }))).toEqual({
      from: 'NEW',
      to: 'WON',
    });
    expect(statusTransition(conflict({ type, from: 'NEW', to: 'DONE' }))).toBeNull();
    expect(
      statusTransition(conflict({ type: 'urn:agencysuite:problem:stale-version' })),
    ).toBeNull();
    expect(statusTransition(new Error('x'))).toBeNull();
  });

  it('keeps the enums aligned on the backend', () => {
    expect(REQUEST_STATUSES).toEqual(['NEW', 'QUOTING', 'QUOTE_SENT', 'WON', 'LOST']);
    expect(REQUEST_CHANNELS).toEqual(['FORM', 'EMAIL', 'WHATSAPP', 'PHONE', 'WALK_IN']);
    expect(LOST_REASONS).toEqual([
      'PRICE',
      'COMPETITOR',
      'DATES_UNAVAILABLE',
      'PROJECT_CANCELLED',
      'NO_RESPONSE',
      'OTHER',
    ]);
    expect(REQUEST_SORTS).toEqual(['-createdAt', '-statusChangedAt', 'departureDate']);
    expect(isRequestStatus('LOST')).toBe(true);
    expect(isRequestStatus('lost')).toBe(false);
  });
});
