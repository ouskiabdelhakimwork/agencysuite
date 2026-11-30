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
import ar from '../../../../public/i18n/ar.json';
import fr from '../../../../public/i18n/fr.json';
import { PageResponse } from '../../core/api/crm';
import { CustomerItem, CustomerResponse } from '../../core/api/customers-api';
import { RequestResponse } from '../../core/api/requests-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import { registerAppLocales } from '../../core/i18n/locale-data';
import { formatMoney } from '../../core/money/money';
import { SEARCH_DELAY_MS } from '../../core/ui/search-box';
import { RequestDetail } from './request-detail';

const BASE = '/api/v1/requests';
const CUSTOMERS = '/api/v1/customers';
const ME_ID = '0190a1b2-0000-7000-8000-000000000001';
const SALES_ID = '0190a1b2-0000-7000-8000-000000000011';
const R1 = '0190a1b2-0000-7000-8000-0000000000a1';
const R9 = '0190a1b2-0000-7000-8000-0000000000a9';
const C1 = '0190a1b2-0000-7000-8000-0000000000c1';
const C2 = '0190a1b2-0000-7000-8000-0000000000c2';
const C3 = '0190a1b2-0000-7000-8000-0000000000c3';
const CONFLICT = { status: 409, statusText: 'Conflict' };
const BAD_REQUEST = { status: 400, statusText: 'Bad Request' };

const TEAM = [
  { id: ME_ID, fullName: 'Zineb Manager', status: 'ACTIVE' },
  { id: SALES_ID, fullName: 'Ali Sales', status: 'ACTIVE' },
];

function request(extra: Partial<RequestResponse> = {}): RequestResponse {
  return {
    id: R1,
    status: 'NEW',
    statusChangedAt: new Date(Date.now() - 2 * 60 * 60 * 1000).toISOString(),
    customer: { id: C1, name: 'Atlas Pharma Test', type: 'COMPANY' },
    ownerUserId: SALES_ID,
    channel: 'WHATSAPP',
    source: 'REFERRAL',
    destination: 'Istanbul',
    departureDate: '2027-07-10',
    returnDate: '2027-07-17',
    datesNote: 'souple à 2 jours',
    adults: 2,
    children: 1,
    budget: { amount: '25000.00', currency: 'MAD' },
    lostReason: null,
    lostComment: null,
    description: 'Séminaire de fin d’année',
    version: 3,
    createdAt: '2026-11-01T09:00:00Z',
    updatedAt: '2026-11-02T10:00:00Z',
    ...extra,
  };
}

function customer(extra: Partial<CustomerResponse> = {}): CustomerResponse {
  return {
    id: C2,
    type: 'INDIVIDUAL',
    name: 'Karim Test',
    ice: null,
    ifNumber: null,
    rc: null,
    email: null,
    phone: null,
    addressLine: null,
    city: null,
    country: null,
    preferredLocale: null,
    sector: null,
    source: null,
    ownerUserId: ME_ID,
    notes: null,
    archived: false,
    archivedAt: null,
    contacts: [],
    version: 0,
    createdAt: '2026-11-30T09:00:00Z',
    updatedAt: '2026-11-30T09:00:00Z',
    ...extra,
  };
}

function customerPage(items: CustomerItem[]): PageResponse<CustomerItem> {
  return { items, page: 0, size: 10, totalElements: items.length, totalPages: 1 };
}

function problem(code: string, extra: Record<string, unknown> = {}) {
  return {
    type: `urn:agencysuite:problem:${code}`,
    title: 'x',
    detail: 'Détail du serveur',
    ...extra,
  };
}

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

@Component({ template: '' })
class Stub {}

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

describe('RequestDetail', () => {
  let http: HttpTestingController;
  let harness: RouterTestingHarness;
  let el: HTMLElement;
  let router: Router;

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

  /** Fiche ouverte ; `loaded` : reponse de GET /requests/{id} (la creation n'en fait pas). */
  async function render(
    url = `/requests/${R1}`,
    options: { permissions?: string[]; loaded?: RequestResponse | null; lang?: string } = {},
  ): Promise<void> {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        provideRouter([
          { path: 'requests', component: Stub },
          { path: 'requests/new', component: RequestDetail },
          { path: 'requests/:id', component: RequestDetail },
          { path: 'customers/:id', component: Stub },
        ]),
      ],
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.setTranslation('ar', ar);
    TestBed.inject(LanguageService).use(options.lang ?? 'fr');
    http = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
    const me = TestBed.inject(CurrentUserService).load();
    http.expectOne('/api/v1/me').flush(profile(options.permissions ?? ['crm.write']));
    await me;

    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(url);
    el = harness.routeNativeElement!;
    http.expectOne('/api/v1/team').flush(TEAM);
    const loaded = options.loaded === undefined ? request() : options.loaded;
    if (loaded) {
      http.expectOne(`${BASE}/${loaded.id}`).flush(loaded);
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

  function select(selector: string, value: string): void {
    const element = el.querySelector<HTMLSelectElement>(selector)!;
    element.value = value;
    element.dispatchEvent(new Event('change'));
  }

  function fieldError(selector: string): string | undefined {
    // Le composant reste present sans erreur : texte vide -> undefined.
    return text(`${selector} + app-field-error`) || undefined;
  }

  async function submit(selector = 'form.request-form'): Promise<void> {
    el.querySelector<HTMLFormElement>(selector)!.dispatchEvent(new Event('submit'));
    await settle();
  }

  function moves(): (string | null)[] {
    return Array.from(el.querySelectorAll('.transitions button.move')).map((b) =>
      b.getAttribute('data-target'),
    );
  }

  function statusPost(): TestRequest {
    return http.expectOne((r) => r.url === `${BASE}/${R1}/status` && r.method === 'POST');
  }

  /** Recherche dans les clients actifs puis choix du premier resultat. */
  async function pickCustomer(found: CustomerItem): Promise<void> {
    type('.customer-search .search-input', 'atlas');
    await sleep(SEARCH_DELAY_MS + 50);
    const search = http.expectOne((r) => r.url === CUSTOMERS && r.method === 'GET');
    expect(search.request.params.get('q')).toBe('atlas');
    expect(search.request.params.get('archived')).toBe('false');
    expect(search.request.params.get('size')).toBe('10');
    search.flush(customerPage([found]));
    await settle();
    click('.results li button.pick');
    await settle();
  }

  describe('request page', () => {
    it('shows the request: status, age, need, budget and only the allowed transitions', async () => {
      await render();

      expect(text('h1')).toBe('Atlas Pharma Test');
      expect(text('.header-status')).toBe('Nouvelle');
      expect(el.querySelector('.header-status')?.getAttribute('data-status')).toBe('NEW');
      expect(text('.status-since')).toBe('Statut changé il y a 2 h');
      expect(el.querySelector('.value-customer a')?.getAttribute('href')).toBe(`/customers/${C1}`);
      expect(text('.value-channel')).toBe('WhatsApp');
      expect(text('.value-source')).toBe('Recommandation');
      expect(text('.value-owner')).toBe('Ali Sales');
      expect(text('.value-destination')).toBe('Istanbul');
      expect(text('.value-dates')).toBe('10 juil. 2027 – 17 juil. 2027');
      expect(text('.value-dates-note')).toBe('souple à 2 jours');
      expect(text('.value-adults')).toBe('2');
      expect(text('.value-children')).toBe('1');
      expect(el.querySelector('.value-budget bdi')?.textContent?.trim()).toBe(
        formatMoney({ amount: '25000.00', currency: 'MAD' }, 'fr'),
      );
      expect(el.querySelector('.value-budget bdi')?.getAttribute('dir')).toBe('ltr');
      expect(text('.value-description')).toBe('Séminaire de fin d’année');
      expect(moves()).toEqual(['QUOTING', 'LOST']);
      expect(
        Array.from(el.querySelectorAll('.transitions button')).map((b) => b.textContent?.trim()),
      ).toEqual(['Passer en chiffrage', 'Marquer perdue']);
      expect(el.querySelector('.lost-banner')).toBeNull();
    });

    it('shows the reason of a loss and offers to reopen', async () => {
      await render(`/requests/${R1}`, {
        loaded: request({
          status: 'LOST',
          lostReason: 'COMPETITOR',
          lostComment: 'Agence voisine',
        }),
      });

      expect(text('.lost-reason')).toBe('Concurrent');
      expect(text('.lost-comment')).toBe('Agence voisine');
      expect(moves()).toEqual(['NEW']);
      expect(text('.transitions button')).toBe('Rouvrir');

      click('button.move[data-target="NEW"]');
      await settle();
      const req = statusPost();
      expect(req.request.body).toEqual({ version: 3, status: 'NEW' });
      req.flush(request({ status: 'NEW', version: 4 }));
      await settle();
      expect(text('.header-status')).toBe('Nouvelle');
      expect(el.querySelector('.lost-banner')).toBeNull();
      expect(text('app-notice .notice-text')).toBe('Statut modifié.');
    });

    it('offers no transition for a won request, and no write button without crm.write', async () => {
      await render(`/requests/${R1}`, { loaded: request({ status: 'WON' }) });
      expect(el.querySelector('.transitions')).toBeNull();
      expect(el.querySelector('button.edit')).not.toBeNull();
      TestBed.resetTestingModule();

      await render(`/requests/${R1}`, { permissions: [] });
      expect(el.querySelector('.transitions')).toBeNull();
      expect(el.querySelector('button.edit')).toBeNull();
    });

    it('shows "not found" on a 404 or a malformed id, and retries after an error', async () => {
      await render(`/requests/${R1}`, { loaded: null });
      http.expectOne(`${BASE}/${R1}`).flush(problem('not-found'), {
        status: 404,
        statusText: 'Not Found',
      });
      await settle();
      expect(text('.not-found')).toBe('Cette demande est introuvable.');

      await harness.navigateByUrl('/requests/abc');
      await settle();
      expect(text('.not-found')).toBe('Cette demande est introuvable.');

      await harness.navigateByUrl(`/requests/${R9}`);
      http.expectOne(`${BASE}/${R9}`).flush({}, { status: 500, statusText: 'Server Error' });
      await settle();
      expect(text('.load-error span')).toBe('Impossible de charger cette demande.');
      click('.load-error .retry');
      http.expectOne(`${BASE}/${R9}`).flush(request({ id: R9 }));
      await settle();
      expect(text('h1')).toBe('Atlas Pharma Test');
    });
  });

  describe('status', () => {
    it('moves to quoting with the version and shows the fresh request', async () => {
      await render();

      click('button.move[data-target="QUOTING"]');
      await settle();
      expect(el.querySelector<HTMLButtonElement>('button.move')!.disabled).toBe(true);
      const req = statusPost();
      expect(req.request.body).toEqual({ version: 3, status: 'QUOTING' });
      req.flush(request({ status: 'QUOTING', version: 4 }));
      await settle();

      expect(text('.header-status')).toBe('En chiffrage');
      expect(moves()).toEqual(['QUOTE_SENT', 'LOST']);
      expect(text('app-notice .notice-text')).toBe('Statut modifié.');
    });

    it('asks the reason of a loss and keeps the dialog open with the server error', async () => {
      await render();

      click('button.move[data-target="LOST"]');
      await settle();
      expect(text('app-lost-reason-dialog .subject')).toBe('Atlas Pharma Test');
      click('input[data-reason="DATES_UNAVAILABLE"]');
      el.querySelector<HTMLFormElement>('app-lost-reason-dialog form')!.dispatchEvent(
        new Event('submit'),
      );
      await settle();
      statusPost().flush(
        problem('validation-failed', {
          errors: [{ field: 'lostReasonGivenWhenLost', code: 'REQUIRED' }],
        }),
        BAD_REQUEST,
      );
      await settle();
      expect(el.querySelector('app-lost-reason-dialog')).not.toBeNull();
      expect(text('app-lost-reason-dialog fieldset .field-error')).toBe(
        fr.common.validation.REQUIRED,
      );
      expect(el.querySelector('.status-error')).toBeNull();

      // L'erreur du serveur reste sur le champ jusqu'a ce que la raison change.
      el.querySelector<HTMLFormElement>('app-lost-reason-dialog form')!.dispatchEvent(
        new Event('submit'),
      );
      await settle();
      http.expectNone((r) => r.method === 'POST');
      click('input[data-reason="NO_RESPONSE"]');
      el.querySelector<HTMLFormElement>('app-lost-reason-dialog form')!.dispatchEvent(
        new Event('submit'),
      );
      await settle();
      const req = statusPost();
      expect(req.request.body).toEqual({
        version: 3,
        status: 'LOST',
        lostReason: 'NO_RESPONSE',
        lostComment: null,
      });
      req.flush(request({ status: 'LOST', lostReason: 'NO_RESPONSE', version: 4 }));
      await settle();
      expect(el.querySelector('app-lost-reason-dialog')).toBeNull();
      expect(text('.lost-reason')).toBe('Pas de réponse du client');
    });

    it('closes the loss dialog on "Cancel" without sending anything', async () => {
      await render();

      click('button.move[data-target="LOST"]');
      await settle();
      click('app-lost-reason-dialog .cancel');
      await settle();
      expect(el.querySelector('app-lost-reason-dialog')).toBeNull();
      expect(text('.header-status')).toBe('Nouvelle');
    });

    it('confirms Won before sending it', async () => {
      await render(`/requests/${R1}`, { loaded: request({ status: 'QUOTE_SENT' }) });
      expect(moves()).toEqual(['QUOTING', 'WON', 'LOST']);

      click('button.move[data-target="WON"]');
      await settle();
      expect(text('app-confirm-dialog .message')).toBe(fr.crm.requests.won.message);
      // Action positive : bouton primaire, pas le style de danger de l'archivage.
      const confirm = el.querySelector('app-confirm-dialog button.confirm')!;
      expect(confirm.classList).toContain('primary');
      expect(confirm.classList).not.toContain('danger');
      click('app-confirm-dialog .cancel');
      await settle();
      http.expectNone((r) => r.method === 'POST');

      click('button.move[data-target="WON"]');
      await settle();
      click('app-confirm-dialog .confirm');
      await settle();
      const req = statusPost();
      expect(req.request.body).toEqual({ version: 3, status: 'WON' });
      req.flush(request({ status: 'WON', version: 4 }));
      await settle();
      expect(text('.header-status')).toBe('Gagnée');
      expect(el.querySelector('.transitions')).toBeNull();
    });

    it('explains a refused transition and reloads the request on demand', async () => {
      await render();

      click('button.move[data-target="QUOTING"]');
      await settle();
      statusPost().flush(
        problem('invalid-status-transition', { from: 'LOST', to: 'QUOTING' }),
        CONFLICT,
      );
      await settle();
      expect(text('.status-error')).toBe(
        'La demande ne peut pas passer de « Perdue » à « En chiffrage » : elle a changé entre-temps. Recharger',
      );

      click('.status-error .reload');
      http
        .expectOne(`${BASE}/${R1}`)
        .flush(request({ status: 'LOST', lostReason: 'PRICE', version: 4 }));
      await settle();
      expect(el.querySelector('.status-error')).toBeNull();
      expect(text('.header-status')).toBe('Perdue');
      expect(moves()).toEqual(['NEW']);
    });
  });

  describe('creation', () => {
    it('defaults the owner to the current user, requires a customer and a channel, sends the exact budget', async () => {
      await render('/requests/new', { loaded: null });

      expect(text('h1')).toBe('Nouvelle demande');
      expect(el.querySelector<HTMLSelectElement>('select[name="ownerUserId"]')!.value).toBe(ME_ID);
      expect(el.querySelector<HTMLInputElement>('input[name="adults"]')!.value).toBe('1');
      expect(el.querySelector<HTMLSelectElement>('select[name="budgetCurrency"]')!.value).toBe(
        'MAD',
      );
      await submit();
      expect(text('.customer-field app-field-error')).toBe(fr.common.form.required);
      expect(fieldError('select[name="channel"]')).toBe(fr.common.form.required);
      http.expectNone((r) => r.url === BASE && r.method === 'POST');

      await pickCustomer({
        id: C3,
        type: 'COMPANY',
        name: 'Atlas Voyages Test',
        email: null,
        phone: null,
        city: 'Rabat',
        ownerUserId: null,
        archived: false,
      });
      expect(text('.picked-name')).toBe('Atlas Voyages Test');
      expect(text('.customer-field app-field-error') || undefined).toBeUndefined();
      select('select[name="channel"]', 'PHONE');
      type('input[name="destination"]', '  Le Caire ');
      type('input[name="departureDate"]', '2027-04-01');
      type('input[name="adults"]', '12');
      type('input[name="budgetAmount"]', '1999,99');
      select('select[name="budgetCurrency"]', 'EUR');
      await submit();

      const req = http.expectOne((r) => r.url === BASE && r.method === 'POST');
      expect(req.request.body).toEqual({
        customerId: C3,
        channel: 'PHONE',
        source: null,
        ownerUserId: ME_ID,
        destination: 'Le Caire',
        departureDate: '2027-04-01',
        returnDate: null,
        datesNote: null,
        adults: 12,
        children: 0,
        budget: { amount: '1999.99', currency: 'EUR' },
        description: null,
      });
      req.flush(
        request({ id: R9, customer: { id: C3, name: 'Atlas Voyages Test', type: 'COMPANY' } }),
      );
      await settle();
      expect(router.url).toBe(`/requests/${R9}`);
      http.expectOne(`${BASE}/${R9}`).flush(request({ id: R9 }));
      await settle();
    });

    it('preselects the customer of ?customerId=, unless archived', async () => {
      await render(`/requests/new?customerId=${C2}`, { loaded: null });
      http.expectOne(`${CUSTOMERS}/${C2}`).flush(customer());
      await settle();
      expect(text('.picked-name')).toBe('Karim Test');
      TestBed.resetTestingModule();

      await render(`/requests/new?customerId=${C2}`, { loaded: null });
      http
        .expectOne(`${CUSTOMERS}/${C2}`)
        .flush(customer({ archived: true, archivedAt: '2026-11-01T00:00:00Z' }));
      await settle();
      expect(el.querySelector('.picked-name')).toBeNull();
      expect(el.querySelector('.customer-search')).not.toBeNull();
    });

    it('checks the dates and the number of people in the browser', async () => {
      await render('/requests/new', { loaded: null });

      type('input[name="departureDate"]', '2027-07-10');
      type('input[name="returnDate"]', '2027-07-09');
      await settle();
      expect(fieldError('input[name="returnDate"]')).toBe(
        fr.crm.requests.errors.returnBeforeDeparture,
      );
      type('input[name="departureDate"]', '2027-07-01');
      await settle();
      expect(fieldError('input[name="returnDate"]')).toBeUndefined();

      type('input[name="adults"]', '0');
      await settle();
      expect(fieldError('input[name="adults"]')).toBe(fr.crm.requests.errors.noPerson);
      type('input[name="children"]', '1');
      await settle();
      expect(fieldError('input[name="adults"]')).toBeUndefined();

      type('input[name="adults"]', '1000');
      await settle();
      expect(fieldError('input[name="adults"]')).toBe(fr.crm.requests.errors.people);
      type('input[name="children"]', '');
      await settle();
      expect(fieldError('input[name="children"]')).toBe(fr.common.form.required);
    });

    it('checks the budget amount for its currency', async () => {
      await render('/requests/new', { loaded: null });

      type('input[name="budgetAmount"]', '12.345');
      await settle();
      expect(fieldError('input[name="budgetAmount"]')).toBe(
        '2 décimales au plus pour cette devise.',
      );
      type('input[name="budgetAmount"]', '12a');
      await settle();
      expect(fieldError('input[name="budgetAmount"]')).toBe(fr.crm.requests.errors.amountMalformed);
      type('input[name="budgetAmount"]', '0');
      await settle();
      expect(fieldError('input[name="budgetAmount"]')).toBe(
        fr.crm.requests.errors.amountNotPositive,
      );
      type('input[name="budgetAmount"]', '');
      await settle();
      expect(fieldError('input[name="budgetAmount"]')).toBeUndefined();
    });

    it('puts the server errors under their fields', async () => {
      await render(`/requests/new?customerId=${C2}`, { loaded: null });
      http.expectOne(`${CUSTOMERS}/${C2}`).flush(customer());
      await settle();
      select('select[name="channel"]', 'EMAIL');
      await submit();
      http
        .expectOne((r) => r.url === BASE && r.method === 'POST')
        .flush(
          problem('validation-failed', {
            errors: [
              { field: 'atLeastOnePerson', code: 'INVALID' },
              { field: 'returnAfterDeparture', code: 'INVALID' },
              { field: 'destination', code: 'TOO_LONG' },
            ],
          }),
          BAD_REQUEST,
        );
      await settle();
      expect(fieldError('input[name="adults"]')).toBe(fr.common.validation.INVALID);
      expect(fieldError('input[name="returnDate"]')).toBe(fr.common.validation.INVALID);
      expect(fieldError('input[name="destination"]')).toBe(fr.common.validation.TOO_LONG);
      expect(el.querySelector('form .form-error')).toBeNull();
      // Erreurs du serveur : le formulaire reste invalide tant que les champs n'ont pas change.
      await submit();
      http.expectNone((r) => r.url === BASE && r.method === 'POST');
    });

    it('puts a budget refused by the server under the amount', async () => {
      await render(`/requests/new?customerId=${C2}`, { loaded: null });
      http.expectOne(`${CUSTOMERS}/${C2}`).flush(customer());
      await settle();
      select('select[name="channel"]', 'EMAIL');
      type('input[name="budgetAmount"]', '10');
      await submit();
      http
        .expectOne((r) => r.url === BASE && r.method === 'POST')
        .flush(problem('validation-failed', { reason: 'TOO_MANY_DECIMALS' }), BAD_REQUEST);
      await settle();
      expect(fieldError('input[name="budgetAmount"]')).toBe(
        '2 décimales au plus pour cette devise.',
      );
      expect(el.querySelector('form .form-error')).toBeNull();
    });

    it('goes back to the requests on "Cancel"', async () => {
      await render('/requests/new', { loaded: null });

      click('form.request-form .cancel');
      await settle();
      expect(router.url).toBe('/requests');
    });
  });

  describe('edit', () => {
    it('requires the owner, sends the version, and keeps the input on a stale version', async () => {
      await render();

      click('button.edit');
      await settle();
      expect(el.querySelector('.transitions')).toBeNull();
      expect(text('.picked-name')).toBe('Atlas Pharma Test');
      expect(el.querySelector<HTMLInputElement>('input[name="budgetAmount"]')!.value).toBe(
        '25000.00',
      );
      select('select[name="ownerUserId"]', '');
      el.querySelector<HTMLSelectElement>('select[name="ownerUserId"]')!.dispatchEvent(
        new Event('blur'),
      );
      await submit();
      expect(fieldError('select[name="ownerUserId"]')).toBe(fr.common.form.required);
      http.expectNone((r) => r.method === 'PUT');

      select('select[name="ownerUserId"]', ME_ID);
      type('input[name="datesNote"]', '');
      await submit();
      const req = http.expectOne((r) => r.url === `${BASE}/${R1}` && r.method === 'PUT');
      expect(req.request.body).toEqual({
        customerId: C1,
        channel: 'WHATSAPP',
        source: 'REFERRAL',
        ownerUserId: ME_ID,
        destination: 'Istanbul',
        departureDate: '2027-07-10',
        returnDate: '2027-07-17',
        datesNote: null,
        adults: 2,
        children: 1,
        budget: { amount: '25000.00', currency: 'MAD' },
        description: 'Séminaire de fin d’année',
        version: 3,
      });
      req.flush(
        problem('stale-version', { detail: "La fiche a été modifiée par quelqu'un d'autre." }),
        CONFLICT,
      );
      await settle();
      expect(text('form .form-error')).toBe(
        "La fiche a été modifiée par quelqu'un d'autre. Recharger",
      );
      expect(el.querySelector<HTMLSelectElement>('select[name="ownerUserId"]')!.value).toBe(ME_ID);

      click('form .form-error .reload');
      http.expectOne(`${BASE}/${R1}`).flush(request({ version: 5, destination: 'Ankara' }));
      await settle();
      expect(el.querySelector<HTMLInputElement>('input[name="destination"]')!.value).toBe('Ankara');
      expect(el.querySelector<HTMLSelectElement>('select[name="ownerUserId"]')!.value).toBe(
        SALES_ID,
      );
      await submit();
      const retried = http.expectOne((r) => r.url === `${BASE}/${R1}` && r.method === 'PUT');
      expect(retried.request.body.version).toBe(5);
      retried.flush(request({ version: 6, destination: 'Ankara' }));
      await settle();
      expect(text('.value-destination')).toBe('Ankara');
      expect(text('app-notice .notice-text')).toBe('Demande enregistrée.');
    });
  });

  describe('quick customer', () => {
    async function openDialog(): Promise<void> {
      await render('/requests/new', { loaded: null });
      click('.new-customer');
      await settle();
      expect(text('app-quick-customer-dialog h2')).toBe('Nouveau client');
    }

    function dialogPost(): TestRequest {
      return http.expectOne((r) => r.url === CUSTOMERS && r.method === 'POST');
    }

    it('checks the phone, creates the customer for the current user and picks it', async () => {
      await openDialog();

      await submit('app-quick-customer-dialog form');
      expect(fieldError('app-quick-customer-dialog input[name="name"]')).toBe(
        fr.common.form.required,
      );
      type('app-quick-customer-dialog input[name="name"]', '  Karim Test ');
      type('app-quick-customer-dialog input[name="phone"]', '0012');
      await settle();
      expect(fieldError('app-quick-customer-dialog input[name="phone"]')).toBe(
        fr.common.form.phone,
      );
      await submit('app-quick-customer-dialog form');
      http.expectNone((r) => r.url === CUSTOMERS && r.method === 'POST');

      type('app-quick-customer-dialog input[name="phone"]', '0600000009');
      await submit('app-quick-customer-dialog form');
      const req = dialogPost();
      expect(req.request.body).toEqual({
        type: 'INDIVIDUAL',
        name: 'Karim Test',
        ice: null,
        ifNumber: null,
        rc: null,
        email: null,
        phone: '0600000009',
        addressLine: null,
        city: null,
        country: null,
        preferredLocale: null,
        sector: null,
        source: null,
        ownerUserId: ME_ID,
        notes: null,
        confirmDuplicate: false,
      });
      req.flush(customer({ phone: '+212600000009' }));
      await settle();

      expect(el.querySelector('app-quick-customer-dialog')).toBeNull();
      expect(text('.picked-name')).toBe('Karim Test');
    });

    it('warns of a probable duplicate, then saves anyway', async () => {
      await openDialog();
      click('app-quick-customer-dialog input[data-type="COMPANY"]');
      type('app-quick-customer-dialog input[name="name"]', 'Atlas Pharma Test');
      await submit('app-quick-customer-dialog form');
      dialogPost().flush(
        problem('possible-duplicate', {
          candidates: [{ id: C1, name: 'Atlas Pharma Test', criteria: ['NAME'] }],
        }),
        CONFLICT,
      );
      await settle();
      expect(text('app-duplicate-dialog .candidate-name')).toBe('Atlas Pharma Test');

      click('app-duplicate-dialog .confirm');
      await settle();
      const req = dialogPost();
      expect(req.request.body.type).toBe('COMPANY');
      expect(req.request.body.confirmDuplicate).toBe(true);
      req.flush(customer({ id: C3, type: 'COMPANY', name: 'Atlas Pharma Test' }));
      await settle();
      expect(el.querySelector('app-duplicate-dialog')).toBeNull();
      expect(text('.picked-name')).toBe('Atlas Pharma Test');
    });

    it('puts the server errors under the fields of the dialog', async () => {
      await openDialog();
      type('app-quick-customer-dialog input[name="name"]', 'Karim Test');
      type('app-quick-customer-dialog input[name="phone"]', '0600000009');
      await submit('app-quick-customer-dialog form');
      dialogPost().flush(
        problem('validation-failed', { errors: [{ field: 'phone', code: 'INVALID_PHONE' }] }),
        BAD_REQUEST,
      );
      await settle();

      expect(fieldError('app-quick-customer-dialog input[name="phone"]')).toBe(
        fr.common.validation.INVALID_PHONE,
      );
      expect(el.querySelector('app-quick-customer-dialog .form-error')).toBeNull();
      click('app-quick-customer-dialog .cancel');
      await settle();
      expect(el.querySelector('app-quick-customer-dialog')).toBeNull();
      expect(el.querySelector('.picked-name')).toBeNull();
    });
  });

  it('keeps the budget and dates left to right in Arabic', async () => {
    await render(`/requests/${R1}`, { lang: 'ar' });

    expect(el.querySelector('.value-budget bdi')?.getAttribute('dir')).toBe('ltr');
    expect(text('.value-budget')).not.toMatch(/[٠-٩]/);
    expect(text('.status-since')).not.toMatch(/[٠-٩]/);
    expect(text('.header-status')).toBe(ar.crm.requests.status.NEW);
  });
});
