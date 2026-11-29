import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import { ProductFields, ProductsApi, isProductType } from './products-api';

const PRODUCTS = '/api/v1/products';
const SUPPLIER_ID = '0190a1b2-0000-7000-8000-0000000000a1';
const ID = '0190a1b2-0000-7000-8000-0000000000b1';

const FIELDS: ProductFields = {
  type: 'ACCOMMODATION',
  name: { fr: 'Chambre double vue jardin', ar: 'غرفة مزدوجة' },
  description: {},
  cancellationPolicy: null,
};

describe('ProductsApi', () => {
  let api: ProductsApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(ProductsApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('lists active products of active suppliers by name by default', () => {
    void firstValueFrom(api.list());
    const req = http.expectOne((r) => r.url === PRODUCTS);
    expect(req.request.method).toBe('GET');
    expect(req.request.params.toString()).toBe(
      'archived=false&supplierArchived=false&page=0&size=25&sort=name',
    );
  });

  it("lists a supplier's products, following the supplier's archived state", () => {
    void firstValueFrom(
      api.list({
        supplierId: SUPPLIER_ID,
        supplierArchived: true,
        archived: true,
        page: 1,
        q: ' double ',
        type: 'ACCOMMODATION',
      }),
    );
    const params = http.expectOne((r) => r.url === PRODUCTS).request.params;
    expect(params.get('supplierId')).toBe(SUPPLIER_ID);
    expect(params.get('supplierArchived')).toBe('true');
    expect(params.get('archived')).toBe('true');
    expect(params.get('page')).toBe('1');
    expect(params.get('q')).toBe('double');
    expect(params.get('type')).toBe('ACCOMMODATION');
  });

  it('creates under the supplier, then reads, updates with the version, archives, restores', () => {
    void firstValueFrom(api.create(SUPPLIER_ID, FIELDS));
    const create = http.expectOne(`/api/v1/suppliers/${SUPPLIER_ID}/products`);
    expect(create.request.method).toBe('POST');
    expect(create.request.body).toEqual(FIELDS);

    void firstValueFrom(api.get(ID));
    expect(http.expectOne(`${PRODUCTS}/${ID}`).request.method).toBe('GET');

    void firstValueFrom(api.update(ID, { ...FIELDS, version: 2 }));
    const update = http.expectOne(`${PRODUCTS}/${ID}`);
    expect(update.request.method).toBe('PUT');
    expect(update.request.body).toEqual({ ...FIELDS, version: 2 });

    void firstValueFrom(api.archive(ID));
    expect(http.expectOne(`${PRODUCTS}/${ID}/archive`).request.method).toBe('POST');
    void firstValueFrom(api.restore(ID));
    expect(http.expectOne(`${PRODUCTS}/${ID}/restore`).request.method).toBe('POST');
  });

  it('knows the product types of the backend enum', () => {
    expect(isProductType('ROOM_HIRE')).toBe(true);
    expect(isProductType('SPA')).toBe(false);
  });
});
