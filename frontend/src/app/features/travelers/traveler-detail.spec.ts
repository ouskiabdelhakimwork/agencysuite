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
import { CustomerResponse } from '../../core/api/customers-api';
import { TravelerResponse } from '../../core/api/travelers-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import { registerAppLocales } from '../../core/i18n/locale-data';
import { leaveWithUploads } from '../documents/leave-guard';
import { TravelerDetail, splitCustomerName } from './traveler-detail';

const BASE = '/api/v1/travelers';
const ME_ID = '0190a1b2-0000-7000-8000-000000000001';
const T1 = '0190a1b2-0000-7000-8000-0000000000e1';
const T2 = '0190a1b2-0000-7000-8000-0000000000e2';
const C1 = '0190a1b2-0000-7000-8000-0000000000c1';
const C2 = '0190a1b2-0000-7000-8000-0000000000c2';
const CONFLICT = { status: 409, statusText: 'Conflict' };

const WITH_IDENTITY = ['crm.write', 'identity.read'];

const TRAVELER: TravelerResponse = {
  id: T1,
  lastName: 'Bennani',
  firstName: 'Yasmine',
  lastNameAr: 'بناني',
  firstNameAr: 'ياسمين',
  gender: 'FEMALE',
  birthDate: '1990-04-12',
  birthDateHidden: false,
  birthPlace: 'Fès',
  birthPlaceHidden: false,
  nationality: 'MA',
  email: 'yasmine@example.test',
  phone: '+212600000002',
  dietary: null,
  emergencyContactName: null,
  emergencyContactPhone: null,
  notes: null,
  archived: false,
  archivedAt: null,
  customers: [
    { id: C1, name: 'Atlas Événements', type: 'COMPANY', archived: false },
    { id: C2, name: 'Karim Alaoui', type: 'INDIVIDUAL', archived: true },
  ],
  version: 2,
  createdAt: '2026-11-01T09:00:00Z',
  updatedAt: '2026-11-20T10:00:00Z',
};

/** Vue d'un utilisateur sans identity.read : valeurs retirees, drapeau « masque ». */
const MASKED: TravelerResponse = {
  ...TRAVELER,
  birthDate: null,
  birthDateHidden: true,
  birthPlace: null,
  birthPlaceHidden: true,
};

const CUSTOMER: CustomerResponse = {
  id: C2,
  type: 'INDIVIDUAL',
  name: 'Alaoui Karim Amine',
  ice: null,
  ifNumber: null,
  rc: null,
  email: 'karim@example.test',
  phone: '+212600000003',
  addressLine: null,
  city: null,
  country: 'MA',
  preferredLocale: 'fr',
  sector: null,
  source: null,
  ownerUserId: ME_ID,
  notes: null,
  archived: false,
  archivedAt: null,
  contacts: [],
  version: 0,
  createdAt: '2026-11-01T09:00:00Z',
  updatedAt: '2026-11-01T09:00:00Z',
};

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

@Component({ template: '' })
class Stub {}

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

describe('splitCustomerName', () => {
  it('cuts at the first space: last name, then the rest as first name', () => {
    expect(splitCustomerName('Alaoui Karim Amine')).toEqual({
      lastName: 'Alaoui',
      firstName: 'Karim Amine',
    });
    expect(splitCustomerName('  Bennani  ')).toEqual({ lastName: 'Bennani', firstName: '' });
  });
});

describe('TravelerDetail', () => {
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
    options: { permissions?: string[]; traveler?: TravelerResponse } = {},
  ): Promise<void> {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        provideRouter([
          { path: 'travelers', component: Stub },
          { path: 'travelers/new', component: TravelerDetail },
          // Meme garde de sortie que la vraie route (app.routes.ts)
          { path: 'travelers/:id', component: TravelerDetail, canDeactivate: [leaveWithUploads] },
          { path: 'customers/:id', component: Stub },
        ]),
      ],
    });
    TestBed.inject(TranslateService).setTranslation('fr', fr);
    TestBed.inject(LanguageService).use('fr');
    http = TestBed.inject(HttpTestingController);
    const me = TestBed.inject(CurrentUserService).load();
    http.expectOne('/api/v1/me').flush(profile(options.permissions ?? WITH_IDENTITY));
    await me;

    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(url);
    el = harness.routeNativeElement!;
    if (options.traveler) {
      http.expectOne(`${BASE}/${options.traveler.id}`).flush(options.traveler);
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

  function field(selector: string): HTMLInputElement {
    return el.querySelector<HTMLInputElement>(selector)!;
  }

  async function submit(): Promise<void> {
    el.querySelector<HTMLFormElement>('form.traveler-form')!.dispatchEvent(new Event('submit'));
    await settle();
  }

  function expectPut(): TestRequest {
    return http.expectOne((r) => r.url === `${BASE}/${T1}` && r.method === 'PUT');
  }

  describe('traveler page', () => {
    it('shows the Arabic names right-to-left and the protected fields with identity.read', async () => {
      await render(`/travelers/${T1}`, { traveler: TRAVELER });

      expect(text('h1 .traveler-name')).toBe('Bennani Yasmine');
      const arabic = el.querySelector('.traveler-name-ar')!;
      expect(arabic.getAttribute('dir')).toBe('rtl');
      expect(arabic.getAttribute('lang')).toBe('ar');
      expect(el.querySelector('.value-last-name-ar bdi')?.getAttribute('dir')).toBe('rtl');
      expect(text('.value-gender')).toBe('Femme');
      expect(text('.value-birth-date')).toBe('12 avr. 1990');
      expect(text('.value-birth-place')).toBe('Fès');
      expect(text('.value-nationality')).toBe('Maroc');
      expect(el.querySelector('.value-phone bdi')?.getAttribute('dir')).toBe('ltr');
    });

    it('shows "Masqué" for the protected fields without identity.read', async () => {
      await render(`/travelers/${T1}`, { traveler: MASKED, permissions: ['crm.write'] });

      expect(text('.value-birth-date')).toBe(fr.crm.hidden);
      expect(text('.value-birth-place')).toBe(fr.crm.hidden);
    });

    it('shows "—" when the protected fields are simply empty', async () => {
      await render(`/travelers/${T1}`, {
        traveler: { ...TRAVELER, birthDate: null, birthPlace: null },
      });

      expect(text('.value-birth-date')).toBe('—');
      expect(text('.value-birth-place')).toBe('—');
    });

    it('labels an unknown gender neutrally', async () => {
      await render(`/travelers/${T1}`, { traveler: { ...TRAVELER, gender: 'OTHER' } });

      expect(text('.value-gender')).toBe(fr.common.unknownValue);
    });

    it('shows a translated message for an unknown traveler', async () => {
      await render('/travelers/not-a-uuid');

      expect(text('.not-found')).toBe(fr.crm.travelers.detail.notFound);
    });

    it('lists the linked customers with a link and the archived badge', async () => {
      await render(`/travelers/${T1}`, { traveler: TRAVELER });

      const items = Array.from(el.querySelectorAll('.traveler-customers .linked li'));
      expect(items.map((li) => text('a', li))).toEqual(['Atlas Événements', 'Karim Alaoui']);
      expect(items[0].querySelector('a')?.getAttribute('href')).toBe(`/customers/${C1}`);
      expect(items[0].querySelector('.archived')).toBeNull();
      expect(text('.archived', items[1])).toBe(fr.crm.travelers.customers.archived);
    });

    it('archives after confirmation and restores from the banner', async () => {
      await render(`/travelers/${T1}`, { traveler: TRAVELER });

      click('button.archive');
      await settle();
      expect(text('app-confirm-dialog .subject bdi')).toBe('Bennani Yasmine');
      click('app-confirm-dialog button.confirm');
      await settle();
      http.expectOne(`${BASE}/${T1}/archive`).flush({ ...TRAVELER, archived: true });
      await settle();
      expect(text('.archived-banner span')).toBe(fr.crm.travelers.detail.archivedBanner);

      click('.archived-banner button.restore');
      await settle();
      http.expectOne(`${BASE}/${T1}/restore`).flush(TRAVELER);
      await settle();
      expect(el.querySelector('.archived-banner')).toBeNull();
      expect(text('app-notice .notice-text')).toBe(fr.crm.travelers.detail.restoredDone);
    });

    it('hides every write button without crm.write', async () => {
      await render(`/travelers/${T1}`, {
        traveler: { ...TRAVELER, archived: true },
        permissions: ['identity.read'],
      });

      expect(el.querySelector('button.edit')).toBeNull();
      expect(el.querySelector('button.archive')).toBeNull();
      expect(el.querySelector('button.restore')).toBeNull();
      expect(el.querySelector('button.link-customer')).toBeNull();
      expect(el.querySelector('button.unlink')).toBeNull();
    });
  });

  describe('form and protected identity fields', () => {
    it('edits the birth date and place with identity.read and sends them', async () => {
      await render(`/travelers/${T1}`, { traveler: TRAVELER });
      click('button.edit');
      await settle();

      expect(field('input[name="lastNameAr"]').getAttribute('dir')).toBe('rtl');
      expect(field('input[name="firstNameAr"]').getAttribute('dir')).toBe('rtl');
      expect(field('input[name="birthDate"]').type).toBe('date');
      expect(field('input[name="birthDate"]').value).toBe('1990-04-12');
      type('input[name="birthPlace"]', 'Meknès');
      await submit();

      const req = expectPut();
      expect(req.request.body).toEqual({
        lastName: 'Bennani',
        firstName: 'Yasmine',
        lastNameAr: 'بناني',
        firstNameAr: 'ياسمين',
        gender: 'FEMALE',
        birthDate: '1990-04-12',
        birthPlace: 'Meknès',
        nationality: 'MA',
        email: 'yasmine@example.test',
        phone: '+212600000002',
        dietary: null,
        emergencyContactName: null,
        emergencyContactPhone: null,
        notes: null,
        version: 2,
        confirmDuplicate: false,
      });
      req.flush({ ...TRAVELER, birthPlace: 'Meknès', version: 3 });
      await settle();
      expect(text('.value-birth-place')).toBe('Meknès');
      expect(text('app-notice .notice-text')).toBe(fr.crm.travelers.detail.saved);
    });

    it('disables the birth fields without identity.read and never sends them', async () => {
      await render(`/travelers/${T1}`, { traveler: MASKED, permissions: ['crm.write'] });
      click('button.edit');
      await settle();

      const birthDate = field('input[name="birthDate"]');
      const birthPlace = field('input[name="birthPlace"]');
      expect(birthDate.disabled).toBe(true);
      expect(birthDate.value).toBe(fr.crm.hidden);
      expect(birthPlace.disabled).toBe(true);
      expect(birthPlace.value).toBe(fr.crm.hidden);
      type('input[name="dietary"]', 'Sans gluten');
      await submit();

      const body = expectPut().request.body;
      expect(Object.hasOwn(body, 'birthDate')).toBe(false);
      expect(Object.hasOwn(body, 'birthPlace')).toBe(false);
      expect(body.dietary).toBe('Sans gluten');
    });

    it('refuses a future birth date', async () => {
      await render(`/travelers/${T1}`, { traveler: TRAVELER });
      click('button.edit');
      await settle();
      type('input[name="birthDate"]', '2999-01-01');
      await submit();

      http.expectNone((r) => r.method === 'PUT');
      expect(text('input[name="birthDate"] + app-field-error')).toBe(
        fr.crm.travelers.errors.birthDate,
      );
    });

    it('offers the nationalities with Morocco first', async () => {
      await render('/travelers/new');

      const options = Array.from(
        el.querySelectorAll<HTMLOptionElement>('select[name="nationality"] option'),
      ).filter((o) => o.value !== '');
      expect(options[0].value).toBe('MA');
      expect(options[0].textContent?.trim()).toBe('Maroc');
      expect(options.length).toBeGreaterThan(200);
    });

    it('keeps the input on a stale version until "Reload"', async () => {
      await render(`/travelers/${T1}`, { traveler: TRAVELER });
      click('button.edit');
      await settle();
      type('input[name="phone"]', '+212600000099');
      await submit();
      expectPut().flush(problem('stale-version', 'x'), CONFLICT);
      await settle();

      expect(text('.traveler-form .form-error')).toContain(fr.common.stale.message);
      expect(field('input[name="phone"]').value).toBe('+212600000099');
      click('.traveler-form button.reload');
      await settle();
      http.expectOne(`${BASE}/${T1}`).flush({ ...TRAVELER, phone: '+212600000077', version: 5 });
      await settle();

      expect(field('input[name="phone"]').value).toBe('+212600000077');
      await submit();
      expect(expectPut().request.body.version).toBe(5);
    });
  });

  describe('field errors', () => {
    async function create(): Promise<TestRequest> {
      await render('/travelers/new');
      type('input[name="lastName"]', 'Bennani');
      type('input[name="firstName"]', 'Yasmine');
      type('input[name="birthDate"]', '1990-04-12');
      await submit();
      return http.expectOne((r) => r.url === BASE && r.method === 'POST');
    }

    it('flags an implausible phone and emergency contact phone before sending', async () => {
      await render('/travelers/new');
      type('input[name="lastName"]', 'Bennani');
      type('input[name="firstName"]', 'Yasmine');
      type('input[name="phone"]', '069865987854');
      type('input[name="emergencyContactPhone"]', '+21206 61 00 00 00');
      await submit();

      http.expectNone((r) => r.method === 'POST');
      expect(text('input[name="phone"] + app-field-error')).toBe(fr.common.form.phone);
      expect(text('input[name="emergencyContactPhone"] + app-field-error')).toBe(
        fr.common.form.phone,
      );
    });

    it('shows the server errors under their fields, a rule on the birth date included', async () => {
      (await create()).flush(
        validationFailed([
          { field: 'birthDateAfterMinimum', code: 'INVALID' },
          { field: 'emergencyContactPhone', code: 'INVALID_PHONE' },
        ]),
        BAD_REQUEST,
      );
      await settle();

      expect(text('input[name="birthDate"] + app-field-error')).toBe(fr.common.validation.INVALID);
      expect(text('input[name="emergencyContactPhone"] + app-field-error')).toBe(
        fr.common.validation.INVALID_PHONE,
      );
      expect(el.querySelector('.traveler-form .form-error')).toBeNull();
    });

    it('keeps the banner for a 400 without field errors', async () => {
      (await create()).flush(validationFailed(), BAD_REQUEST);
      await settle();

      expect(text('.traveler-form .form-error')).toBe(INVALID_FIELDS);
    });
  });

  describe('creation', () => {
    it('warns about a possible duplicate and saves anyway with confirmDuplicate', async () => {
      await render('/travelers/new');
      expect(text('h1')).toBe(fr.crm.travelers.detail.newTitle);
      type('input[name="lastName"]', 'Bennani');
      type('input[name="firstName"]', 'Yasmine');
      type('input[name="birthDate"]', '1990-04-12');
      await submit();

      const first = http.expectOne((r) => r.url === BASE && r.method === 'POST');
      expect(first.request.body.birthDate).toBe('1990-04-12');
      expect(first.request.body.confirmDuplicate).toBe(false);
      first.flush(
        problem('possible-duplicate', 'x', {
          candidates: [
            {
              id: T1,
              lastName: 'Bennani',
              firstName: 'Yasmine',
              criteria: ['NAME_AND_BIRTH_DATE'],
            },
          ],
        }),
        CONFLICT,
      );
      await settle();

      const dialog = el.querySelector('app-duplicate-dialog')!;
      expect(text('.candidate-name', dialog)).toBe('Bennani Yasmine');
      expect(text('.criteria', dialog)).toBe('En commun : Nom et date de naissance');
      expect(dialog.querySelector('a.open')?.getAttribute('href')).toBe(`/travelers/${T1}`);

      click('app-duplicate-dialog button.confirm');
      await settle();
      const second = http.expectOne((r) => r.url === BASE && r.method === 'POST');
      expect(second.request.body).toEqual({ ...first.request.body, confirmDuplicate: true });
      second.flush({ ...TRAVELER, id: T2 }, { status: 201, statusText: 'Created' });
      await settle();
      http.expectOne(`${BASE}/${T2}`).flush({ ...TRAVELER, id: T2 });
      await settle();
      expect(TestBed.inject(Router).url).toBe(`/travelers/${T2}`);
    });

    it('prefills from an individual customer and links the new traveler to it', async () => {
      await render(`/travelers/new?customerId=${C2}`);
      http.expectOne(`/api/v1/customers/${C2}`).flush(CUSTOMER);
      await settle();

      expect(text('.from-customer-name')).toBe('Alaoui Karim Amine');
      expect(text('.prefilled')).toBe(fr.crm.travelers.detail.prefilled);
      expect(field('input[name="lastName"]').value).toBe('Alaoui');
      expect(field('input[name="firstName"]').value).toBe('Karim Amine');
      expect(field('input[name="email"]').value).toBe('karim@example.test');
      expect(field('input[name="phone"]').value).toBe('+212600000003');
      await submit();

      const req = http.expectOne((r) => r.url === BASE && r.method === 'POST');
      expect(req.request.body).toMatchObject({
        lastName: 'Alaoui',
        firstName: 'Karim Amine',
        email: 'karim@example.test',
        phone: '+212600000003',
        customerIds: [C2],
        confirmDuplicate: false,
      });
      req.flush({ ...TRAVELER, id: T2 }, { status: 201, statusText: 'Created' });
      await settle();
      http.expectOne(`${BASE}/${T2}`).flush({ ...TRAVELER, id: T2 });
      await settle();
    });

    it('prefills nothing from a company customer, only links the new traveler to it', async () => {
      await render(`/travelers/new?customerId=${C1}`);
      http.expectOne(`/api/v1/customers/${C1}`).flush({
        ...CUSTOMER,
        id: C1,
        type: 'COMPANY',
        name: 'Atlas Événements',
        email: 'contact@atlas.example.test',
        phone: '+212522000000',
      });
      await settle();

      expect(text('.from-customer-name')).toBe('Atlas Événements');
      expect(el.querySelector('.prefilled')).toBeNull();
      expect(field('input[name="lastName"]').value).toBe('');
      expect(field('input[name="firstName"]').value).toBe('');
      expect(field('input[name="email"]').value).toBe('');
      expect(field('input[name="phone"]').value).toBe('');

      type('input[name="lastName"]', 'Berrada');
      type('input[name="firstName"]', 'Omar');
      await submit();
      const req = http.expectOne((r) => r.url === BASE && r.method === 'POST');
      expect(req.request.body).toMatchObject({
        lastName: 'Berrada',
        firstName: 'Omar',
        email: null,
        phone: null,
        customerIds: [C1],
      });
      req.flush({ ...TRAVELER, id: T2 }, { status: 201, statusText: 'Created' });
      await settle();
      http.expectOne(`${BASE}/${T2}`).flush({ ...TRAVELER, id: T2 });
      await settle();
    });
  });

  describe('linked customers', () => {
    async function openLink(): Promise<void> {
      await render(`/travelers/${T1}`, { traveler: TRAVELER });
      click('button.link-customer');
      await settle();
      const input = el.querySelector<HTMLInputElement>('.link-panel app-search-box input')!;
      input.value = 'oasis';
      input.dispatchEvent(new Event('input'));
      await sleep(350);
      await settle();
      const search = http.expectOne((r) => r.url === '/api/v1/customers');
      expect(search.request.params.get('q')).toBe('oasis');
      search.flush({
        items: [
          {
            id: '0190a1b2-0000-7000-8000-0000000000c9',
            type: 'COMPANY',
            name: 'Oasis Tours',
            email: null,
            phone: null,
            city: null,
            ownerUserId: null,
            archived: false,
          },
        ],
        page: 0,
        size: 10,
        totalElements: 1,
        totalPages: 1,
      });
      await settle();
    }

    it('links a customer found by the search', async () => {
      await openLink();
      click('.link-panel button.link');
      await settle();
      const req = http.expectOne(`${BASE}/${T1}/customers/0190a1b2-0000-7000-8000-0000000000c9`);
      expect(req.request.method).toBe('PUT');
      req.flush({
        ...TRAVELER,
        customers: [
          ...TRAVELER.customers,
          {
            id: '0190a1b2-0000-7000-8000-0000000000c9',
            name: 'Oasis Tours',
            type: 'COMPANY',
            archived: false,
          },
        ],
      });
      await settle();

      expect(el.querySelectorAll('.traveler-customers .linked li')).toHaveLength(3);
      expect(text('app-notice .notice-text')).toBe(fr.crm.travelers.customers.linked);
    });

    it('shows the customer-archived message when linking is refused', async () => {
      await openLink();
      click('.link-panel button.link');
      await settle();
      http
        .expectOne(`${BASE}/${T1}/customers/0190a1b2-0000-7000-8000-0000000000c9`)
        .flush(problem('customer-archived', 'Ce client est archivé.'), CONFLICT);
      await settle();

      expect(text('.traveler-customers app-notice .notice-text')).toBe('Ce client est archivé.');
    });

    it('unlinks a customer', async () => {
      await render(`/travelers/${T1}`, { traveler: TRAVELER });
      click(`.linked li[data-id="${C1}"] button.unlink`);
      await settle();
      const req = http.expectOne(`${BASE}/${T1}/customers/${C1}`);
      expect(req.request.method).toBe('DELETE');
      req.flush(null, { status: 204, statusText: 'No Content' });
      await settle();

      const items = Array.from(el.querySelectorAll('.traveler-customers .linked li'));
      expect(items.map((li) => li.getAttribute('data-id'))).toEqual([C2]);
      expect(text('app-notice .notice-text')).toBe(fr.crm.travelers.customers.unlinked);
    });
  });

  describe('tabs and Documents', () => {
    const FILES = '/api/v1/files';
    const FOLDERS_URL = `${FILES}/workspaces/traveler/${T1}/folders`;
    const F_VISAS = '0190a1b2-0000-7000-8000-0000000000f2';
    const FOLDERS = [
      {
        id: F_VISAS,
        parentId: null,
        name: 'VISAS',
        systemKey: 'VISAS',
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
    const EMPTY = { items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 };

    const tabs = () =>
      Array.from(el.querySelectorAll('.tabs [role="tab"]')).map((t) => t.textContent?.trim());

    /** Ouverture de l'espace : l'annuaire de l'equipe (auteurs des fichiers), les dossiers, l'espace utilise. */
    async function answerSpace(): Promise<void> {
      http.match('/api/v1/team').forEach((request) => request.flush([]));
      http.expectOne(FOLDERS_URL).flush(FOLDERS);
      http.expectOne(`${FILES}/usage`).flush(USAGE);
      await settle();
    }

    it('shows Information and Documents tabs, the information first with the linked customers', async () => {
      await render(`/travelers/${T1}`, { traveler: TRAVELER });

      expect(tabs()).toEqual([
        fr.crm.travelers.detail.tabs.info,
        fr.crm.travelers.detail.tabs.documents,
      ]);
      expect(el.querySelector('.tab-info')?.getAttribute('aria-selected')).toBe('true');
      expect(el.querySelector('dl.info')).not.toBeNull();
      expect(el.querySelector('.traveler-customers')).not.toBeNull();
      expect(el.querySelector('app-documents-space')).toBeNull();
      http.expectNone((r) => r.url.startsWith(FILES));
    });

    it('opens the space of the traveler in the Documents tab and keeps the tab in the URL', async () => {
      await render(`/travelers/${T1}`, { traveler: TRAVELER });

      click('.tab-documents');
      await settle();
      await answerSpace();

      expect(text('.crumb-current')).toBe(fr.documents.workspace.traveler);
      expect(
        Array.from(el.querySelectorAll('.folder-link .folder-name')).map((e) =>
          e.textContent?.trim(),
        ),
      ).toEqual([fr.documents.systemFolder.VISAS, fr.documents.systemFolder.MISC]);
      expect(el.querySelector('dl.info')).toBeNull();
      expect(TestBed.inject(Router).url).toBe(`/travelers/${T1}?tab=documents`);
    });

    it('opens the tab and the folder from the URL', async () => {
      await render(`/travelers/${T1}?tab=documents&folder=${F_VISAS}`, { traveler: TRAVELER });
      await answerSpace();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${FILES}/folders/${F_VISAS}/files`)
        .flush(EMPTY);
      await settle();

      expect(text('.crumb-current')).toBe(fr.documents.systemFolder.VISAS);
    });

    it('does not read the traveler again when only the folder or the tab changes', async () => {
      await render(`/travelers/${T1}?tab=documents`, { traveler: TRAVELER });
      await answerSpace();

      click(`a.folder-link[data-folder="${F_VISAS}"]`);
      await settle();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${FILES}/folders/${F_VISAS}/files`)
        .flush(EMPTY);
      await settle();
      click('.tab-info');
      await settle();

      // http.verify() (afterEach) : aucun second GET /travelers/{id}
      expect(TestBed.inject(Router).url).toBe(`/travelers/${T1}`);
      expect(el.querySelector('dl.info')).not.toBeNull();
    });

    it('keeps the form of a traveler in edition when the user visits the Documents tab and comes back', async () => {
      await render(`/travelers/${T1}`, { traveler: TRAVELER });
      click('button.edit');
      await settle();
      type('input[name="lastName"]', 'Bennani-Alaoui');

      click('.tab-documents');
      await settle();
      await answerSpace();
      click('.tab-info');
      await settle();

      expect(field('input[name="lastName"]').value).toBe('Bennani-Alaoui');
    });

    it('has no Documents tab on the creation form', async () => {
      await render('/travelers/new', {});

      expect(el.querySelector('.tabs')).toBeNull();
    });

    it('makes the space read-only for an archived traveler', async () => {
      await render(`/travelers/${T1}?tab=documents&folder=${F_VISAS}`, {
        traveler: { ...TRAVELER, archived: true, archivedAt: '2026-11-21T08:00:00Z' },
      });
      await answerSpace();
      http
        .expectOne((r) => r.method === 'GET' && r.url === `${FILES}/folders/${F_VISAS}/files`)
        .flush(EMPTY);
      await settle();

      expect(el.querySelector('button.upload')).toBeNull();
    });

    describe('with an upload in progress', () => {
      const FOLDER_FILES = `${FILES}/folders/${F_VISAS}/files`;

      /** Ouvre l'onglet Documents dans le dossier Visas et y depose un fichier : l'envoi reste sans reponse. */
      async function startUpload(): Promise<TestRequest> {
        await render(`/travelers/${T1}?tab=documents&folder=${F_VISAS}`, { traveler: TRAVELER });
        await answerSpace();
        http.expectOne((r) => r.method === 'GET' && r.url === FOLDER_FILES).flush(EMPTY);
        await settle();
        const input = el.querySelector<HTMLInputElement>('input.file-input')!;
        Object.defineProperty(input, 'files', {
          value: [new File(['x'.repeat(8)], 'visa.pdf')],
          configurable: true,
        });
        input.dispatchEvent(new Event('change'));
        await settle();
        return http.expectOne((r) => r.method === 'POST' && r.url === FOLDER_FILES);
      }

      it('asks before leaving the tab, stays when the user stays, and cancels the upload when the user leaves', async () => {
        const upload = await startUpload();

        click('.tab-info');
        await settle();
        expect(text('app-confirm-dialog .title')).toBe(fr.documents.leave.title);
        click('app-confirm-dialog button.cancel');
        await settle();
        expect(el.querySelector('.tab-documents')?.getAttribute('aria-selected')).toBe('true');
        expect(upload.cancelled).toBe(false);

        click('.tab-info');
        await settle();
        click('app-confirm-dialog button.confirm');
        await settle();
        expect(upload.cancelled).toBe(true);
        expect(el.querySelector('.tab-info')?.getAttribute('aria-selected')).toBe('true');
        expect(TestBed.inject(Router).url).toBe(`/travelers/${T1}`);
      });

      it('asks before leaving the record by a navigation of the router', async () => {
        const upload = await startUpload();

        // Pendant que la navigation attend la reponse de l'utilisateur, le routeur est occupe : pas de whenStable()
        const tick = async () => {
          await sleep(0);
          harness.detectChanges();
          await sleep(0);
          harness.detectChanges();
        };
        const navigation = TestBed.inject(Router).navigateByUrl('/travelers');
        await tick();
        expect(text('app-confirm-dialog .title')).toBe(fr.documents.leave.title);
        click('app-confirm-dialog button.confirm');
        await tick();

        expect(await navigation).toBe(true);
        expect(upload.cancelled).toBe(true);
      });
    });
  });
});
