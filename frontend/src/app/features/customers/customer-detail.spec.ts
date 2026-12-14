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
import { ContactResponse, CustomerResponse } from '../../core/api/customers-api';
import { RequestItem } from '../../core/api/requests-api';
import { TravelerItem } from '../../core/api/travelers-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import { registerAppLocales } from '../../core/i18n/locale-data';
import { leaveWithUploads } from '../documents/leave-guard';
import { CustomerDetail } from './customer-detail';

const BASE = '/api/v1/customers';
const ME_ID = '0190a1b2-0000-7000-8000-000000000001';
const SALES_ID = '0190a1b2-0000-7000-8000-000000000011';
const C1 = '0190a1b2-0000-7000-8000-0000000000c1';
const C2 = '0190a1b2-0000-7000-8000-0000000000c2';
const C3 = '0190a1b2-0000-7000-8000-0000000000c3';
const K1 = '0190a1b2-0000-7000-8000-0000000000d1';
const K2 = '0190a1b2-0000-7000-8000-0000000000d2';
const T1 = '0190a1b2-0000-7000-8000-0000000000e1';
const T2 = '0190a1b2-0000-7000-8000-0000000000e2';
const R1 = '0190a1b2-0000-7000-8000-0000000000a1';
const R2 = '0190a1b2-0000-7000-8000-0000000000a2';
const CONFLICT = { status: 409, statusText: 'Conflict' };

const TEAM = [
  { id: ME_ID, fullName: 'Zineb Manager', status: 'ACTIVE' },
  { id: SALES_ID, fullName: 'Ali Sales', status: 'ACTIVE' },
];

const CONTACTS: ContactResponse[] = [
  {
    id: K1,
    fullName: 'Omar Berrada',
    jobTitle: 'Comptable',
    email: 'omar@atlas.example.test',
    phone: null,
    isPrimary: false,
    version: 0,
  },
  {
    id: K2,
    fullName: 'Salma Idrissi',
    jobTitle: 'Office manager',
    email: null,
    phone: '+212600000001',
    isPrimary: true,
    version: 2,
  },
];

const COMPANY: CustomerResponse = {
  id: C1,
  type: 'COMPANY',
  name: 'Atlas Événements',
  ice: '001234567000089',
  ifNumber: '12345678',
  rc: 'RC-1234',
  email: 'contact@atlas.example.test',
  phone: '+212522000000',
  addressLine: '12 rue Exemple',
  city: 'Casablanca',
  country: 'MA',
  preferredLocale: 'fr',
  sector: 'Événementiel',
  source: 'REFERRAL',
  ownerUserId: ME_ID,
  notes: null,
  archived: false,
  archivedAt: null,
  contacts: CONTACTS,
  version: 3,
  createdAt: '2026-11-01T09:00:00Z',
  updatedAt: '2026-11-20T10:00:00Z',
};

const INDIVIDUAL: CustomerResponse = {
  ...COMPANY,
  id: C2,
  type: 'INDIVIDUAL',
  name: 'Karim Alaoui',
  ice: null,
  ifNumber: null,
  rc: null,
  email: 'karim@example.test',
  phone: '+212600000003',
  sector: null,
  ownerUserId: SALES_ID,
  contacts: [],
  version: 1,
};

const TRAVELERS: TravelerItem[] = [
  {
    id: T1,
    lastName: 'Alaoui',
    firstName: 'Karim',
    lastNameAr: 'العلوي',
    firstNameAr: 'كريم',
    nationality: 'MA',
    email: null,
    phone: '+212600000003',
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

function travelerPage(items: TravelerItem[]) {
  return { items, page: 0, size: 25, totalElements: items.length, totalPages: 1 };
}

@Component({ template: '' })
class Stub {}

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

describe('CustomerDetail', () => {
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
    options: { permissions?: string[]; customer?: CustomerResponse } = {},
  ): Promise<void> {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        provideRouter([
          { path: 'customers', component: Stub },
          { path: 'customers/new', component: CustomerDetail },
          // Meme garde de sortie que la vraie route (app.routes.ts)
          { path: 'customers/:id', component: CustomerDetail, canDeactivate: [leaveWithUploads] },
          { path: 'travelers/new', component: Stub },
          { path: 'travelers/:id', component: Stub },
          { path: 'requests/new', component: Stub },
          { path: 'requests/:id', component: Stub },
        ]),
      ],
    });
    TestBed.inject(TranslateService).setTranslation('fr', fr);
    TestBed.inject(LanguageService).use('fr');
    http = TestBed.inject(HttpTestingController);
    const me = TestBed.inject(CurrentUserService).load();
    http.expectOne('/api/v1/me').flush(profile(options.permissions ?? ['crm.write']));
    await me;

    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(url);
    el = harness.routeNativeElement!;
    http.expectOne('/api/v1/team').flush(TEAM);
    if (options.customer) {
      http.expectOne(`${BASE}/${options.customer.id}`).flush(options.customer);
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

  function inputValue(selector: string): string | undefined {
    return el.querySelector<HTMLInputElement>(selector)?.value;
  }

  async function submit(selector = 'form.customer-form'): Promise<void> {
    el.querySelector<HTMLFormElement>(selector)!.dispatchEvent(new Event('submit'));
    await settle();
  }

  function tabs(): (string | undefined)[] {
    return Array.from(el.querySelectorAll('.tabs [role="tab"]')).map((t) => t.textContent?.trim());
  }

  function expectPut(id: string): TestRequest {
    return http.expectOne((r) => r.url === `${BASE}/${id}` && r.method === 'PUT');
  }

  describe('customer page', () => {
    it('shows a company with ICE, IF and RC, its owner and the Contacts tab', async () => {
      await render(`/customers/${C1}`, { customer: COMPANY });

      expect(text('h1')).toBe('Atlas Événements');
      expect(text('.customer-type')).toBe('Entreprise');
      expect(text('.header-owner app-owner-name')).toBe('Zineb Manager');
      expect(text('.value-ice')).toBe('001234567000089');
      expect(el.querySelector('.value-ice bdi')?.getAttribute('dir')).toBe('ltr');
      expect(text('.value-if')).toBe('12345678');
      expect(text('.value-rc')).toBe('RC-1234');
      expect(text('.value-phone')).toBe('+212522000000');
      expect(text('.value-country')).toBe('Maroc');
      expect(text('.value-source')).toBe('Recommandation');
      expect(tabs()).toEqual(['Informations', 'Contacts', 'Voyageurs', 'Demandes', 'Documents']);
      expect(el.querySelector('.archived-banner')).toBeNull();
      expect(el.querySelector('button.edit')).not.toBeNull();
      expect(el.querySelector('button.archive')).not.toBeNull();
    });

    it('shows an individual without ICE, IF, RC nor Contacts tab', async () => {
      await render(`/customers/${C2}`, { customer: INDIVIDUAL });

      expect(text('.customer-type')).toBe('Particulier');
      expect(el.querySelector('.value-ice')).toBeNull();
      expect(el.querySelector('.value-if')).toBeNull();
      expect(tabs()).toEqual(['Informations', 'Voyageurs', 'Demandes', 'Documents']);
      expect(text('.header-owner app-owner-name')).toBe('Ali Sales');
    });

    it('shows a translated message for an unknown customer', async () => {
      await render(`/customers/${C3}`);
      http.expectOne(`${BASE}/${C3}`).flush(problem('not-found', 'x'), {
        status: 404,
        statusText: 'Not Found',
      });
      await settle();

      expect(text('.not-found')).toBe(fr.crm.customers.detail.notFound);
    });

    it('shows the archived banner with Restore, and restores', async () => {
      const archived = { ...COMPANY, archived: true, archivedAt: '2026-11-21T08:00:00Z' };
      await render(`/customers/${C1}`, { customer: archived });

      expect(text('.archived-banner span')).toBe('Client archivé');
      expect(el.querySelector('button.archive')).toBeNull();
      click('.archived-banner button.restore');
      await settle();
      const req = http.expectOne(`${BASE}/${C1}/restore`);
      expect(req.request.method).toBe('POST');
      req.flush({ ...COMPANY, version: 5 });
      await settle();

      expect(el.querySelector('.archived-banner')).toBeNull();
      expect(text('app-notice .notice-text')).toBe(fr.crm.customers.detail.restoredDone);
    });

    it('archives only after the confirmation dialog', async () => {
      await render(`/customers/${C1}`, { customer: COMPANY });

      click('button.archive');
      await settle();
      http.expectNone(`${BASE}/${C1}/archive`);
      expect(text('app-confirm-dialog .subject bdi')).toBe('Atlas Événements');
      expect(text('app-confirm-dialog .title')).toBe(fr.crm.customers.detail.confirmArchive.title);
      expect(el.querySelector('app-confirm-dialog button.confirm')!.classList).toContain('danger');
      expect(el.querySelector('app-confirm-dialog button.confirm')!.classList).not.toContain(
        'primary',
      );

      click('app-confirm-dialog button.confirm');
      await settle();
      http.expectOne(`${BASE}/${C1}/archive`).flush({ ...COMPANY, archived: true });
      await settle();

      expect(text('.archived-banner span')).toBe('Client archivé');
    });

    it('hides every write button without crm.write', async () => {
      const archived = { ...COMPANY, archived: true };
      await render(`/customers/${C1}`, { customer: archived, permissions: ['audit.read'] });

      expect(el.querySelector('button.edit')).toBeNull();
      expect(el.querySelector('button.archive')).toBeNull();
      expect(el.querySelector('.archived-banner button.restore')).toBeNull();

      click('.tab-contacts');
      await settle();
      expect(el.querySelectorAll('table.contacts tbody tr')).toHaveLength(2);
      expect(el.querySelector('button.add-contact')).toBeNull();
      expect(el.querySelector('button.edit-contact')).toBeNull();
      expect(el.querySelector('button.delete-contact')).toBeNull();

      click('.tab-travelers');
      await settle();
      http.expectOne((r) => r.url === '/api/v1/travelers').flush(travelerPage(TRAVELERS));
      await settle();
      expect(el.querySelectorAll('table.travelers tbody tr')).toHaveLength(1);
      expect(el.querySelector('button.link-traveler')).toBeNull();
      expect(el.querySelector('button.create-traveler')).toBeNull();
      expect(el.querySelector('button.unlink')).toBeNull();
    });
  });

  describe('information form', () => {
    it('edits a company and warns that ICE, IF and RC are cleared when it becomes an individual', async () => {
      await render(`/customers/${C1}`, { customer: COMPANY });
      click('button.edit');
      await settle();

      expect(inputValue('input[name="ice"]')).toBe('001234567000089');
      expect(el.querySelector('.legal-ids-cleared')).toBeNull();
      click('input[data-type="INDIVIDUAL"]');
      await settle();

      expect(el.querySelector('input[name="ice"]')).toBeNull();
      expect(text('.legal-ids-cleared')).toBe(fr.crm.customers.detail.legalIdsCleared);

      await submit();
      const req = expectPut(C1);
      expect(req.request.body).toEqual({
        type: 'INDIVIDUAL',
        name: 'Atlas Événements',
        ice: null,
        ifNumber: null,
        rc: null,
        email: 'contact@atlas.example.test',
        phone: '+212522000000',
        addressLine: '12 rue Exemple',
        city: 'Casablanca',
        country: 'MA',
        preferredLocale: 'fr',
        sector: 'Événementiel',
        source: 'REFERRAL',
        ownerUserId: ME_ID,
        notes: null,
        version: 3,
        confirmDuplicate: false,
      });
      req.flush(
        problem(
          'customer-has-contacts',
          'Cette entreprise a des contacts : supprimez-les avant d’en faire un particulier.',
        ),
        CONFLICT,
      );
      await settle();

      expect(text('.customer-form .form-error')).toBe(
        'Cette entreprise a des contacts : supprimez-les avant d’en faire un particulier.',
      );
      expect(el.querySelector<HTMLInputElement>('input[data-type="INDIVIDUAL"]')?.checked).toBe(
        true,
      );
    });

    it('shows ICE, IF and RC only for a company and validates the ICE', async () => {
      await render('/customers/new');

      expect(text('h1')).toBe(fr.crm.customers.detail.newTitle);
      expect(el.querySelector('input[name="ice"]')).toBeNull();
      click('input[data-type="COMPANY"]');
      await settle();
      expect(el.querySelector('input[name="ice"]')?.getAttribute('dir')).toBe('ltr');
      type('input[name="name"]', 'Atlas Événements');
      type('input[name="ice"]', '12345678901234');
      await submit();

      http.expectNone((r) => r.method === 'POST');
      expect(text('input[name="ice"] + app-field-error')).toBe(fr.crm.customers.errors.ice);
    });

    it('creates with the current user as default owner, then opens the new page', async () => {
      await render('/customers/new');

      expect(el.querySelector<HTMLSelectElement>('select[name="ownerUserId"]')?.value).toBe(ME_ID);
      expect(el.querySelector<HTMLSelectElement>('select[name="country"]')?.value).toBe('MA');
      type('input[name="name"]', '  Karim Alaoui ');
      type('input[name="phone"]', '0600000003');
      await submit();

      const req = http.expectOne((r) => r.url === BASE && r.method === 'POST');
      expect(req.request.body).toEqual({
        type: 'INDIVIDUAL',
        name: 'Karim Alaoui',
        ice: null,
        ifNumber: null,
        rc: null,
        email: null,
        phone: '0600000003',
        addressLine: null,
        city: null,
        country: 'MA',
        preferredLocale: 'fr',
        sector: null,
        source: null,
        ownerUserId: ME_ID,
        notes: null,
        confirmDuplicate: false,
      });
      req.flush(INDIVIDUAL, { status: 201, statusText: 'Created' });
      await settle();
      http.expectOne(`${BASE}/${C2}`).flush(INDIVIDUAL);
      await settle();

      expect(TestBed.inject(Router).url).toBe(`/customers/${C2}`);
    });
  });

  describe('field errors', () => {
    async function createIndividual(): Promise<TestRequest> {
      await render('/customers/new');
      type('input[name="name"]', 'Karim Alaoui');
      type('input[name="email"]', 'karim@example.test');
      await submit();
      return http.expectOne((r) => r.url === BASE && r.method === 'POST');
    }

    it('flags an implausible phone before sending anything', async () => {
      await render('/customers/new');
      type('input[name="name"]', 'Karim Alaoui');
      type('input[name="phone"]', '+212 06 61 00 00 00');
      await submit();

      http.expectNone((r) => r.method === 'POST');
      expect(text('input[name="phone"] + app-field-error')).toBe(fr.common.form.phone);
    });

    it('shows the server error under its field, without the banner', async () => {
      (await createIndividual()).flush(
        validationFailed([{ field: 'email', code: 'INVALID_EMAIL' }]),
        BAD_REQUEST,
      );
      await settle();

      expect(text('input[name="email"] + app-field-error')).toBe(
        fr.common.validation.INVALID_EMAIL,
      );
      expect(el.querySelector('.customer-form .form-error')).toBeNull();
    });

    it('keeps the banner without errors, or for a rule on the whole customer', async () => {
      (await createIndividual()).flush(validationFailed(), BAD_REQUEST);
      await settle();
      expect(text('.customer-form .form-error')).toBe(INVALID_FIELDS);

      await submit();
      http
        .expectOne((r) => r.url === BASE && r.method === 'POST')
        .flush(
          validationFailed([{ field: 'legalIdentifiersOnlyForCompany', code: 'INVALID' }]),
          BAD_REQUEST,
        );
      await settle();
      expect(text('.customer-form .form-error')).toBe(INVALID_FIELDS);
    });
  });

  describe('possible duplicate', () => {
    async function createDuplicate(): Promise<TestRequest> {
      await render('/customers/new');
      type('input[name="name"]', 'Atlas Voyages');
      type('input[name="phone"]', '+212522000000');
      await submit();
      const req = http.expectOne((r) => r.url === BASE && r.method === 'POST');
      req.flush(
        problem('possible-duplicate', 'Doublon probable', {
          candidates: [
            { id: C1, name: 'Atlas Événements', criteria: ['PHONE', 'EMAIL'] },
            { id: C3, name: 'Atlas Travel', criteria: ['ICE', 'SOMETHING_NEW'] },
          ],
        }),
        CONFLICT,
      );
      await settle();
      return req;
    }

    it('lists the candidates with translated criteria and a link opening a new tab', async () => {
      await createDuplicate();

      const dialog = el.querySelector('app-duplicate-dialog [role="dialog"]')!;
      expect(text('.title', dialog)).toBe(fr.common.duplicate.title);
      const candidates = Array.from(dialog.querySelectorAll('.candidate'));
      expect(candidates.map((c) => text('.candidate-name', c))).toEqual([
        'Atlas Événements',
        'Atlas Travel',
      ]);
      expect(text('.criteria', candidates[0])).toBe('En commun : Téléphone, E-mail');
      expect(text('.criteria', candidates[1])).toBe('En commun : ICE, Autre critère');
      const open = candidates[0].querySelector<HTMLAnchorElement>('a.open')!;
      expect(open.getAttribute('href')).toBe(`/customers/${C1}`);
      expect(open.getAttribute('target')).toBe('_blank');
      expect(open.getAttribute('rel')).toBe('noopener');
      expect(dialog.textContent).not.toContain('SOMETHING_NEW');
      // La saisie est gardee derriere la fenetre.
      expect(inputValue('input[name="name"]')).toBe('Atlas Voyages');
    });

    it('sends the same request again with confirmDuplicate: true on "Save anyway"', async () => {
      const first = await createDuplicate();

      click('app-duplicate-dialog button.confirm');
      await settle();
      const second = http.expectOne((r) => r.url === BASE && r.method === 'POST');
      expect(second.request.body).toEqual({ ...first.request.body, confirmDuplicate: true });
      second.flush({ ...COMPANY, id: C3 }, { status: 201, statusText: 'Created' });
      await settle();
      http.expectOne(`${BASE}/${C3}`).flush({ ...COMPANY, id: C3 });
      await settle();

      expect(el.querySelector('app-duplicate-dialog')).toBeNull();
      expect(TestBed.inject(Router).url).toBe(`/customers/${C3}`);
    });

    it('keeps the form and sends nothing when the dialog is closed', async () => {
      await createDuplicate();

      click('app-duplicate-dialog button.cancel');
      await settle();

      http.expectNone((r) => r.method === 'POST');
      expect(el.querySelector('app-duplicate-dialog')).toBeNull();
      expect(inputValue('input[name="phone"]')).toBe('+212522000000');
    });

    it('also warns when an update makes the customer a possible duplicate', async () => {
      await render(`/customers/${C2}`, { customer: INDIVIDUAL });
      click('button.edit');
      await settle();
      type('input[name="email"]', 'contact@atlas.example.test');
      await submit();
      expectPut(C2).flush(
        problem('possible-duplicate', 'x', {
          candidates: [{ id: C1, name: 'Atlas Événements', criteria: ['EMAIL'] }],
        }),
        CONFLICT,
      );
      await settle();

      click('app-duplicate-dialog button.confirm');
      await settle();
      const retry = expectPut(C2);
      expect(retry.request.body.confirmDuplicate).toBe(true);
      expect(retry.request.body.version).toBe(1);
      retry.flush({ ...INDIVIDUAL, email: 'contact@atlas.example.test', version: 2 });
      await settle();
      expect(text('.value-email')).toBe('contact@atlas.example.test');
    });
  });

  describe('stale version', () => {
    it('keeps the input until "Reload" replaces it with the fresh customer', async () => {
      await render(`/customers/${C2}`, { customer: INDIVIDUAL });
      click('button.edit');
      await settle();
      type('input[name="city"]', 'Rabat');
      await submit();
      expectPut(C2).flush(
        problem('stale-version', 'La fiche a été modifiée par quelqu’un d’autre ; rechargez-la.'),
        CONFLICT,
      );
      await settle();

      expect(text('.customer-form .form-error')).toContain(
        "La fiche a été modifiée par quelqu'un d'autre.",
      );
      expect(inputValue('input[name="city"]')).toBe('Rabat');

      click('.customer-form button.reload');
      await settle();
      http.expectOne(`${BASE}/${C2}`).flush({ ...INDIVIDUAL, city: 'Tanger', version: 4 });
      await settle();

      expect(inputValue('input[name="city"]')).toBe('Tanger');
      expect(el.querySelector('.customer-form .form-error')).toBeNull();
      await submit();
      expect(expectPut(C2).request.body.version).toBe(4);
    });
  });

  describe('contacts', () => {
    async function openContacts(): Promise<void> {
      await render(`/customers/${C1}`, { customer: COMPANY });
      click('.tab-contacts');
      await settle();
    }

    function contactRows(): HTMLTableRowElement[] {
      return Array.from(el.querySelectorAll<HTMLTableRowElement>('table.contacts tbody tr'));
    }

    it('lists the primary contact first with its badge', async () => {
      await openContacts();

      expect(contactRows().map((r) => text('.name bdi', r))).toEqual([
        'Salma Idrissi',
        'Omar Berrada',
      ]);
      expect(text('.primary-badge', contactRows()[0])).toBe('Principal');
      expect(contactRows()[1].querySelector('.primary-badge')).toBeNull();
    });

    it('adds a primary contact, then reloads the customer', async () => {
      await openContacts();
      click('button.add-contact');
      await settle();
      type('.contact-form input[name="fullName"]', 'Nadia Tazi');
      type('.contact-form input[name="email"]', 'nadia@atlas.example.test');
      click('.contact-form input[name="isPrimary"]');
      await submit('form.contact-form');

      const req = http.expectOne(`${BASE}/${C1}/contacts`);
      expect(req.request.method).toBe('POST');
      expect(req.request.body).toEqual({
        fullName: 'Nadia Tazi',
        jobTitle: null,
        email: 'nadia@atlas.example.test',
        phone: null,
        isPrimary: true,
      });
      req.flush({}, { status: 201, statusText: 'Created' });
      await settle();
      const nadia: ContactResponse = {
        id: 'k3',
        fullName: 'Nadia Tazi',
        jobTitle: null,
        email: 'nadia@atlas.example.test',
        phone: null,
        isPrimary: true,
        version: 0,
      };
      http.expectOne(`${BASE}/${C1}`).flush({
        ...COMPANY,
        contacts: [nadia, { ...CONTACTS[0] }, { ...CONTACTS[1], isPrimary: false, version: 3 }],
      });
      await settle();

      expect(contactRows().map((r) => text('.name bdi', r))).toEqual([
        'Nadia Tazi',
        'Omar Berrada',
        'Salma Idrissi',
      ]);
      expect(el.querySelectorAll('.primary-badge')).toHaveLength(1);
      expect(text('app-notice .notice-text')).toBe(fr.crm.customers.contacts.saved);
    });

    it('flags an implausible contact phone, then shows the server errors under the fields', async () => {
      await openContacts();
      click('button.add-contact');
      await settle();
      type('.contact-form input[name="fullName"]', 'Nadia Tazi');
      type('.contact-form input[name="phone"]', '0012');
      await submit('form.contact-form');

      http.expectNone((r) => r.method === 'POST');
      expect(text('.contact-form input[name="phone"] + app-field-error')).toBe(
        fr.common.form.phone,
      );

      type('.contact-form input[name="phone"]', '+33 6 12 34 56 78');
      await submit('form.contact-form');
      http
        .expectOne(`${BASE}/${C1}/contacts`)
        .flush(validationFailed([{ field: 'phone', code: 'INVALID_PHONE' }]), BAD_REQUEST);
      await settle();
      expect(text('.contact-form input[name="phone"] + app-field-error')).toBe(
        fr.common.validation.INVALID_PHONE,
      );
      expect(el.querySelector('.contact-form .form-error')).toBeNull();

      type('.contact-form input[name="phone"]', '+33 6 12 34 56 79');
      await submit('form.contact-form');
      http.expectOne(`${BASE}/${C1}/contacts`).flush(validationFailed(), BAD_REQUEST);
      await settle();
      expect(text('.contact-form .form-error')).toBe(INVALID_FIELDS);
    });

    it('updates a contact with its version and offers to reload on a conflict', async () => {
      await openContacts();
      click('button.edit-contact', contactRows()[1]);
      await settle();
      expect(inputValue('.contact-form input[name="fullName"]')).toBe('Omar Berrada');
      type('.contact-form input[name="jobTitle"]', 'Directeur financier');
      await submit('form.contact-form');

      const req = http.expectOne(`${BASE}/${C1}/contacts/${K1}`);
      expect(req.request.method).toBe('PUT');
      expect(req.request.body).toEqual({
        fullName: 'Omar Berrada',
        jobTitle: 'Directeur financier',
        email: 'omar@atlas.example.test',
        phone: null,
        isPrimary: false,
        version: 0,
      });
      req.flush(problem('stale-version', 'x'), CONFLICT);
      await settle();
      expect(inputValue('.contact-form input[name="jobTitle"]')).toBe('Directeur financier');

      click('.contact-form button.reload');
      await settle();
      http.expectOne(`${BASE}/${C1}`).flush({
        ...COMPANY,
        contacts: [CONTACTS[1], { ...CONTACTS[0], jobTitle: 'DAF', version: 1 }],
      });
      await settle();
      expect(inputValue('.contact-form input[name="jobTitle"]')).toBe('DAF');
    });

    it('deletes a contact only after the confirmation dialog', async () => {
      await openContacts();
      click('button.delete-contact', contactRows()[1]);
      await settle();
      http.expectNone(`${BASE}/${C1}/contacts/${K1}`);
      expect(text('app-confirm-dialog .subject bdi')).toBe('Omar Berrada');

      click('app-confirm-dialog button.confirm');
      await settle();
      const req = http.expectOne(`${BASE}/${C1}/contacts/${K1}`);
      expect(req.request.method).toBe('DELETE');
      req.flush(null, { status: 204, statusText: 'No Content' });
      await settle();
      http.expectOne(`${BASE}/${C1}`).flush({ ...COMPANY, contacts: [CONTACTS[1]] });
      await settle();

      expect(contactRows()).toHaveLength(1);
      expect(text('app-notice .notice-text')).toBe(fr.crm.customers.contacts.deleted);
    });
  });

  describe('travelers tab', () => {
    async function openTravelers(customer = INDIVIDUAL): Promise<void> {
      await render(`/customers/${customer.id}`, { customer });
      click('.tab-travelers');
      await settle();
      const req = http.expectOne((r) => r.url === '/api/v1/travelers');
      expect(req.request.params.get('customerId')).toBe(customer.id);
      req.flush(travelerPage(TRAVELERS));
      await settle();
    }

    it('lists the linked travelers', async () => {
      await openTravelers();

      const row = el.querySelector('table.travelers tbody tr')!;
      expect(text('.name', row)).toBe('Alaoui');
      expect(row.querySelector('a')?.getAttribute('href')).toBe(`/travelers/${T1}`);
    });

    it('links a traveler found by the search, then reloads the list', async () => {
      await openTravelers();
      click('button.link-traveler');
      await settle();
      const input = el.querySelector<HTMLInputElement>('.link-panel app-search-box input')!;
      input.value = 'benn';
      input.dispatchEvent(new Event('input'));
      await sleep(350);
      await settle();
      const search = http.expectOne((r) => r.url === '/api/v1/travelers');
      expect(search.request.params.get('q')).toBe('benn');
      expect(search.request.params.has('customerId')).toBe(false);
      search.flush(
        travelerPage([{ ...TRAVELERS[0], id: T2, lastName: 'Bennani', firstName: 'Yasmine' }]),
      );
      await settle();

      click('.link-panel li button.link');
      await settle();
      const link = http.expectOne(`/api/v1/travelers/${T2}/customers/${C2}`);
      expect(link.request.method).toBe('PUT');
      link.flush({});
      await settle();
      http.expectOne((r) => r.url === '/api/v1/travelers').flush(travelerPage(TRAVELERS));
      await settle();

      expect(el.querySelector('.link-panel')).toBeNull();
      expect(text('app-notice .notice-text')).toBe(fr.crm.customers.travelers.linked);
    });

    it('shows the customer-archived message when linking is refused', async () => {
      await openTravelers();
      click('button.link-traveler');
      await settle();
      const input = el.querySelector<HTMLInputElement>('.link-panel app-search-box input')!;
      input.value = 'alaoui';
      input.dispatchEvent(new Event('input'));
      await sleep(350);
      await settle();
      http.expectOne((r) => r.url === '/api/v1/travelers').flush(travelerPage(TRAVELERS));
      await settle();
      click('.link-panel li button.link');
      await settle();
      http
        .expectOne(`/api/v1/travelers/${T1}/customers/${C2}`)
        .flush(problem('customer-archived', 'Ce client est archivé.'), CONFLICT);
      await settle();

      expect(text('app-notice .notice-error .notice-text')).toBe('Ce client est archivé.');
    });

    it('unlinks a traveler', async () => {
      await openTravelers();
      click('table.travelers button.unlink');
      await settle();
      const req = http.expectOne(`/api/v1/travelers/${T1}/customers/${C2}`);
      expect(req.request.method).toBe('DELETE');
      req.flush(null, { status: 204, statusText: 'No Content' });
      await settle();
      http.expectOne((r) => r.url === '/api/v1/travelers').flush(travelerPage([]));
      await settle();

      expect(text('.customer-travelers .empty')).toBe(fr.crm.customers.travelers.empty);
    });

    it('opens the traveler form prefilled from the customer', async () => {
      await openTravelers();
      click('button.create-traveler');
      await settle();

      expect(TestBed.inject(Router).url).toBe(`/travelers/new?customerId=${C2}`);
    });
  });

  describe('requests tab', () => {
    function requestItem(id: string, extra: Partial<RequestItem> = {}): RequestItem {
      return {
        id,
        status: 'QUOTING',
        statusChangedAt: '2026-11-20T09:00:00Z',
        customer: { id: C1, name: COMPANY.name, type: 'COMPANY' },
        ownerUserId: ME_ID,
        channel: 'EMAIL',
        destination: 'Istanbul',
        departureDate: '2027-07-10',
        returnDate: '2027-07-17',
        datesNote: null,
        adults: 20,
        children: 0,
        budget: null,
        version: 1,
        createdAt: '2026-11-15T09:00:00Z',
        ...extra,
      };
    }

    function requestsPage(items: RequestItem[], number = 0, totalPages = 1) {
      return { items, page: number, size: 25, totalElements: items.length, totalPages };
    }

    async function openRequests(
      customer = COMPANY,
      items = [
        requestItem(R1),
        requestItem(R2, {
          status: 'LOST',
          destination: null,
          departureDate: null,
          returnDate: null,
          datesNote: 'automne',
        }),
      ],
      permissions?: string[],
    ): Promise<void> {
      await render(`/customers/${customer.id}`, { customer, permissions });
      click('.tab-requests');
      await settle();
      const req = http.expectOne((r) => r.url === '/api/v1/requests');
      expect(req.request.params.toString()).toBe(
        `customerId=${customer.id}&page=0&size=25&sort=-createdAt`,
      );
      req.flush(requestsPage(items));
      await settle();
    }

    it('lists the requests of the customer, each status linking to its request', async () => {
      await openRequests();

      const rows = Array.from(el.querySelectorAll('table.requests tbody tr'));
      expect(rows.map((r) => text('.status', r))).toEqual(['En chiffrage', 'Perdue']);
      expect(rows[0].querySelector('.status a')?.getAttribute('href')).toBe(`/requests/${R1}`);
      expect(rows[0].querySelector('.status-badge')?.getAttribute('data-status')).toBe('QUOTING');
      expect(text('.destination', rows[0])).toBe('Istanbul');
      expect(text('.dates', rows[0])).toBe('10 juil. 2027 – 17 juil. 2027');
      expect(text('.created', rows[0])).toBe('15 nov. 2026');
      expect(text('.destination', rows[1])).toBe('—');
      expect(text('.dates', rows[1])).toBe('automne');
    });

    it('opens a new request for this customer', async () => {
      await openRequests(COMPANY, []);

      expect(text('.customer-requests .empty')).toBe('Aucune demande pour ce client.');
      expect(text('button.new-request')).toBe('Nouvelle demande');
      click('button.new-request');
      await settle();
      expect(TestBed.inject(Router).url).toBe(`/requests/new?customerId=${C1}`);
    });

    it('hides "New request" for an archived customer or without crm.write', async () => {
      await openRequests({ ...COMPANY, archived: true, archivedAt: '2026-11-21T08:00:00Z' }, []);
      expect(el.querySelector('button.new-request')).toBeNull();
      TestBed.resetTestingModule();

      await openRequests(COMPANY, [], []);
      expect(el.querySelector('button.new-request')).toBeNull();
    });

    it('shows an error and retries', async () => {
      await render(`/customers/${C1}`, { customer: COMPANY });
      click('.tab-requests');
      await settle();
      http
        .expectOne((r) => r.url === '/api/v1/requests')
        .flush({}, { status: 500, statusText: 'Server Error' });
      await settle();
      expect(text('.customer-requests .load-error span')).toBe(fr.common.list.loadError);

      click('.customer-requests .retry');
      http.expectOne((r) => r.url === '/api/v1/requests').flush(requestsPage([requestItem(R1)]));
      await settle();
      expect(el.querySelectorAll('table.requests tbody tr').length).toBe(1);
    });
  });

  describe('Documents tab', () => {
    const FILES = '/api/v1/files';
    const FOLDERS_URL = `${FILES}/workspaces/customer/${C1}/folders`;
    const F_CONTRACTS = '0190a1b2-0000-7000-8000-0000000000f2';
    const FOLDERS = [
      {
        id: F_CONTRACTS,
        parentId: null,
        name: 'CONTRACTS',
        systemKey: 'CONTRACTS',
        sensitive: false,
        version: 0,
      },
      {
        id: '0190a1b2-0000-7000-8000-0000000000f4',
        parentId: null,
        name: 'MISC',
        systemKey: 'MISC',
        sensitive: false,
        version: 0,
      },
    ];
    const USAGE = { usedBytes: 1024, quotaBytes: 1024 * 1024, maxFileBytes: 1024 * 1024 };

    /** Repond aux deux appels de l'ouverture d'un espace (dossiers, espace utilise). */
    async function answerSpace(): Promise<void> {
      http.expectOne(FOLDERS_URL).flush(FOLDERS);
      http.expectOne(`${FILES}/usage`).flush(USAGE);
      await settle();
    }

    it('adds the tab, closed at first: no file request is made before it is opened', async () => {
      await render(`/customers/${C1}`, { customer: COMPANY });

      expect(tabs().at(-1)).toBe('Documents');
      expect(el.querySelector('app-documents-space')).toBeNull();
      http.expectNone((r) => r.url.startsWith(FILES));
    });

    it('opens the space of the customer in the tab and keeps the tab in the URL', async () => {
      await render(`/customers/${C1}`, { customer: COMPANY });

      click('.tab-documents');
      await settle();
      await answerSpace();

      expect(el.querySelector('.tab-documents')?.getAttribute('aria-selected')).toBe('true');
      expect(el.querySelector('app-documents-space')).not.toBeNull();
      expect(text('.crumb-current')).toBe(fr.documents.workspace.customer);
      expect(
        Array.from(el.querySelectorAll('.folder-link .folder-name')).map((e) =>
          e.textContent?.trim(),
        ),
      ).toEqual([fr.documents.systemFolder.CONTRACTS, fr.documents.systemFolder.MISC]);
      expect(TestBed.inject(Router).url).toBe(`/customers/${C1}?tab=documents`);
    });

    it('opens the tab at once from ?tab=documents, and the folder from ?folder=', async () => {
      await render(`/customers/${C1}?tab=documents&folder=${F_CONTRACTS}`, { customer: COMPANY });
      await answerSpace();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${FILES}/folders/${F_CONTRACTS}/files`)
        .flush({ items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 });
      await settle();

      expect(el.querySelector('.tab-documents')?.getAttribute('aria-selected')).toBe('true');
      expect(text('.crumb-current')).toBe(fr.documents.systemFolder.CONTRACTS);
      expect(text('.empty-folder')).toBe(fr.documents.empty.folder);
    });

    it('does not read the customer again when only the folder changes', async () => {
      await render(`/customers/${C1}?tab=documents`, { customer: COMPANY });
      await answerSpace();

      click(`a.folder-link[data-folder="${F_CONTRACTS}"]`);
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${FILES}/folders/${F_CONTRACTS}/files`)
        .flush({ items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 });
      await settle();

      expect(TestBed.inject(Router).url).toBe(
        `/customers/${C1}?tab=documents&folder=${F_CONTRACTS}`,
      );
      // http.verify() (afterEach) : aucun second GET /customers/{id} ni /team
      expect(text('.crumb-current')).toBe(fr.documents.systemFolder.CONTRACTS);
    });

    it('removes the tab and the folder from the URL when the tab is left', async () => {
      await render(`/customers/${C1}?tab=documents&folder=${F_CONTRACTS}`, { customer: COMPANY });
      await answerSpace();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${FILES}/folders/${F_CONTRACTS}/files`)
        .flush({ items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 });
      await settle();

      click('.tab-info');
      await settle();

      expect(TestBed.inject(Router).url).toBe(`/customers/${C1}`);
      expect(el.querySelector('app-documents-space')).toBeNull();
      expect(text('.value-ice')).toBe('001234567000089');
    });

    it('makes the space read-only for an archived customer', async () => {
      await render(`/customers/${C1}?tab=documents&folder=${F_CONTRACTS}`, {
        customer: { ...COMPANY, archived: true, archivedAt: '2026-11-21T08:00:00Z' },
      });
      await answerSpace();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${FILES}/folders/${F_CONTRACTS}/files`)
        .flush({ items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 });
      await settle();

      expect(el.querySelector('.archived-banner')).not.toBeNull();
      expect(el.querySelector('button.upload')).toBeNull();
    });

    it('is open to a user without crm.write: the documents are for the whole agency', async () => {
      await render(`/customers/${C1}?tab=documents&folder=${F_CONTRACTS}`, {
        customer: COMPANY,
        permissions: [],
      });
      await answerSpace();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${FILES}/folders/${F_CONTRACTS}/files`)
        .flush({ items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 });
      await settle();

      expect(el.querySelector('button.upload')).not.toBeNull();
    });

    describe('with an upload in progress', () => {
      const FOLDER_FILES = `${FILES}/folders/${F_CONTRACTS}/files`;
      const EMPTY_PAGE = { items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 };

      /** Ouvre l'onglet Documents dans le dossier Contrats et y depose un fichier : l'envoi reste sans reponse. */
      async function startUpload(): Promise<TestRequest> {
        await render(`/customers/${C1}?tab=documents&folder=${F_CONTRACTS}`, { customer: COMPANY });
        await answerSpace();
        http.expectOne((r) => r.method === 'GET' && r.url === FOLDER_FILES).flush(EMPTY_PAGE);
        await settle();
        const input = el.querySelector<HTMLInputElement>('input.file-input')!;
        Object.defineProperty(input, 'files', {
          value: [new File(['x'.repeat(8)], 'contrat.pdf')],
          configurable: true,
        });
        input.dispatchEvent(new Event('change'));
        await settle();
        return http.expectOne((r) => r.method === 'POST' && r.url === FOLDER_FILES);
      }

      it('asks before leaving the tab and stays on it, the upload going on, when the user stays', async () => {
        const upload = await startUpload();

        click('.tab-info');
        await settle();

        expect(text('app-confirm-dialog .title')).toBe(fr.documents.leave.title);
        click('app-confirm-dialog button.cancel');
        await settle();
        expect(el.querySelector('.tab-documents')?.getAttribute('aria-selected')).toBe('true');
        expect(el.querySelector('app-documents-space')).not.toBeNull();
        expect(TestBed.inject(Router).url).toBe(
          `/customers/${C1}?tab=documents&folder=${F_CONTRACTS}`,
        );
        expect(upload.cancelled).toBe(false);

        harness.fixture.destroy();
        http.match(() => true);
      });

      it('leaves the tab and cancels the upload when the user confirms', async () => {
        const upload = await startUpload();

        click('.tab-info');
        await settle();
        click('app-confirm-dialog button.confirm');
        await settle();

        expect(upload.cancelled).toBe(true);
        expect(el.querySelector('.tab-info')?.getAttribute('aria-selected')).toBe('true');
        expect(el.querySelector('app-documents-space')).toBeNull();
        expect(TestBed.inject(Router).url).toBe(`/customers/${C1}`);
      });

      it('asks before leaving the record by a navigation of the router, and cancels on confirmation', async () => {
        const upload = await startUpload();

        // Pendant que la navigation attend la reponse de l'utilisateur, le routeur est occupe : pas de whenStable()
        const tick = async () => {
          await sleep(0);
          harness.detectChanges();
          await sleep(0);
          harness.detectChanges();
        };
        const navigation = TestBed.inject(Router).navigateByUrl('/customers');
        await tick();
        expect(text('app-confirm-dialog .title')).toBe(fr.documents.leave.title);
        expect(TestBed.inject(Router).url).toContain(`/customers/${C1}`);
        click('app-confirm-dialog button.confirm');
        await tick();

        expect(await navigation).toBe(true);
        expect(TestBed.inject(Router).url).toBe('/customers');
        expect(upload.cancelled).toBe(true);
      });

      it('changes tab and leaves the record without any question when nothing is being uploaded', async () => {
        await render(`/customers/${C1}?tab=documents&folder=${F_CONTRACTS}`, {
          customer: COMPANY,
        });
        await answerSpace();
        http.expectOne((r) => r.method === 'GET' && r.url === FOLDER_FILES).flush(EMPTY_PAGE);
        await settle();

        click('.tab-info');
        await settle();
        expect(el.querySelector('app-confirm-dialog')).toBeNull();
        expect(el.querySelector('.tab-info')?.getAttribute('aria-selected')).toBe('true');

        expect(await TestBed.inject(Router).navigateByUrl('/customers')).toBe(true);
      });
    });
  });
});
