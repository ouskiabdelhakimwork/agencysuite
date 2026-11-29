import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import { SUPPLIER_TYPES, SupplierFields, SuppliersApi, isSupplierType } from './suppliers-api';

const BASE = '/api/v1/suppliers';
const ID = '0190a1b2-0000-7000-8000-0000000000a1';

const FIELDS: SupplierFields = {
  type: 'RIAD',
  name: 'Riad Atlas Test',
  ice: '001234567000089',
  email: 'reservation@riad.example.test',
  phone: '+212524000000',
  contactName: 'Nadia Test',
  addressLine: 'Derb Test',
  city: 'Marrakech',
  country: 'MA',
  defaultCurrency: 'EUR',
  paymentTerms: '30 jours',
  notes: null,
};

describe('SuppliersApi', () => {
  let api: SuppliersApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(SuppliersApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists the first page of active suppliers by name by default', async () => {
    const page = { items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 };
    const done = firstValueFrom(api.list());
    const req = http.expectOne((r) => r.url === BASE);
    expect(req.request.method).toBe('GET');
    expect(req.request.params.toString()).toBe('archived=false&page=0&size=25&sort=name');
    req.flush(page);
    expect(await done).toEqual(page);
  });

  it('sends the trimmed search and city, the type, the tab, the page and the sort', () => {
    void firstValueFrom(
      api.list({
        q: '  atlas ',
        type: 'RIAD',
        city: ' Marrakech ',
        archived: true,
        page: 2,
        sort: '-createdAt',
      }),
    );
    const params = http.expectOne((r) => r.url === BASE).request.params;
    expect(params.get('q')).toBe('atlas');
    expect(params.get('type')).toBe('RIAD');
    expect(params.get('city')).toBe('Marrakech');
    expect(params.get('archived')).toBe('true');
    expect(params.get('page')).toBe('2');
    expect(params.get('sort')).toBe('-createdAt');
  });

  it('leaves out a blank search and city', () => {
    void firstValueFrom(api.list({ q: '   ', city: ' ', type: null }));
    const params = http.expectOne((r) => r.url === BASE).request.params;
    expect(params.has('q')).toBe(false);
    expect(params.has('city')).toBe(false);
    expect(params.has('type')).toBe(false);
  });

  it('reads, creates with confirmDuplicate, and updates with the version', () => {
    void firstValueFrom(api.get(ID));
    expect(http.expectOne(`${BASE}/${ID}`).request.method).toBe('GET');

    void firstValueFrom(api.create({ ...FIELDS, confirmDuplicate: true }));
    const create = http.expectOne(BASE);
    expect(create.request.method).toBe('POST');
    expect(create.request.body).toEqual({ ...FIELDS, confirmDuplicate: true });

    void firstValueFrom(api.update(ID, { ...FIELDS, version: 4, confirmDuplicate: false }));
    const update = http.expectOne(`${BASE}/${ID}`);
    expect(update.request.method).toBe('PUT');
    expect(update.request.body).toEqual({ ...FIELDS, version: 4, confirmDuplicate: false });
  });

  it('archives and restores', () => {
    void firstValueFrom(api.archive(ID));
    expect(http.expectOne(`${BASE}/${ID}/archive`).request.method).toBe('POST');
    void firstValueFrom(api.restore(ID));
    expect(http.expectOne(`${BASE}/${ID}/restore`).request.method).toBe('POST');
  });

  it('knows the supplier types of the backend enum', () => {
    expect(SUPPLIER_TYPES).toHaveLength(12);
    expect(isSupplierType('RIAD')).toBe(true);
    expect(isSupplierType('riad')).toBe(false);
    expect(isSupplierType(null)).toBe(false);
  });
});
