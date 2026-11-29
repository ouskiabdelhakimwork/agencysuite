import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import {
  CUSTOMER_SOURCES,
  CUSTOMER_TYPES,
  CustomerFields,
  CustomersApi,
  isCustomerType,
} from './customers-api';

const BASE = '/api/v1/customers';
const ID = '0190a1b2-0000-7000-8000-0000000000c1';
const CONTACT_ID = '0190a1b2-0000-7000-8000-0000000000d1';
const OWNER_ID = '0190a1b2-0000-7000-8000-000000000001';

const FIELDS: CustomerFields = {
  type: 'COMPANY',
  name: 'Atlas Événements',
  ice: '001234567000089',
  ifNumber: '12345678',
  rc: 'RC-1234',
  email: 'contact@atlas.example.test',
  phone: '+212522000000',
  addressLine: null,
  city: 'Casablanca',
  country: 'MA',
  preferredLocale: 'fr',
  sector: null,
  source: 'REFERRAL',
  ownerUserId: OWNER_ID,
  notes: null,
};

describe('CustomersApi', () => {
  let api: CustomersApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(CustomersApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists the first page of active customers by name by default', async () => {
    const page = { items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 };
    const done = firstValueFrom(api.list());
    const req = http.expectOne((r) => r.url === BASE);
    expect(req.request.method).toBe('GET');
    expect(req.request.params.toString()).toBe('archived=false&page=0&size=25&sort=name');
    req.flush(page);
    expect(await done).toEqual(page);
  });

  it('sends the search, the filters, the page and the sort', () => {
    void firstValueFrom(
      api.list({
        q: '  atlas ',
        type: 'COMPANY',
        ownerUserId: OWNER_ID,
        archived: true,
        page: 2,
        sort: '-updatedAt',
      }),
    );
    const req = http.expectOne((r) => r.url === BASE);
    const params = req.request.params;
    expect(params.get('q')).toBe('atlas');
    expect(params.get('type')).toBe('COMPANY');
    expect(params.get('ownerUserId')).toBe(OWNER_ID);
    expect(params.get('archived')).toBe('true');
    expect(params.get('page')).toBe('2');
    expect(params.get('size')).toBe('25');
    expect(params.get('sort')).toBe('-updatedAt');
    req.flush({});
  });

  it('omits an empty search and empty filters', () => {
    void firstValueFrom(api.list({ q: '   ', type: null, ownerUserId: null }));
    const req = http.expectOne((r) => r.url === BASE);
    expect(req.request.params.has('q')).toBe(false);
    expect(req.request.params.has('type')).toBe(false);
    expect(req.request.params.has('ownerUserId')).toBe(false);
    req.flush({});
  });

  it('reads a customer with GET /api/v1/customers/{id}', () => {
    void firstValueFrom(api.get(ID));
    expect(http.expectOne(`${BASE}/${ID}`).request.method).toBe('GET');
  });

  it('creates with POST and the exact body, confirmDuplicate included', () => {
    void firstValueFrom(api.create({ ...FIELDS, confirmDuplicate: true }));
    const req = http.expectOne(BASE);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual({ ...FIELDS, confirmDuplicate: true });
    req.flush({}, { status: 201, statusText: 'Created' });
  });

  it('updates with PUT, the version and confirmDuplicate', () => {
    void firstValueFrom(api.update(ID, { ...FIELDS, version: 3, confirmDuplicate: false }));
    const req = http.expectOne(`${BASE}/${ID}`);
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({ ...FIELDS, version: 3, confirmDuplicate: false });
    req.flush({});
  });

  it.each(['archive', 'restore'] as const)('calls POST /api/v1/customers/{id}/%s', (action) => {
    void firstValueFrom(api[action](ID));
    const req = http.expectOne(`${BASE}/${ID}/${action}`);
    expect(req.request.method).toBe('POST');
    req.flush({});
  });

  it('adds, updates (with version) and deletes a contact', () => {
    const contact = {
      fullName: 'Salma Idrissi',
      jobTitle: 'Office manager',
      email: null,
      phone: '+212600000001',
      isPrimary: true,
    };
    void firstValueFrom(api.addContact(ID, contact));
    const add = http.expectOne(`${BASE}/${ID}/contacts`);
    expect(add.request.method).toBe('POST');
    expect(add.request.body).toEqual(contact);
    add.flush({}, { status: 201, statusText: 'Created' });

    void firstValueFrom(api.updateContact(ID, CONTACT_ID, { ...contact, version: 4 }));
    const update = http.expectOne(`${BASE}/${ID}/contacts/${CONTACT_ID}`);
    expect(update.request.method).toBe('PUT');
    expect(update.request.body).toEqual({ ...contact, version: 4 });
    update.flush({});

    void firstValueFrom(api.deleteContact(ID, CONTACT_ID));
    const remove = http.expectOne(`${BASE}/${ID}/contacts/${CONTACT_ID}`);
    expect(remove.request.method).toBe('DELETE');
    remove.flush(null, { status: 204, statusText: 'No Content' });
  });

  it('knows the backend customer types and sources', () => {
    expect(CUSTOMER_TYPES).toEqual(['INDIVIDUAL', 'COMPANY']);
    expect(CUSTOMER_SOURCES).toEqual([
      'WEBSITE',
      'WHATSAPP',
      'PHONE',
      'EMAIL',
      'WALK_IN',
      'REFERRAL',
      'SOCIAL_MEDIA',
      'TRADE_SHOW',
      'OTHER',
    ]);
    expect(isCustomerType('COMPANY')).toBe(true);
    expect(isCustomerType('PARTNER')).toBe(false);
  });
});
