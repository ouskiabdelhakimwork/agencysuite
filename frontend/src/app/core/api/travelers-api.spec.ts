import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import { GENDERS, TravelerFields, TravelersApi } from './travelers-api';

const BASE = '/api/v1/travelers';
const ID = '0190a1b2-0000-7000-8000-0000000000e1';
const CUSTOMER_ID = '0190a1b2-0000-7000-8000-0000000000c1';

const FIELDS: TravelerFields = {
  lastName: 'Bennani',
  firstName: 'Yasmine',
  lastNameAr: 'بناني',
  firstNameAr: 'ياسمين',
  gender: 'FEMALE',
  nationality: 'MA',
  email: null,
  phone: '+212600000002',
  dietary: null,
  emergencyContactName: null,
  emergencyContactPhone: null,
  notes: null,
};

describe('TravelersApi', () => {
  let api: TravelersApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(TravelersApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists the first page of active travelers by name by default', () => {
    void firstValueFrom(api.list());
    const req = http.expectOne((r) => r.url === BASE);
    expect(req.request.method).toBe('GET');
    expect(req.request.params.toString()).toBe('archived=false&page=0&size=25&sort=name');
    req.flush({});
  });

  it('sends the search, the customer, the page and the sort', () => {
    void firstValueFrom(
      api.list({
        q: ' ben ',
        customerId: CUSTOMER_ID,
        archived: true,
        page: 1,
        size: 10,
        sort: '-createdAt',
      }),
    );
    const req = http.expectOne((r) => r.url === BASE);
    const params = req.request.params;
    expect(params.get('q')).toBe('ben');
    expect(params.get('customerId')).toBe(CUSTOMER_ID);
    expect(params.get('archived')).toBe('true');
    expect(params.get('page')).toBe('1');
    expect(params.get('size')).toBe('10');
    expect(params.get('sort')).toBe('-createdAt');
    req.flush({});
  });

  it('creates with POST, the customers to link and confirmDuplicate', () => {
    const body = { ...FIELDS, customerIds: [CUSTOMER_ID], confirmDuplicate: true };
    void firstValueFrom(api.create(body));
    const req = http.expectOne(BASE);
    expect(req.request.method).toBe('POST');
    expect(req.request.body).toEqual(body);
    req.flush({}, { status: 201, statusText: 'Created' });
  });

  it('updates with PUT and the version, without birth fields when absent', () => {
    void firstValueFrom(api.update(ID, { ...FIELDS, version: 7 }));
    const req = http.expectOne(`${BASE}/${ID}`);
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({ ...FIELDS, version: 7 });
    expect('birthDate' in req.request.body).toBe(false);
    expect('birthPlace' in req.request.body).toBe(false);
    req.flush({});
  });

  it.each(['archive', 'restore'] as const)('calls POST /api/v1/travelers/{id}/%s', (action) => {
    void firstValueFrom(api[action](ID));
    const req = http.expectOne(`${BASE}/${ID}/${action}`);
    expect(req.request.method).toBe('POST');
    req.flush({});
  });

  it('links with PUT and unlinks with DELETE /travelers/{id}/customers/{customerId}', () => {
    void firstValueFrom(api.link(ID, CUSTOMER_ID));
    const link = http.expectOne(`${BASE}/${ID}/customers/${CUSTOMER_ID}`);
    expect(link.request.method).toBe('PUT');
    link.flush({});

    void firstValueFrom(api.unlink(ID, CUSTOMER_ID));
    const unlink = http.expectOne(`${BASE}/${ID}/customers/${CUSTOMER_ID}`);
    expect(unlink.request.method).toBe('DELETE');
    unlink.flush(null, { status: 204, statusText: 'No Content' });
  });

  it('knows the backend genders', () => {
    expect(GENDERS).toEqual(['FEMALE', 'MALE', 'UNSPECIFIED']);
  });
});
