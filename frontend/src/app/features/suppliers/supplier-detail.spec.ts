import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import fr from '../../../../public/i18n/fr.json';
import { PageResponse } from '../../core/api/crm';
import { ProductItem } from '../../core/api/products-api';
import { SupplierResponse } from '../../core/api/suppliers-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import { registerAppLocales } from '../../core/i18n/locale-data';
import { SupplierDetail } from './supplier-detail';

const BASE = '/api/v1/suppliers';
const PRODUCTS = '/api/v1/products';
const ME_ID = '0190a1b2-0000-7000-8000-000000000001';
const S1 = '0190a1b2-0000-7000-8000-0000000000a1';
const S2 = '0190a1b2-0000-7000-8000-0000000000a2';
const S3 = '0190a1b2-0000-7000-8000-0000000000a3';
const P1 = '0190a1b2-0000-7000-8000-0000000000b1';
const P2 = '0190a1b2-0000-7000-8000-0000000000b2';
const CONFLICT = { status: 409, statusText: 'Conflict' };

const RIAD: SupplierResponse = {
  id: S1,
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
  paymentTerms: '30 jours fin de mois',
  notes: null,
  archived: false,
  archivedAt: null,
  version: 1,
  createdAt: '2026-11-02T09:00:00Z',
  updatedAt: '2026-11-03T10:30:00Z',
};

const ARCHIVED: SupplierResponse = { ...RIAD, archived: true, archivedAt: '2026-11-10T08:00:00Z' };

const PRODUCT_ITEMS: ProductItem[] = [
  {
    id: P1,
    type: 'ACCOMMODATION',
    name: { fr: 'Chambre double', ar: 'غرفة مزدوجة' },
    supplier: { id: S1, name: 'Riad Atlas Test', archived: false, defaultCurrency: 'EUR' },
    archived: false,
  },
  {
    id: P2,
    type: 'CATERING',
    name: { ar: 'عشاء مغربي' },
    supplier: { id: S1, name: 'Riad Atlas Test', archived: false, defaultCurrency: 'EUR' },
    archived: false,
  },
];

function profile(permissions: string[]) {
  return {
    id: ME_ID,
    email: 'zineb.manager@example.test',
    fullName: 'Zineb Manager',
    agency: { id: '0190a1b2-0000-7000-8000-000000000002', name: 'Agence Test' },
    roles: ['MANAGER'],
    permissions,
  };
}

function problem(code: string, detail: string, extra: Record<string, unknown> = {}) {
  return { type: `urn:agencysuite:problem:${code}`, title: 'x', status: 409, detail, ...extra };
}

const BAD_REQUEST = { status: 400, statusText: 'Bad Request' };
const INVALID_FIELDS = 'Un ou plusieurs champs sont manquants ou invalides.';

/** 400 validation-failed, avec ou sans liste `errors`. */
function validationFailed(errors?: { field: string | null; code: string }[]) {
  return {
    ...problem('validation-failed', INVALID_FIELDS, { status: 400 }),
    ...(errors ? { errors } : {}),
  };
}

function productPage(items: ProductItem[]): PageResponse<ProductItem> {
  return { items, page: 0, size: 25, totalElements: items.length, totalPages: 1 };
}

@Component({ template: '' })
class Stub {}

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

describe('SupplierDetail', () => {
  let http: HttpTestingController;
  let harness: RouterTestingHarness;
  let el: HTMLElement;

  beforeAll(() => registerAppLocales());

  afterEach(() => {
    http.verify();
    document.documentElement.lang = 'fr';
    document.documentElement.dir = 'ltr';
  });

  async function settle(): Promise<void> {
    await sleep(0);
    await harness.fixture.whenStable();
    harness.detectChanges();
    await sleep(0);
    harness.detectChanges();
  }

  async function render(
    url: string,
    options: { permissions?: string[]; supplier?: SupplierResponse } = {},
  ): Promise<void> {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        provideRouter([
          { path: 'suppliers', component: Stub },
          { path: 'suppliers/new', component: SupplierDetail },
          { path: 'suppliers/:id', component: SupplierDetail },
          { path: 'products/:id', component: Stub },
        ]),
      ],
    });
    TestBed.inject(TranslateService).setTranslation('fr', fr);
    TestBed.inject(LanguageService).use('fr');
    http = TestBed.inject(HttpTestingController);
    const me = TestBed.inject(CurrentUserService).load();
    http.expectOne('/api/v1/me').flush(profile(options.permissions ?? ['supplier.write']));
    await me;

    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(url);
    el = harness.routeNativeElement!;
    if (options.supplier) {
      http.expectOne(`${BASE}/${options.supplier.id}`).flush(options.supplier);
    }
    await settle();
  }

  function text(selector: string, root: ParentNode = el): string | undefined {
    return root.querySelector(selector)?.textContent?.replace(/\s+/g, ' ').trim();
  }

  function click(selector: string, root: ParentNode = el): void {
    const element = root.querySelector<HTMLElement>(selector);
    if (!element) {
      throw new Error(`${selector} not found`);
    }
    element.click();
  }

  function type(selector: string, value: string): void {
    const input = el.querySelector<HTMLInputElement>(selector)!;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    input.dispatchEvent(new Event('blur'));
  }

  function choose(selector: string, value: string): void {
    const select = el.querySelector<HTMLSelectElement>(selector)!;
    select.value = value;
    select.dispatchEvent(new Event('change'));
  }

  function inputValue(selector: string): string | undefined {
    return el.querySelector<HTMLInputElement>(selector)?.value;
  }

  async function submit(selector = 'form.supplier-form'): Promise<void> {
    el.querySelector<HTMLFormElement>(selector)!.dispatchEvent(new Event('submit'));
    await settle();
  }

  function expectPut(id: string): TestRequest {
    return http.expectOne((r) => r.url === `${BASE}/${id}` && r.method === 'PUT');
  }

  function productsRequest(): TestRequest {
    return http.expectOne((r) => r.url === PRODUCTS && r.method === 'GET');
  }

  async function openProducts(items = PRODUCT_ITEMS): Promise<TestRequest> {
    click('.tab-products');
    await settle();
    const req = productsRequest();
    req.flush(productPage(items));
    await settle();
    return req;
  }

  describe('supplier page', () => {
    it('shows the supplier with ICE, contact, currency and the two tabs', async () => {
      await render(`/suppliers/${S1}`, { supplier: RIAD });

      expect(text('h1')).toBe('Riad Atlas Test');
      expect(text('.supplier-type')).toBe(fr.suppliers.type.RIAD);
      expect(text('.value-ice')).toBe('001234567000089');
      expect(el.querySelector('.value-ice bdi')?.getAttribute('dir')).toBe('ltr');
      expect(text('.value-contact')).toBe('Nadia Test');
      expect(text('.value-email')).toBe('reservation@riad.example.test');
      expect(el.querySelector('.value-phone bdi')?.getAttribute('dir')).toBe('ltr');
      expect(text('.value-city')).toBe('Marrakech');
      expect(text('.value-country')).toBe('Maroc');
      expect(text('.value-currency')).toMatch(/^EUR — euro$/i);
      expect(text('.value-payment-terms')).toBe('30 jours fin de mois');
      expect(
        Array.from(el.querySelectorAll('.tabs [role="tab"]')).map((t) => t.textContent?.trim()),
      ).toEqual([fr.suppliers.detail.tabs.info, fr.suppliers.detail.tabs.products]);
      expect(el.querySelector('.archived-banner')).toBeNull();
      expect(el.querySelector('button.edit')).not.toBeNull();
      expect(el.querySelector('button.archive')).not.toBeNull();
    });

    it('is read-only without supplier.write, even with crm.write', async () => {
      await render(`/suppliers/${S1}`, { supplier: RIAD, permissions: ['crm.write'] });

      expect(text('h1')).toBe('Riad Atlas Test');
      expect(el.querySelector('button.edit')).toBeNull();
      expect(el.querySelector('button.archive')).toBeNull();
      await openProducts();
      expect(el.querySelectorAll('table.products tbody tr')).toHaveLength(2);
      expect(el.querySelector('button.new-product')).toBeNull();
    });

    it('shows a translated message for an unknown supplier, without request for a bad id', async () => {
      await render(`/suppliers/${S3}`);
      http.expectOne(`${BASE}/${S3}`).flush(problem('not-found', 'x'), {
        status: 404,
        statusText: 'Not Found',
      });
      await settle();
      expect(text('.not-found')).toBe(fr.suppliers.detail.notFound);

      await harness.navigateByUrl('/suppliers/42');
      await settle();
      http.expectNone((r) => r.url.startsWith(BASE));
      expect(text('.not-found')).toBe(fr.suppliers.detail.notFound);
    });
  });

  describe('creation and edition', () => {
    it('creates a supplier with Morocco and MAD by default, then opens its page', async () => {
      await render('/suppliers/new');

      expect(text('h1')).toBe(fr.suppliers.detail.newTitle);
      expect(inputValue('select[name="type"]')).toBe('HOTEL');
      expect(inputValue('select[name="country"]')).toBe('MA');
      expect(inputValue('select[name="defaultCurrency"]')).toBe('MAD');
      const currencies = Array.from(
        el.querySelectorAll<HTMLOptionElement>('select[name="defaultCurrency"] option'),
      ).map((o) => o.value);
      expect(currencies.slice(0, 6)).toEqual(['MAD', 'EUR', 'USD', 'SAR', 'TRY', 'GBP']);
      expect(currencies).toContain('JPY');
      // Pas d'avertissement sur les tarifs a la creation.
      choose('select[name="defaultCurrency"]', 'EUR');
      await settle();
      expect(el.querySelector('.currency-kept')).toBeNull();

      choose('select[name="type"]', 'RIAD');
      type('input[name="name"]', '  Riad Atlas Test ');
      type('input[name="email"]', 'reservation@riad.example.test');
      await submit();

      const req = http.expectOne((r) => r.url === BASE && r.method === 'POST');
      expect(req.request.body).toEqual({
        type: 'RIAD',
        name: 'Riad Atlas Test',
        ice: null,
        email: 'reservation@riad.example.test',
        phone: null,
        contactName: null,
        addressLine: null,
        city: null,
        country: 'MA',
        defaultCurrency: 'EUR',
        paymentTerms: null,
        notes: null,
        confirmDuplicate: false,
      });
      req.flush(RIAD, { status: 201, statusText: 'Created' });
      await settle();
      http.expectOne(`${BASE}/${S1}`).flush(RIAD);
      await settle();
      expect(TestBed.inject(Router).url).toBe(`/suppliers/${S1}`);
    });

    it('refuses an ICE that is not 15 digits and a blank name, without request', async () => {
      await render('/suppliers/new');

      type('input[name="name"]', '   ');
      type('input[name="ice"]', '12345');
      await submit();

      http.expectNone((r) => r.method === 'POST');
      expect(text('input[name="ice"] + app-field-error')).toBe(fr.crm.customers.errors.ice);
      expect(text('input[name="name"] + app-field-error')).toBe(fr.common.form.required);
    });

    it('warns that existing rates keep their currency when the default changes', async () => {
      await render(`/suppliers/${S1}`, { supplier: RIAD });
      click('button.edit');
      await settle();

      expect(inputValue('select[name="defaultCurrency"]')).toBe('EUR');
      expect(el.querySelector('.currency-kept')).toBeNull();
      choose('select[name="defaultCurrency"]', 'MAD');
      await settle();
      expect(text('.currency-kept')).toBe(fr.suppliers.detail.currencyKept);

      await submit();
      const put = expectPut(S1);
      expect(put.request.body.defaultCurrency).toBe('MAD');
      expect(put.request.body.version).toBe(1);
      put.flush({ ...RIAD, defaultCurrency: 'MAD', version: 2 });
      await settle();
      expect(text('.value-currency')).toMatch(/^MAD — /);
      expect(text('app-notice')).toContain(fr.suppliers.detail.saved);
    });

    it('keeps the input until "Reload" replaces it after a stale version', async () => {
      await render(`/suppliers/${S1}`, { supplier: RIAD });
      click('button.edit');
      await settle();
      type('input[name="city"]', 'Essaouira');
      await submit();
      expectPut(S1).flush(problem('stale-version', 'x'), CONFLICT);
      await settle();

      expect(text('.supplier-form .form-error')).toContain(fr.common.stale.message);
      expect(inputValue('input[name="city"]')).toBe('Essaouira');
      click('.supplier-form button.reload');
      await settle();
      http.expectOne(`${BASE}/${S1}`).flush({ ...RIAD, city: 'Agadir', version: 5 });
      await settle();

      expect(inputValue('input[name="city"]')).toBe('Agadir');
      await submit();
      expect(expectPut(S1).request.body.version).toBe(5);
    });
  });

  describe('field errors', () => {
    async function createWithPhone(phone: string): Promise<TestRequest> {
      await render('/suppliers/new');
      type('input[name="name"]', 'Hotel Test');
      type('input[name="phone"]', phone);
      await submit();
      return http.expectOne((r) => r.url === BASE && r.method === 'POST');
    }

    it('flags an implausible phone before sending, then sends the input unchanged', async () => {
      await render('/suppliers/new');
      type('input[name="name"]', 'Hotel Test');
      type('input[name="phone"]', '069865987854');
      await settle();

      expect(text('input[name="phone"] + app-field-error')).toBe(fr.common.form.phone);
      await submit();
      http.expectNone((r) => r.method === 'POST');

      type('input[name="phone"]', '06 61 00 00 00');
      await submit();
      const req = http.expectOne((r) => r.url === BASE && r.method === 'POST');
      expect(req.request.body.phone).toBe('06 61 00 00 00');
    });

    it('shows the server error under its field without the banner, until the field changes', async () => {
      const req = await createWithPhone('0612345678');
      req.flush(validationFailed([{ field: 'phone', code: 'INVALID_PHONE' }]), BAD_REQUEST);
      await settle();

      expect(text('input[name="phone"] + app-field-error')).toBe(
        fr.common.validation.INVALID_PHONE,
      );
      expect(el.querySelector('.supplier-form .form-error')).toBeNull();
      expect(inputValue('input[name="phone"]')).toBe('0612345678');

      type('input[name="phone"]', '0612345679');
      await settle();
      expect(text('input[name="phone"] + app-field-error')).toBe('');
      await submit();
      http.expectOne((r) => r.url === BASE && r.method === 'POST');
    });

    it('shows an unknown code with the generic message', async () => {
      const req = await createWithPhone('0612345678');
      req.flush(validationFailed([{ field: 'phone', code: 'TOO_FANCY' }]), BAD_REQUEST);
      await settle();

      expect(text('input[name="phone"] + app-field-error')).toBe(fr.common.validation.INVALID);
    });

    it('keeps the banner without errors, or when an error names no field of the form', async () => {
      const first = await createWithPhone('0612345678');
      first.flush(validationFailed(), BAD_REQUEST);
      await settle();
      expect(text('.supplier-form .form-error')).toBe(INVALID_FIELDS);

      await submit();
      http
        .expectOne((r) => r.url === BASE && r.method === 'POST')
        .flush(validationFailed([{ field: 'version', code: 'REQUIRED' }]), BAD_REQUEST);
      await settle();
      expect(text('.supplier-form .form-error')).toBe(INVALID_FIELDS);
    });
  });

  describe('possible duplicate', () => {
    it('lists the candidates (ICE, e-mail, phone) and confirms on "Save anyway"', async () => {
      await render('/suppliers/new');
      type('input[name="name"]', 'Riad Atlas Bis');
      type('input[name="ice"]', '001234567000089');
      await submit();
      const first = http.expectOne((r) => r.url === BASE && r.method === 'POST');
      first.flush(
        problem('possible-duplicate', 'Doublon probable', {
          candidates: [{ id: S1, name: 'Riad Atlas Test', criteria: ['ICE', 'PHONE'] }],
        }),
        CONFLICT,
      );
      await settle();

      const dialog = el.querySelector('app-duplicate-dialog [role="dialog"]')!;
      expect(text('.candidate-name', dialog)).toBe('Riad Atlas Test');
      expect(text('.criteria', dialog)).toBe('En commun : ICE, Téléphone');
      expect(dialog.querySelector('a.open')?.getAttribute('href')).toBe(`/suppliers/${S1}`);
      expect(inputValue('input[name="name"]')).toBe('Riad Atlas Bis');

      click('app-duplicate-dialog button.confirm');
      await settle();
      const second = http.expectOne((r) => r.url === BASE && r.method === 'POST');
      expect(second.request.body).toEqual({ ...first.request.body, confirmDuplicate: true });
      second.flush({ ...RIAD, id: S2 }, { status: 201, statusText: 'Created' });
      await settle();
      http.expectOne(`${BASE}/${S2}`).flush({ ...RIAD, id: S2 });
      await settle();
      expect(TestBed.inject(Router).url).toBe(`/suppliers/${S2}`);
    });

    it('keeps the form and sends nothing when the dialog is closed', async () => {
      await render(`/suppliers/${S1}`, { supplier: RIAD });
      click('button.edit');
      await settle();
      type('input[name="phone"]', '+212524111111');
      await submit();
      expectPut(S1).flush(
        problem('possible-duplicate', 'x', {
          candidates: [{ id: S2, name: 'Riad Voisin', criteria: ['PHONE'] }],
        }),
        CONFLICT,
      );
      await settle();

      click('app-duplicate-dialog button.cancel');
      await settle();
      http.expectNone((r) => r.method === 'PUT');
      expect(el.querySelector('app-duplicate-dialog')).toBeNull();
      expect(inputValue('input[name="phone"]')).toBe('+212524111111');
    });
  });

  describe('archiving', () => {
    it('archives after confirmation, shows the banner, then restores', async () => {
      await render(`/suppliers/${S1}`, { supplier: RIAD });

      click('button.archive');
      await settle();
      expect(text('app-confirm-dialog .title')).toBe(fr.suppliers.detail.confirmArchive.title);
      expect(text('app-confirm-dialog .subject')).toBe('Riad Atlas Test');
      click('app-confirm-dialog button.confirm');
      await settle();
      http.expectOne(`${BASE}/${S1}/archive`).flush(ARCHIVED);
      await settle();

      expect(text('.archived-banner span')).toBe(fr.suppliers.detail.archivedBanner);
      expect(el.querySelector('button.archive')).toBeNull();
      click('.archived-banner button.restore');
      await settle();
      http.expectOne(`${BASE}/${S1}/restore`).flush({ ...RIAD, version: 3 });
      await settle();
      expect(el.querySelector('.archived-banner')).toBeNull();
      expect(text('app-notice')).toContain(fr.suppliers.detail.restoredDone);
    });

    it('sends nothing when the confirmation is cancelled', async () => {
      await render(`/suppliers/${S1}`, { supplier: RIAD });

      click('button.archive');
      await settle();
      click('app-confirm-dialog button.cancel');
      await settle();

      http.expectNone((r) => r.url.endsWith('/archive'));
      expect(el.querySelector('app-confirm-dialog')).toBeNull();
    });
  });

  describe('products tab', () => {
    it("lists the supplier's active products with names in the interface language", async () => {
      await render(`/suppliers/${S1}`, { supplier: RIAD });

      const req = await openProducts();
      const params = req.request.params;
      expect(params.get('supplierId')).toBe(S1);
      expect(params.get('supplierArchived')).toBe('false');
      expect(params.get('archived')).toBe('false');
      const rows = Array.from(el.querySelectorAll('table.products tbody tr'));
      expect(rows.map((r) => text('.name', r))).toEqual(['Chambre double', 'عشاء مغربي']);
      // Nom arabe seul : repli, en droite-a-gauche.
      const arabic = rows[1].querySelector('.name bdi')!;
      expect(arabic.getAttribute('lang')).toBe('ar');
      expect(arabic.getAttribute('dir')).toBe('rtl');
      expect(rows[0].querySelector('a')?.getAttribute('href')).toBe(`/products/${P1}`);
      expect(text('.type', rows[1])).toBe(fr.suppliers.productType.CATERING);
      expect(el.querySelector('button.new-product')).not.toBeNull();
    });

    it('switches to the archived products', async () => {
      await render(`/suppliers/${S1}`, { supplier: RIAD });
      await openProducts();

      click('.supplier-products .tab-archived');
      await settle();
      const req = productsRequest();
      expect(req.request.params.get('archived')).toBe('true');
      req.flush(productPage([]));
      await settle();
      expect(text('.supplier-products .empty')).toBe(fr.suppliers.products.empty);
    });

    it("follows an archived supplier and hides 'New product'", async () => {
      await render(`/suppliers/${S1}`, { supplier: ARCHIVED });

      const req = await openProducts();
      expect(req.request.params.get('supplierArchived')).toBe('true');
      expect(el.querySelector('button.new-product')).toBeNull();
    });

    it('creates a product with names in French and Arabic, then opens it', async () => {
      await render(`/suppliers/${S1}`, { supplier: RIAD });
      await openProducts();

      click('button.new-product');
      await settle();
      const arabic = el.querySelector<HTMLInputElement>('.product-form input[name="name-ar"]')!;
      expect(arabic.getAttribute('dir')).toBe('rtl');
      expect(arabic.getAttribute('lang')).toBe('ar');
      expect(
        el.querySelector('.product-form textarea[name="description-ar"]')?.getAttribute('dir'),
      ).toBe('rtl');
      expect(el.querySelector('.product-form input[name="name-fr"]')?.getAttribute('dir')).toBe(
        'ltr',
      );

      type('.product-form input[name="name-fr"]', ' Chambre double vue jardin ');
      type('.product-form input[name="name-ar"]', 'غرفة مزدوجة');
      await submit('form.product-form');

      const req = http.expectOne((r) => r.url === `${BASE}/${S1}/products` && r.method === 'POST');
      expect(req.request.body).toEqual({
        type: 'ACCOMMODATION',
        name: { fr: 'Chambre double vue jardin', ar: 'غرفة مزدوجة' },
        description: {},
        cancellationPolicy: null,
      });
      req.flush({ id: P1 }, { status: 201, statusText: 'Created' });
      await settle();
      expect(TestBed.inject(Router).url).toBe(`/products/${P1}`);
    });

    it('asks for a name in at least one language', async () => {
      await render(`/suppliers/${S1}`, { supplier: RIAD });
      await openProducts();
      click('button.new-product');
      await settle();

      type('.product-form input[name="name-en"]', '   ');
      await submit('form.product-form');

      http.expectNone((r) => r.method === 'POST');
      expect(text('fieldset.names > app-field-error')).toBe(
        fr.suppliers.product.errors.nameRequired,
      );
      type('.product-form input[name="name-en"]', 'Double room');
      await settle();
      expect(text('fieldset.names > app-field-error')).toBe('');
    });

    it("shows the server's message when the supplier was archived meanwhile", async () => {
      await render(`/suppliers/${S1}`, { supplier: RIAD });
      await openProducts();
      click('button.new-product');
      await settle();
      type('.product-form input[name="name-fr"]', 'Dîner');
      await submit('form.product-form');

      http
        .expectOne((r) => r.url === `${BASE}/${S1}/products`)
        .flush(problem('supplier-archived', 'Ce fournisseur est archivé.'), CONFLICT);
      await settle();

      expect(text('.product-form .form-error')).toBe('Ce fournisseur est archivé.');
      expect(inputValue('.product-form input[name="name-fr"]')).toBe('Dîner');
      expect(TestBed.inject(Router).url).toBe(`/suppliers/${S1}`);
    });

    it('shows a name or a description refused by the server under it, without the banner', async () => {
      await render(`/suppliers/${S1}`, { supplier: RIAD });
      await openProducts();
      click('button.new-product');
      await settle();
      type('.product-form input[name="name-fr"]', 'Dîner');
      await submit('form.product-form');

      http
        .expectOne((r) => r.url === `${BASE}/${S1}/products`)
        .flush(
          validationFailed([
            { field: 'description', code: 'INVALID_LOCALIZED_TEXT' },
            { field: 'name', code: 'INVALID_LOCALIZED_TEXT' },
          ]),
          BAD_REQUEST,
        );
      await settle();

      const refused = fr.common.validation.INVALID_LOCALIZED_TEXT;
      expect(text('fieldset.names > app-field-error')).toBe(refused);
      expect(text('fieldset.descriptions > app-field-error')).toBe(refused);
      expect(el.querySelector('.product-form .form-error')).toBeNull();
      type('.product-form input[name="name-fr"]', 'Dîner marocain');
      await settle();
      expect(text('fieldset.names > app-field-error')).toBe('');
      expect(text('fieldset.descriptions > app-field-error')).toBe(refused);
    });

    it('keeps the banner for a 400 without field errors on a product', async () => {
      await render(`/suppliers/${S1}`, { supplier: RIAD });
      await openProducts();
      click('button.new-product');
      await settle();
      type('.product-form input[name="name-fr"]', 'Dîner');
      await submit('form.product-form');

      http
        .expectOne((r) => r.url === `${BASE}/${S1}/products`)
        .flush(validationFailed(), BAD_REQUEST);
      await settle();

      expect(text('.product-form .form-error')).toBe(INVALID_FIELDS);
    });
  });
});
