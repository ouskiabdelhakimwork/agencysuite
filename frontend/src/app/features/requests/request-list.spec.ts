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
import { REQUEST_STATUSES, RequestItem, RequestStatus } from '../../core/api/requests-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import { registerAppLocales } from '../../core/i18n/locale-data';
import { RequestsPage } from './requests-page';

const BASE = '/api/v1/requests';
const ME_ID = '0190a1b2-0000-7000-8000-000000000001';
const SALES_ID = '0190a1b2-0000-7000-8000-000000000011';
const R1 = '0190a1b2-0000-7000-8000-0000000000a1';
const R2 = '0190a1b2-0000-7000-8000-0000000000a2';

const TEAM = [
  { id: ME_ID, fullName: 'Zineb Manager', status: 'ACTIVE' },
  { id: SALES_ID, fullName: 'Ali Sales', status: 'ACTIVE' },
];

function item(id: string, status: RequestStatus, extra: Partial<RequestItem> = {}): RequestItem {
  return {
    id,
    status,
    statusChangedAt: '2026-11-20T09:00:00Z',
    customer: {
      id: '0190a1b2-0000-7000-8000-0000000000c1',
      name: 'Atlas Pharma Test',
      type: 'COMPANY',
    },
    ownerUserId: SALES_ID,
    channel: 'PHONE',
    destination: 'Marrakech',
    departureDate: '2027-03-02',
    returnDate: null,
    datesNote: null,
    adults: 40,
    children: 0,
    budget: null,
    version: 0,
    createdAt: '2026-11-01T09:00:00Z',
    ...extra,
  };
}

const ITEMS = [
  item(R1, 'QUOTING'),
  item(R2, 'LOST', {
    customer: {
      id: '0190a1b2-0000-7000-8000-0000000000c2',
      name: 'Karim Test',
      type: 'INDIVIDUAL',
    },
    destination: null,
    departureDate: null,
    datesNote: 'printemps',
    adults: 2,
    children: 2,
    ownerUserId: null,
    channel: 'WALK_IN',
  }),
];

function page(items: RequestItem[], number = 0, totalPages = 1): PageResponse<RequestItem> {
  return { items, page: number, size: 25, totalElements: items.length + number * 25, totalPages };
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

describe('RequestList', () => {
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
  }

  function listRequest(): TestRequest {
    return http.expectOne((r) => r.url === BASE && r.method === 'GET');
  }

  async function render(
    url = '/requests?view=list',
    options: { result?: PageResponse<RequestItem>; lang?: string } = {},
  ): Promise<TestRequest> {
    await open(url, ['crm.write'], options.lang);
    const req = listRequest();
    req.flush(options.result ?? page(ITEMS));
    await settle();
    return req;
  }

  /** Ecran Demandes ouvert, profil et annuaire repondus ; les appels de liste restent en attente. */
  async function open(url: string, permissions: string[], lang = 'fr'): Promise<void> {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        provideRouter([
          { path: 'requests', component: RequestsPage },
          { path: 'requests/:id', component: Stub },
        ]),
      ],
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.setTranslation('ar', ar);
    TestBed.inject(LanguageService).use(lang);
    http = TestBed.inject(HttpTestingController);
    router = TestBed.inject(Router);
    const me = TestBed.inject(CurrentUserService).load();
    http.expectOne('/api/v1/me').flush(profile(permissions));
    await me;

    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(url);
    el = harness.routeNativeElement!;
    http.expectOne('/api/v1/team').flush(TEAM);
    await settle();
  }

  function rows(): HTMLTableRowElement[] {
    return Array.from(el.querySelectorAll<HTMLTableRowElement>('table.requests tbody tr'));
  }

  function cell(row: HTMLElement, name: string): string | undefined {
    return row.querySelector(`.${name}`)?.textContent?.replace(/\s+/g, ' ').trim();
  }

  function statusBox(status: RequestStatus): HTMLInputElement {
    return el.querySelector<HTMLInputElement>(`.status-filter input[data-status="${status}"]`)!;
  }

  it('lists the requests, newest first, with every column', async () => {
    const req = await render();

    expect(req.request.params.toString()).toBe('page=0&size=25&sort=-createdAt');
    expect(el.querySelector('app-request-board')).toBeNull();
    expect(el.querySelector('.view-list')?.getAttribute('aria-pressed')).toBe('true');
    expect(el.querySelector('.view-board')?.getAttribute('aria-pressed')).toBe('false');
    const [first, second] = rows();
    expect(cell(first, 'customer')).toBe('Atlas Pharma Test');
    expect(first.querySelector('.customer a')?.getAttribute('href')).toBe(`/requests/${R1}`);
    expect(cell(first, 'destination')).toBe('Marrakech');
    expect(cell(first, 'dates')).toBe('2 mars 2027');
    expect(cell(first, 'people')).toBe('40');
    expect(cell(first, 'status')).toBe('En chiffrage');
    expect(first.querySelector('.status-badge')?.getAttribute('data-status')).toBe('QUOTING');
    expect(cell(first, 'owner')).toBe('Ali Sales');
    expect(cell(first, 'channel')).toBe('Téléphone');
    expect(cell(first, 'created')).toBe('1 nov. 2026');

    expect(cell(second, 'destination')).toBe('');
    expect(cell(second, 'dates')).toBe('printemps');
    expect(cell(second, 'people')).toBe('2 + 2');
    expect(cell(second, 'status')).toBe('Perdue');
    expect(cell(second, 'channel')).toBe('Visite en agence');
    expect(
      Array.from(el.querySelectorAll('.status-filter input')).map((i) =>
        i.getAttribute('data-status'),
      ),
    ).toEqual([...REQUEST_STATUSES]);
  });

  it('filters by several statuses (repeated parameter), in the URL', async () => {
    await render();

    statusBox('LOST').click();
    await settle();
    expect(router.url).toBe('/requests?view=list&status=LOST');
    listRequest().flush(page([ITEMS[1]]));
    await settle();

    statusBox('NEW').click();
    await settle();
    expect(router.url).toBe('/requests?view=list&status=NEW&status=LOST');
    const both = listRequest();
    expect(both.request.params.getAll('status')).toEqual(['NEW', 'LOST']);
    both.flush(page([]));
    await settle();
    expect(statusBox('NEW').checked).toBe(true);
    expect(statusBox('LOST').checked).toBe(true);
    expect(statusBox('WON').checked).toBe(false);
    expect(el.querySelector('.empty')?.textContent?.trim()).toBe(fr.common.list.empty);

    statusBox('NEW').click();
    await settle();
    expect(router.url).toBe('/requests?view=list&status=LOST');
    listRequest().flush(page([ITEMS[1]]));
    await settle();
  });

  it('sorts, back to the first page', async () => {
    await render('/requests?view=list&page=3', { result: page(ITEMS, 2, 4) });

    const sort = el.querySelector<HTMLSelectElement>('select.sort')!;
    expect(Array.from(sort.options).map((o) => o.textContent?.trim())).toEqual([
      'Dernières créées',
      'Dernier changement de statut',
      'Date de départ',
    ]);
    sort.value = 'departureDate';
    sort.dispatchEvent(new Event('change'));
    await settle();
    expect(router.url).toBe('/requests?view=list&sort=departureDate');
    const req = listRequest();
    expect(req.request.params.toString()).toBe('page=0&size=25&sort=departureDate');
    req.flush(page(ITEMS));
    await settle();
    expect(el.querySelector<HTMLSelectElement>('select.sort')!.value).toBe('departureDate');
  });

  it('pages with the URL, keeping the filters', async () => {
    const first = await render(`/requests?view=list&status=QUOTING&ownerUserId=${SALES_ID}`, {
      result: page(ITEMS, 0, 3),
    });
    expect(first.request.params.toString()).toBe(
      `status=QUOTING&ownerUserId=${SALES_ID}&page=0&size=25&sort=-createdAt`,
    );

    el.querySelector<HTMLButtonElement>('.pagination .next')!.click();
    await settle();
    expect(router.url).toBe(`/requests?view=list&ownerUserId=${SALES_ID}&status=QUOTING&page=2`);
    const second = listRequest();
    expect(second.request.params.get('page')).toBe('1');
    expect(second.request.params.get('status')).toBe('QUOTING');
    second.flush(page(ITEMS, 1, 3));
    await settle();
    expect(el.querySelector('.page-number bdi')?.textContent?.trim()).toBe('2 / 3');
  });

  it('opens the request when a row is clicked', async () => {
    await render();

    rows()[1].querySelector<HTMLElement>('.destination')!.click();
    await settle();
    expect(router.url).toBe(`/requests/${R2}`);
  });

  it('shows an error and retries', async () => {
    await render();
    el.querySelector<HTMLInputElement>('.status-filter input[data-status="WON"]')!.click();
    await settle();
    listRequest().flush({}, { status: 500, statusText: 'Server Error' });
    await settle();

    expect(el.querySelector('.load-error span')?.textContent?.trim()).toBe(
      fr.common.list.loadError,
    );
    el.querySelector<HTMLButtonElement>('.load-error .retry')!.click();
    await settle();
    const retried = listRequest();
    expect(retried.request.params.getAll('status')).toEqual(['WON']);
    retried.flush(page([]));
    await settle();
    expect(el.querySelector('.load-error')).toBeNull();
  });

  describe('view switch', () => {
    it('goes from the list to the columns without the list-only statuses, sort and page', async () => {
      await render(`/requests?view=list&status=WON&sort=departureDate&page=2&q=fes&channel=EMAIL`, {
        result: page(ITEMS, 1, 2),
      });

      el.querySelector<HTMLButtonElement>('.view-board')!.click();
      await settle();
      expect(router.url).toBe('/requests?q=fes&channel=EMAIL');
      expect(el.querySelector('app-request-list')).toBeNull();
      const columns = http.match((r) => r.url === BASE && r.method === 'GET');
      expect(columns.map((r) => r.request.params.get('status'))).toEqual([...REQUEST_STATUSES]);
      expect(columns.every((r) => r.request.params.get('q') === 'fes')).toBe(true);
      expect(columns.every((r) => r.request.params.get('channel') === 'EMAIL')).toBe(true);
      columns.forEach((r) => r.flush(page([])));
      await settle();
      expect(el.querySelector('.view-board')?.getAttribute('aria-pressed')).toBe('true');
    });

    it('goes from the columns to the list, keeping the common filters', async () => {
      await open(`/requests?ownerUserId=${ME_ID}`, []);
      const columns = http.match((r) => r.url === BASE);
      expect(columns.length).toBe(5);
      columns.forEach((r) => r.flush(page([])));
      await settle();
      expect(el.querySelector<HTMLInputElement>('.filter-mine')!.checked).toBe(true);
      // Sans crm.write : pas de « Nouvelle demande ».
      expect(el.querySelector('a.new')).toBeNull();

      el.querySelector<HTMLButtonElement>('.view-list')!.click();
      await settle();
      expect(router.url).toBe(`/requests?view=list&ownerUserId=${ME_ID}`);
      const req = listRequest();
      expect(req.request.params.toString()).toBe(
        `ownerUserId=${ME_ID}&page=0&size=25&sort=-createdAt`,
      );
      req.flush(page(ITEMS));
      await settle();
      expect(rows().length).toBe(2);
    });
  });

  it('isolates the dates and people in Arabic', async () => {
    await render('/requests?view=list', { lang: 'ar' });

    const [first] = rows();
    expect(first.querySelector('.people bdi')?.getAttribute('dir')).toBe('ltr');
    expect(cell(first, 'status')).toBe(ar.crm.requests.status.QUOTING);
    expect(cell(first, 'dates')).not.toMatch(/[٠-٩]/);
    // Date seule en arabe : jour/mois/annee en chiffres latins, sans mois en lettres, dans un <time> LTR.
    expect(cell(first, 'dates')).toBe('02/03/2027');
    expect(first.querySelector('.created time')?.getAttribute('dir')).toBe('ltr');
    expect(cell(first, 'created')).toBe('01/11/2026');
  });
});
