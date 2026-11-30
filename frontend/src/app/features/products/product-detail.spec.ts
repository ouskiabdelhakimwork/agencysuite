import { formatDate } from '@angular/common';
import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import ar from '../../../../public/i18n/ar.json';
import fr from '../../../../public/i18n/fr.json';
import { ProductResponse } from '../../core/api/products-api';
import { RateResponse } from '../../core/api/rates-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import { registerAppLocales } from '../../core/i18n/locale-data';
import { ProductDetail } from './product-detail';

const ME_ID = '0190a1b2-0000-7000-8000-000000000001';
const S1 = '0190a1b2-0000-7000-8000-0000000000a1';
const P1 = '0190a1b2-0000-7000-8000-0000000000b1';
const P2 = '0190a1b2-0000-7000-8000-0000000000b2';
const R1 = '0190a1b2-0000-7000-8000-0000000000e1';
const R2 = '0190a1b2-0000-7000-8000-0000000000e2';
const R3 = '0190a1b2-0000-7000-8000-0000000000e3';
const R4 = '0190a1b2-0000-7000-8000-0000000000e4';
const R5 = '0190a1b2-0000-7000-8000-0000000000e5';
const PRODUCT_URL = `/api/v1/products/${P1}`;
const RATES_URL = `${PRODUCT_URL}/rates`;
const CONFLICT = { status: 409, statusText: 'Conflict' };

const PRODUCT: ProductResponse = {
  id: P1,
  supplier: { id: S1, name: 'Riad Atlas Test', archived: false },
  type: 'ACCOMMODATION',
  name: { fr: 'Chambre double', ar: 'غرفة مزدوجة' },
  description: { fr: 'Vue sur le jardin' },
  cancellationPolicy: 'Sans frais jusqu’à 7 jours avant',
  archived: false,
  archivedAt: null,
  rates: [],
  version: 1,
  createdAt: '2026-11-02T09:00:00Z',
  updatedAt: '2026-11-03T10:30:00Z',
};

function rate(
  id: string,
  basis: string,
  validFrom: string,
  validTo: string,
  amount: string,
  currency = 'EUR',
  label: string | null = null,
): RateResponse {
  return {
    id,
    productId: P1,
    basis,
    validFrom,
    validTo,
    purchase: { amount, currency },
    label,
    archived: false,
    archivedAt: null,
    version: 1,
    createdAt: '2026-11-02T09:00:00Z',
    updatedAt: '2026-11-02T09:00:00Z',
  };
}

// Volontairement dans le desordre : le tableau groupe et trie.
const RATES: RateResponse[] = [
  rate(R1, 'DOUBLE', '2027-04-01', '2027-06-30', '120.00', 'EUR', 'Moyenne saison'),
  rate(R4, 'PER_PERSON', '2027-01-01', '2027-12-31', '250', 'MAD', 'Dîner'),
  rate(R2, 'DOUBLE', '2027-01-01', '2027-03-31', '95.50', 'EUR', 'Basse saison'),
  rate(R5, 'FAMILY', '2027-01-01', '2027-12-31', '300', 'EUR'),
  rate(R3, 'SINGLE', '2027-01-01', '2027-12-31', '80', 'EUR'),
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

function money(lang: string, currency: string, value: number): string {
  return new Intl.NumberFormat(lang, {
    style: 'currency',
    currency,
    numberingSystem: 'latn',
  }).format(value);
}

@Component({ template: '' })
class Stub {}

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

describe('ProductDetail', () => {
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
    options: {
      product?: ProductResponse;
      rates?: RateResponse[];
      permissions?: string[];
      lang?: string;
      supplierCurrency?: string | null;
    } = {},
  ): Promise<TestRequest> {
    const product = options.product ?? PRODUCT;
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        provideRouter([
          { path: 'suppliers', component: Stub },
          { path: 'suppliers/:id', component: Stub },
          { path: 'products/:id', component: ProductDetail },
        ]),
      ],
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.setTranslation('ar', ar);
    TestBed.inject(LanguageService).use(options.lang ?? 'fr');
    http = TestBed.inject(HttpTestingController);
    const me = TestBed.inject(CurrentUserService).load();
    http.expectOne('/api/v1/me').flush(profile(options.permissions ?? ['supplier.write']));
    await me;

    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(`/products/${product.id}`);
    el = harness.routeNativeElement!;
    http.expectOne(`/api/v1/products/${product.id}`).flush(product);
    await settle();
    // Devise par defaut des nouveaux tarifs : lue sur la fiche du fournisseur.
    const supplier = http.expectOne(`/api/v1/suppliers/${product.supplier.id}`);
    if (options.supplierCurrency === null) {
      supplier.flush({}, { status: 500, statusText: 'x' });
    } else {
      supplier.flush({
        id: product.supplier.id,
        defaultCurrency: options.supplierCurrency ?? 'EUR',
      });
    }
    const rates = ratesRequest(product.id);
    rates.flush(options.rates ?? RATES);
    await settle();
    return rates;
  }

  function ratesRequest(productId = P1): TestRequest {
    return http.expectOne(
      (r) => r.url === `/api/v1/products/${productId}/rates` && r.method === 'GET',
    );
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

  async function submit(selector: string): Promise<void> {
    el.querySelector<HTMLFormElement>(selector)!.dispatchEvent(new Event('submit'));
    await settle();
  }

  function rateRow(id: string): HTMLTableRowElement {
    return el.querySelector<HTMLTableRowElement>(`table.rates tr[data-id="${id}"]`)!;
  }

  /** Montant affiche, espaces insecables d'Intl compris (text() les normalise). */
  function amount(row: Element): string | undefined {
    return row.querySelector('.amount bdi')?.textContent?.trim();
  }

  /** Date de periode telle qu'affichee (DatePipe mediumDate, locale fr enregistree). */
  function day(value: string): string {
    return formatDate(value, 'mediumDate', 'fr');
  }

  async function fillRate(values: {
    validFrom?: string;
    validTo?: string;
    amount?: string;
    label?: string;
  }): Promise<void> {
    for (const [name, value] of Object.entries(values)) {
      type(`.rate-form input[name="${name}"]`, value);
    }
    await settle();
  }

  async function openNewRate(): Promise<void> {
    click('button.add-rate');
    await settle();
  }

  describe('product page', () => {
    it('shows the title in the interface language, the type, the supplier link and the texts', async () => {
      await render();

      const title = el.querySelector('h1 bdi.product-name')!;
      expect(title.textContent?.trim()).toBe('Chambre double');
      expect(title.getAttribute('lang')).toBe('fr');
      expect(text('.product-type')).toBe(fr.suppliers.productType.ACCOMMODATION);
      expect(el.querySelector('.product-supplier a')?.getAttribute('href')).toBe(
        `/suppliers/${S1}`,
      );
      expect(text('.product-supplier a')).toBe('Riad Atlas Test');
      expect(el.querySelector('a.back')?.getAttribute('href')).toBe(`/suppliers/${S1}`);
      expect(text('.value-name-fr')).toBe('Chambre double');
      const arabic = el.querySelector('.value-name-ar bdi')!;
      expect(arabic.textContent?.trim()).toBe('غرفة مزدوجة');
      expect(arabic.getAttribute('dir')).toBe('rtl');
      expect(text('.value-name-en')).toBe('—');
      expect(text('.value-description-fr')).toBe('Vue sur le jardin');
      expect(text('.value-cancellation')).toBe('Sans frais jusqu’à 7 jours avant');
      expect(el.querySelector('button.edit')).not.toBeNull();
      expect(el.querySelector('button.archive')).not.toBeNull();
    });

    it('falls back to French, then English, then Arabic for the title', async () => {
      await render({ product: { ...PRODUCT, name: { ar: 'غرفة', en: 'Double room' } } });
      expect(text('h1')).toBe('Double room');
      expect(el.querySelector('h1 bdi')?.getAttribute('lang')).toBe('en');
    });

    it('shows an Arabic-only name right-to-left in a French interface', async () => {
      await render({ product: { ...PRODUCT, name: { ar: 'عشاء مغربي' } } });
      const title = el.querySelector('h1 bdi')!;
      expect(title.textContent?.trim()).toBe('عشاء مغربي');
      expect(title.getAttribute('lang')).toBe('ar');
      expect(title.getAttribute('dir')).toBe('rtl');
    });

    it('shows the Arabic name in the Arabic interface, amounts staying left-to-right', async () => {
      await render({ lang: 'ar' });

      expect(document.documentElement.dir).toBe('rtl');
      expect(text('h1')).toBe('غرفة مزدوجة');
      expect(text('.product-type')).toBe(ar.suppliers.productType.ACCOMMODATION);
      const amount = rateRow(R2).querySelector('.amount bdi')!;
      expect(amount.getAttribute('dir')).toBe('ltr');
      expect(amount.textContent?.trim()).toBe(money('ar', 'EUR', 95.5));
      expect(amount.textContent).not.toMatch(/[٠-٩]/);
    });

    it('edits the names in three languages and sends only the filled ones', async () => {
      await render();
      click('button.edit');
      await settle();

      expect(inputValue('.product-form input[name="name-fr"]')).toBe('Chambre double');
      expect(inputValue('.product-form input[name="name-ar"]')).toBe('غرفة مزدوجة');
      expect(el.querySelector('.product-form input[name="name-ar"]')?.getAttribute('dir')).toBe(
        'rtl',
      );
      type('.product-form input[name="name-en"]', 'Double room');
      type('.product-form textarea[name="description-fr"]', '  ');
      choose('.product-form select[name="type"]', 'ROOM_HIRE');
      await submit('form.product-form');

      const put = http.expectOne((r) => r.url === PRODUCT_URL && r.method === 'PUT');
      expect(put.request.body).toEqual({
        type: 'ROOM_HIRE',
        name: { fr: 'Chambre double', ar: 'غرفة مزدوجة', en: 'Double room' },
        description: {},
        cancellationPolicy: 'Sans frais jusqu’à 7 jours avant',
        version: 1,
      });
      put.flush({
        ...PRODUCT,
        type: 'ROOM_HIRE',
        name: { fr: 'Chambre double', ar: 'غرفة مزدوجة', en: 'Double room' },
        description: null,
        version: 2,
      });
      await settle();
      expect(el.querySelector('form.product-form')).toBeNull();
      expect(text('.value-name-en')).toBe('Double room');
      expect(text('.product-detail > app-notice')).toContain(fr.suppliers.product.saved);
    });

    it('shows a name refused by the server under the names; the banner only without errors', async () => {
      await render();
      click('button.edit');
      await settle();
      type('.product-form input[name="name-en"]', 'Double room');
      await submit('form.product-form');
      http
        .expectOne((r) => r.url === PRODUCT_URL && r.method === 'PUT')
        .flush(validationFailed([{ field: 'name', code: 'INVALID_LOCALIZED_TEXT' }]), BAD_REQUEST);
      await settle();

      expect(text('fieldset.names > app-field-error')).toBe(
        fr.common.validation.INVALID_LOCALIZED_TEXT,
      );
      expect(el.querySelector('.product-form .form-error')).toBeNull();

      type('.product-form input[name="name-en"]', 'Double room, garden');
      await settle();
      expect(text('fieldset.names > app-field-error')).toBe('');
      await submit('form.product-form');
      http
        .expectOne((r) => r.url === PRODUCT_URL && r.method === 'PUT')
        .flush(validationFailed(), BAD_REQUEST);
      await settle();
      expect(text('.product-form .form-error')).toBe(INVALID_FIELDS);
    });

    it('refuses to save without a name in at least one language', async () => {
      await render();
      click('button.edit');
      await settle();

      type('.product-form input[name="name-fr"]', '');
      type('.product-form input[name="name-ar"]', ' ');
      await submit('form.product-form');

      http.expectNone((r) => r.method === 'PUT');
      expect(text('fieldset.names > app-field-error')).toBe(
        fr.suppliers.product.errors.nameRequired,
      );
    });

    it('keeps the input until "Reload" replaces it after a stale version', async () => {
      await render();
      click('button.edit');
      await settle();
      type('.product-form input[name="name-en"]', 'Double room');
      await submit('form.product-form');
      http
        .expectOne((r) => r.url === PRODUCT_URL && r.method === 'PUT')
        .flush(problem('stale-version', 'x'), CONFLICT);
      await settle();

      expect(text('.product-form .form-error')).toContain(fr.crm.stale.message);
      expect(inputValue('.product-form input[name="name-en"]')).toBe('Double room');
      click('.product-form button.reload');
      await settle();
      http
        .expectOne((r) => r.url === PRODUCT_URL && r.method === 'GET')
        .flush({ ...PRODUCT, name: { fr: 'Chambre double deluxe' }, version: 4 });
      await settle();

      expect(inputValue('.product-form input[name="name-fr"]')).toBe('Chambre double deluxe');
      expect(inputValue('.product-form input[name="name-en"]')).toBe('');
      await submit('form.product-form');
      expect(
        http.expectOne((r) => r.url === PRODUCT_URL && r.method === 'PUT').request.body.version,
      ).toBe(4);
    });

    it('archives after confirmation, then hides rate creation and edition', async () => {
      await render();

      click('button.archive');
      await settle();
      expect(text('app-confirm-dialog .subject')).toBe('Chambre double');
      click('app-confirm-dialog button.confirm');
      await settle();
      http.expectOne(`${PRODUCT_URL}/archive`).flush({ ...PRODUCT, archived: true, version: 2 });
      await settle();

      expect(text('.archived-banner span')).toBe(fr.suppliers.product.archivedBanner);
      expect(el.querySelector('button.add-rate')).toBeNull();
      expect(rateRow(R2).querySelector('button.edit-rate')).toBeNull();
      // Archiver un tarif reste possible (le serveur ne le refuse pas).
      expect(rateRow(R2).querySelector('button.archive-rate')).not.toBeNull();

      click('.archived-banner button.restore');
      await settle();
      http.expectOne(`${PRODUCT_URL}/restore`).flush({ ...PRODUCT, version: 3 });
      await settle();
      expect(el.querySelector('.archived-banner')).toBeNull();
      expect(el.querySelector('button.add-rate')).not.toBeNull();
    });

    it('is read-only without supplier.write', async () => {
      await render({ permissions: ['crm.write', 'audit.read'] });

      expect(el.querySelector('button.edit')).toBeNull();
      expect(el.querySelector('button.archive')).toBeNull();
      expect(el.querySelector('button.add-rate')).toBeNull();
      expect(el.querySelector('table.rates .row-actions')).toBeNull();
      expect(el.querySelectorAll('table.rates thead th')).toHaveLength(3);
      expect(amount(rateRow(R2))).toBe(money('fr', 'EUR', 95.5));
    });

    it('shows a translated message for an unknown product', async () => {
      TestBed.configureTestingModule({
        providers: [
          provideHttpClient(),
          provideHttpClientTesting(),
          provideTranslateService({ fallbackLang: 'fr' }),
          provideRouter([
            { path: 'suppliers', component: Stub },
            { path: 'products/:id', component: ProductDetail },
          ]),
        ],
      });
      TestBed.inject(TranslateService).setTranslation('fr', fr);
      TestBed.inject(TranslateService).use('fr');
      http = TestBed.inject(HttpTestingController);
      harness = await RouterTestingHarness.create();
      await harness.navigateByUrl(`/products/${P2}`);
      el = harness.routeNativeElement!;
      http
        .expectOne(`/api/v1/products/${P2}`)
        .flush(problem('not-found', 'x'), { status: 404, statusText: 'Not Found' });
      await settle();

      expect(text('.not-found')).toBe(fr.suppliers.product.notFound);
      expect(el.querySelector('app-product-rates')).toBeNull();
    });
  });

  describe('rates', () => {
    it('groups the rates by basis in a fixed order, each sorted by start date', async () => {
      const req = await render();

      expect(req.request.params.toString()).toBe('archived=false');
      const groups = Array.from(el.querySelectorAll<HTMLElement>('table.rates tbody.group'));
      expect(groups.map((g) => g.dataset['basis'])).toEqual([
        'SINGLE',
        'DOUBLE',
        'PER_PERSON',
        'FAMILY',
      ]);
      expect(groups.map((g) => text('.group-header', g))).toEqual([
        fr.suppliers.rateBasis.SINGLE,
        fr.suppliers.rateBasis.DOUBLE,
        fr.suppliers.rateBasis.PER_PERSON,
        fr.crm.unknownValue,
      ]);
      const double = Array.from(groups[1].querySelectorAll('tr[data-id]'));
      expect(double.map((r) => r.getAttribute('data-id'))).toEqual([R2, R1]);
      expect(text('.period', double[0])).toBe(`Du ${day('2027-01-01')} au ${day('2027-03-31')}`);
      expect(text('.label', double[0])).toBe('Basse saison');
      expect(amount(double[0])).toBe(money('fr', 'EUR', 95.5));
      expect(double[0].querySelector('.amount bdi')?.getAttribute('dir')).toBe('ltr');
      expect(amount(rateRow(R4))).toBe(money('fr', 'MAD', 250));
      expect(el.textContent).not.toContain('FAMILY');
    });

    it('filters the rates valid on a date, then shows them all again', async () => {
      await render();

      const on = el.querySelector<HTMLInputElement>('input.filter-on')!;
      on.value = '2027-02-14';
      on.dispatchEvent(new Event('change'));
      await settle();
      let req = ratesRequest();
      expect(req.request.params.get('on')).toBe('2027-02-14');
      req.flush([RATES[2], RATES[4]]);
      await settle();
      expect(el.querySelectorAll('table.rates tr[data-id]')).toHaveLength(2);

      on.value = '';
      on.dispatchEvent(new Event('change'));
      await settle();
      req = ratesRequest();
      expect(req.request.params.has('on')).toBe(false);
      req.flush(RATES);
    });

    it('lists the archived rates with a restore button', async () => {
      await render();

      click('.product-rates .tab-archived');
      await settle();
      const req = ratesRequest();
      expect(req.request.params.get('archived')).toBe('true');
      req.flush([{ ...RATES[2], archived: true, archivedAt: '2026-11-20T08:00:00Z' }]);
      await settle();

      expect(rateRow(R2).querySelector('button.restore-rate')).not.toBeNull();
      expect(rateRow(R2).querySelector('button.edit-rate')).toBeNull();
    });

    it('shows only the latest list when the tab changes during loading', async () => {
      await render();

      click('.product-rates .tab-archived');
      await settle();
      click('.product-rates .tab-active');
      await settle();
      const [archived, active] = http.match((r) => r.url === RATES_URL);
      expect(archived.request.params.get('archived')).toBe('true');
      expect(active.request.params.get('archived')).toBe('false');
      active.flush([RATES[2]]);
      await settle();
      // Reponse de l'onglet quitte, arrivee en dernier : ignoree.
      archived.flush([{ ...RATES[0], archived: true }]);
      await settle();

      expect(
        Array.from(el.querySelectorAll('table.rates tr[data-id]')).map((r) =>
          r.getAttribute('data-id'),
        ),
      ).toEqual([R2]);
    });

    it("adds a rate in the supplier's currency, the typed amount sent as a string", async () => {
      await render();
      await openNewRate();

      expect(inputValue('.rate-form select[name="currency"]')).toBe('EUR');
      expect(inputValue('.rate-form select[name="basis"]')).toBe('DOUBLE');
      expect(el.querySelector('.rate-form input[name="amount"]')?.getAttribute('dir')).toBe('ltr');
      expect(el.querySelector('.rate-form input[name="amount"]')?.getAttribute('inputmode')).toBe(
        'decimal',
      );
      await fillRate({
        validFrom: '2027-07-01',
        validTo: '2027-08-31',
        amount: '95,50',
        label: ' Haute saison ',
      });
      await submit('form.rate-form');

      const post = http.expectOne((r) => r.url === RATES_URL && r.method === 'POST');
      expect(post.request.body).toEqual({
        basis: 'DOUBLE',
        validFrom: '2027-07-01',
        validTo: '2027-08-31',
        purchase: { amount: '95.50', currency: 'EUR' },
        label: 'Haute saison',
      });
      expect(JSON.stringify(post.request.body)).toContain('"amount":"95.50"');
      post.flush(rate(R1, 'DOUBLE', '2027-07-01', '2027-08-31', '95.50'), {
        status: 201,
        statusText: 'Created',
      });
      await settle();
      ratesRequest().flush(RATES);
      await settle();

      expect(el.querySelector('form.rate-form')).toBeNull();
      expect(text('.product-rates app-notice')).toContain(fr.suppliers.rates.saved);
    });

    it('limits the decimals to the currency, checked again when it changes', async () => {
      await render();
      await openNewRate();
      await fillRate({ validFrom: '2027-07-01', validTo: '2027-08-31', amount: '95.555' });
      await submit('form.rate-form');

      http.expectNone((r) => r.method === 'POST');
      const error = () => text('.rate-form input[name="amount"] + app-field-error');
      expect(error()).toBe('2 décimales au plus pour cette devise.');

      choose('.rate-form select[name="currency"]', 'TND');
      await settle();
      expect(error()).toBe('');

      choose('.rate-form select[name="currency"]', 'JPY');
      await settle();
      expect(error()).toBe(fr.suppliers.rates.errors.amountNoDecimals);

      await fillRate({ amount: '0' });
      expect(error()).toBe(fr.suppliers.rates.errors.amountNotPositive);
      await fillRate({ amount: '12a' });
      expect(error()).toBe(fr.suppliers.rates.errors.amountMalformed);
    });

    it('refuses an end date before the start date', async () => {
      await render();
      await openNewRate();
      await fillRate({ validFrom: '2027-08-31', validTo: '2027-07-01', amount: '95' });
      await submit('form.rate-form');

      http.expectNone((r) => r.method === 'POST');
      expect(text('.rate-form input[name="validTo"] + app-field-error')).toBe(
        fr.suppliers.rates.errors.periodOrder,
      );
      // Corriger le debut suffit : la fin est controlee de nouveau.
      await fillRate({ validFrom: '2027-06-01' });
      expect(text('.rate-form input[name="validTo"] + app-field-error')).toBe('');
    });

    it('shows the overlapping rate period and highlights its row', async () => {
      await render();
      await openNewRate();
      await fillRate({ validFrom: '2027-02-01', validTo: '2027-02-28', amount: '99' });
      await submit('form.rate-form');

      http
        .expectOne((r) => r.url === RATES_URL && r.method === 'POST')
        .flush(
          problem('rate-overlap', 'Chevauchement', {
            conflictingRateId: R2,
            validFrom: '2027-01-01',
            validTo: '2027-03-31',
          }),
          CONFLICT,
        );
      await settle();

      expect(text('.rate-form .form-error')).toBe(
        `Cette période chevauche le tarif du ${day('2027-01-01')} au ${day('2027-03-31')}.`,
      );
      expect(rateRow(R2).classList).toContain('conflict');
      expect(rateRow(R1).classList).not.toContain('conflict');
      expect(inputValue('.rate-form input[name="amount"]')).toBe('99');

      // Corriger et renvoyer retire la mise en evidence.
      await fillRate({ validFrom: '2027-07-01', validTo: '2027-07-31' });
      await submit('form.rate-form');
      expect(rateRow(R2).classList).not.toContain('conflict');
      http.expectOne((r) => r.url === RATES_URL && r.method === 'POST').flush(RATES[0]);
      await settle();
      ratesRequest().flush(RATES);
      await settle();
    });

    it('translates an amount refused by the server, and shows other server messages', async () => {
      await render();
      await openNewRate();
      await fillRate({ validFrom: '2027-07-01', validTo: '2027-07-31', amount: '95.5' });
      await submit('form.rate-form');
      http
        .expectOne((r) => r.url === RATES_URL && r.method === 'POST')
        .flush(
          { ...problem('validation-failed', 'Invalid'), status: 400, reason: 'TOO_MANY_DECIMALS' },
          { status: 400, statusText: 'Bad Request' },
        );
      await settle();
      expect(text('.rate-form .form-error')).toBe(
        'Trop de décimales pour cette devise (2 au plus).',
      );

      await submit('form.rate-form');
      http
        .expectOne((r) => r.url === RATES_URL && r.method === 'POST')
        .flush(problem('product-archived', 'Cette prestation est archivée.'), CONFLICT);
      await settle();
      expect(text('.rate-form .form-error')).toBe('Cette prestation est archivée.');
    });

    it('shows the amount and the period refused by the server under their fields', async () => {
      await render();
      await openNewRate();
      await fillRate({ validFrom: '2027-07-01', validTo: '2027-07-31', amount: '95' });
      await submit('form.rate-form');
      http
        .expectOne((r) => r.url === RATES_URL && r.method === 'POST')
        .flush(
          validationFailed([
            { field: 'periodOrdered', code: 'INVALID' },
            { field: 'purchase.amount', code: 'INVALID_FORMAT' },
          ]),
          BAD_REQUEST,
        );
      await settle();

      expect(text('.rate-form input[name="amount"] + app-field-error')).toBe(
        fr.common.validation.INVALID_FORMAT,
      );
      expect(text('.rate-form input[name="validTo"] + app-field-error')).toBe(
        fr.common.validation.INVALID,
      );
      expect(el.querySelector('.rate-form .form-error')).toBeNull();
      expect(inputValue('.rate-form input[name="amount"]')).toBe('95');

      // Corriger le debut suffit a retirer l'erreur de periode (fin controlee de nouveau).
      await fillRate({ validFrom: '2027-07-02', amount: '96' });
      expect(text('.rate-form input[name="validTo"] + app-field-error')).toBe('');
      expect(text('.rate-form input[name="amount"] + app-field-error')).toBe('');
      await submit('form.rate-form');
      http
        .expectOne((r) => r.url === RATES_URL && r.method === 'POST')
        .flush(validationFailed(), BAD_REQUEST);
      await settle();
      expect(text('.rate-form .form-error')).toBe(INVALID_FIELDS);
    });

    it('edits a rate with its version, the stored amount and currency prefilled', async () => {
      await render();

      click('button.edit-rate', rateRow(R4));
      await settle();
      expect(inputValue('.rate-form select[name="basis"]')).toBe('PER_PERSON');
      expect(inputValue('.rate-form input[name="amount"]')).toBe('250');
      expect(inputValue('.rate-form select[name="currency"]')).toBe('MAD');
      expect(inputValue('.rate-form input[name="validFrom"]')).toBe('2027-01-01');
      await fillRate({ amount: '275.5' });
      await submit('form.rate-form');

      const put = http.expectOne((r) => r.url === `${RATES_URL}/${R4}` && r.method === 'PUT');
      expect(put.request.body).toEqual({
        basis: 'PER_PERSON',
        validFrom: '2027-01-01',
        validTo: '2027-12-31',
        purchase: { amount: '275.5', currency: 'MAD' },
        label: 'Dîner',
        version: 1,
      });
      put.flush({ ...RATES[1], purchase: { amount: '275.50', currency: 'MAD' }, version: 2 });
      await settle();
      ratesRequest().flush([{ ...RATES[1], purchase: { amount: '275.50', currency: 'MAD' } }]);
      await settle();
      expect(amount(rateRow(R4))).toBe(money('fr', 'MAD', 275.5));
    });

    it('archives a rate after confirmation', async () => {
      await render();

      click('button.archive-rate', rateRow(R2));
      await settle();
      expect(text('app-confirm-dialog .title')).toBe(fr.suppliers.rates.confirmArchive.title);
      expect(text('app-confirm-dialog .subject')).toBe(
        `${day('2027-01-01')} – ${day('2027-03-31')}`,
      );
      click('app-confirm-dialog button.confirm');
      await settle();
      http.expectOne(`${RATES_URL}/${R2}/archive`).flush({ ...RATES[2], archived: true });
      await settle();
      ratesRequest().flush(RATES.filter((r) => r.id !== R2));
      await settle();

      expect(rateRow(R2)).toBeNull();
      expect(text('.product-rates app-notice')).toContain(fr.suppliers.rates.archivedDone);
    });

    it('explains a refused restore by the overlapping rate', async () => {
      await render();
      click('.product-rates .tab-archived');
      await settle();
      ratesRequest().flush([{ ...RATES[2], id: R5, archived: true }]);
      await settle();

      click('button.restore-rate', rateRow(R5));
      await settle();
      http.expectOne(`${RATES_URL}/${R5}/restore`).flush(
        problem('rate-overlap', 'x', {
          conflictingRateId: R2,
          validFrom: '2027-01-01',
          validTo: '2027-03-31',
        }),
        CONFLICT,
      );
      await settle();

      expect(text('.product-rates app-notice .notice-text')).toBe(
        `Cette période chevauche le tarif du ${day('2027-01-01')} au ${day('2027-03-31')}.`,
      );
    });

    it("asks for the currency when the supplier's default is unknown", async () => {
      await render({ supplierCurrency: null });
      await openNewRate();

      expect(inputValue('.rate-form select[name="currency"]')).toBe('');
      await fillRate({ validFrom: '2027-07-01', validTo: '2027-07-31', amount: '95' });
      await submit('form.rate-form');
      http.expectNone((r) => r.method === 'POST');
      expect(text('.rate-form select[name="currency"] + app-field-error')).toBe(
        fr.common.form.required,
      );
    });
  });
});
