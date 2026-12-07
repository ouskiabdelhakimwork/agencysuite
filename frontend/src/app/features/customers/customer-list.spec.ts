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
import { CustomerItem } from '../../core/api/customers-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import { CustomerList } from './customer-list';

const CUSTOMERS_URL = '/api/v1/customers';
const ME_ID = '0190a1b2-0000-7000-8000-000000000001';
const SALES_ID = '0190a1b2-0000-7000-8000-000000000011';
const GONE_ID = '0190a1b2-0000-7000-8000-0000000000ff';
const C1 = '0190a1b2-0000-7000-8000-0000000000c1';
const C2 = '0190a1b2-0000-7000-8000-0000000000c2';

const TEAM = [
  { id: ME_ID, fullName: 'Zineb Manager', status: 'ACTIVE' },
  { id: SALES_ID, fullName: 'Ali Sales', status: 'INVITED' },
];

const ITEMS: CustomerItem[] = [
  {
    id: C1,
    type: 'COMPANY',
    name: 'Atlas Événements',
    email: 'contact@atlas.example.test',
    phone: '+212522000000',
    city: 'Casablanca',
    ownerUserId: ME_ID,
    archived: false,
  },
  {
    id: C2,
    type: 'INDIVIDUAL',
    name: 'Karim Alaoui',
    email: null,
    phone: '+212600000003',
    city: null,
    ownerUserId: GONE_ID,
    archived: false,
  },
];

function page(items: CustomerItem[], number = 0, totalPages = 1): PageResponse<CustomerItem> {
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

describe('CustomerList', () => {
  let http: HttpTestingController;
  let harness: RouterTestingHarness;
  let el: HTMLElement;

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
    return http.expectOne((r) => r.url === CUSTOMERS_URL && r.method === 'GET');
  }

  async function render(
    url = '/customers',
    options: { permissions?: string[]; result?: PageResponse<CustomerItem>; lang?: string } = {},
  ): Promise<TestRequest> {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        provideRouter([
          { path: 'customers', component: CustomerList },
          { path: 'customers/new', component: Stub },
          { path: 'customers/:id', component: Stub },
        ]),
      ],
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.setTranslation('ar', ar);
    TestBed.inject(LanguageService).use(options.lang ?? 'fr');
    http = TestBed.inject(HttpTestingController);
    const me = TestBed.inject(CurrentUserService).load();
    http.expectOne('/api/v1/me').flush(profile(options.permissions ?? ['crm.write']));
    await me;

    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(url);
    el = harness.routeNativeElement!;
    http.expectOne('/api/v1/team').flush(TEAM);
    const req = listRequest();
    req.flush(options.result ?? page(ITEMS));
    await settle();
    return req;
  }

  function rows(): HTMLTableRowElement[] {
    return Array.from(el.querySelectorAll<HTMLTableRowElement>('table.customers tbody tr'));
  }

  function cell(row: HTMLElement, name: string): string | undefined {
    return row.querySelector(`.${name}`)?.textContent?.replace(/\s+/g, ' ').trim();
  }

  function select(selector: string, value: string): void {
    const element = el.querySelector<HTMLSelectElement>(selector)!;
    element.value = value;
    element.dispatchEvent(new Event('change'));
  }

  function type(text: string): void {
    const input = el.querySelector<HTMLInputElement>('app-search-box input')!;
    input.value = text;
    input.dispatchEvent(new Event('input'));
  }

  function url(): string {
    return TestBed.inject(Router).url;
  }

  it('shows the columns with translated type, owner names and isolated phones', async () => {
    const req = await render();

    expect(req.request.params.toString()).toBe('archived=false&page=0&size=25&sort=name');
    const [atlas, karim] = rows();
    expect(cell(atlas, 'name')).toBe('Atlas Événements');
    expect(cell(atlas, 'type')).toBe('Entreprise');
    expect(cell(atlas, 'city')).toBe('Casablanca');
    expect(atlas.querySelector('.phone bdi')?.getAttribute('dir')).toBe('ltr');
    expect(cell(atlas, 'phone')).toBe('+212522000000');
    expect(cell(atlas, 'email')).toBe('contact@atlas.example.test');
    expect(cell(atlas, 'owner')).toBe('Zineb Manager');
    expect(cell(karim, 'type')).toBe('Particulier');
    // Responsable desactive : absent de l'annuaire, jamais son identifiant.
    expect(cell(karim, 'owner')).toBe('Utilisateur inconnu');
    expect(el.textContent).not.toContain(GONE_ID);
    expect(
      el.querySelector('app-pagination .total')?.textContent?.replace(/\s+/g, ' ').trim(),
    ).toBe('Résultats : 2');
  });

  it('labels an unknown customer type neutrally, never with the raw code', async () => {
    await render('/customers', { result: page([{ ...ITEMS[0], type: 'PARTNER' }]) });

    expect(cell(rows()[0], 'type')).toBe(fr.common.unknownValue);
    expect(el.textContent).not.toContain('PARTNER');
  });

  it('reads the list state from the URL (shared link or back navigation)', async () => {
    const req = await render(
      `/customers?q=atlas&type=COMPANY&ownerUserId=${SALES_ID}&archived=true&page=2&sort=-createdAt`,
      { result: page(ITEMS, 1, 2) },
    );

    const params = req.request.params;
    expect(params.get('q')).toBe('atlas');
    expect(params.get('type')).toBe('COMPANY');
    expect(params.get('ownerUserId')).toBe(SALES_ID);
    expect(params.get('archived')).toBe('true');
    expect(params.get('page')).toBe('1');
    expect(params.get('sort')).toBe('-createdAt');
    expect(el.querySelector<HTMLInputElement>('app-search-box input')?.value).toBe('atlas');
    expect(el.querySelector<HTMLSelectElement>('select.filter-type')?.value).toBe('COMPANY');
    expect(el.querySelector<HTMLSelectElement>('select.filter-owner')?.value).toBe(SALES_ID);
    expect(el.querySelector<HTMLSelectElement>('select.sort')?.value).toBe('-createdAt');
    expect(el.querySelector('.tab-archived')?.getAttribute('aria-selected')).toBe('true');
  });

  it('ignores unexpected URL values instead of sending them', async () => {
    const req = await render('/customers?type=PARTNER&ownerUserId=42&sort=secret&page=x');

    expect(req.request.params.toString()).toBe('archived=false&page=0&size=25&sort=name');
  });

  it('searches after a short typing pause and cancels the previous call', async () => {
    await render('/customers?page=2', { result: page(ITEMS, 1, 2) });

    type('at');
    await sleep(100);
    http.expectNone((r) => r.url === CUSTOMERS_URL);
    type('atl');
    await sleep(350);
    await settle();
    // Une seule requete pour « atl », premiere page.
    const first = listRequest();
    expect(first.request.params.get('q')).toBe('atl');
    expect(first.request.params.get('page')).toBe('0');
    expect(url()).toBe('/customers?q=atl');

    type('atlas');
    await sleep(350);
    await settle();
    const second = listRequest();
    expect(first.cancelled).toBe(true);
    expect(second.request.params.get('q')).toBe('atlas');
    second.flush(page([ITEMS[0]]));
    await settle();
    expect(rows()).toHaveLength(1);

    // Recherche videe : liste complete, sans parametre q.
    type('');
    await sleep(350);
    await settle();
    const all = listRequest();
    expect(all.request.params.has('q')).toBe(false);
    expect(url()).toBe('/customers');
    all.flush(page(ITEMS));
  });

  it('filters by type and owner and switches to the archived tab, back to page 1', async () => {
    await render('/customers?q=at&page=3', { result: page(ITEMS, 2, 3) });

    select('select.filter-type', 'COMPANY');
    await settle();
    let req = listRequest();
    expect(req.request.params.get('type')).toBe('COMPANY');
    expect(req.request.params.get('page')).toBe('0');
    req.flush(page(ITEMS));
    await settle();

    // Responsables tires de l'annuaire de l'equipe.
    const owners = Array.from(el.querySelectorAll('select.filter-owner option')).map((o) =>
      o.textContent?.trim(),
    );
    expect(owners).toEqual([fr.crm.customers.list.allOwners, 'Zineb Manager', 'Ali Sales']);
    select('select.filter-owner', SALES_ID);
    await settle();
    req = listRequest();
    expect(req.request.params.get('ownerUserId')).toBe(SALES_ID);
    req.flush(page(ITEMS));
    await settle();

    el.querySelector<HTMLButtonElement>('.tab-archived')!.click();
    await settle();
    req = listRequest();
    expect(req.request.params.get('archived')).toBe('true');
    expect(url()).toBe(`/customers?q=at&type=COMPANY&ownerUserId=${SALES_ID}&archived=true`);
    req.flush(page([]));
    await settle();
    expect(el.querySelector('.empty')?.textContent?.trim()).toBe(fr.common.list.empty);
  });

  it('sorts by the newest or recently updated customers', async () => {
    await render();

    select('select.sort', '-updatedAt');
    await settle();
    const req = listRequest();
    expect(req.request.params.get('sort')).toBe('-updatedAt');
    expect(url()).toBe('/customers?sort=-updatedAt');
    req.flush(page(ITEMS));
  });

  it('paginates 25 rows per page with the total', async () => {
    await render('/customers', { result: { ...page(ITEMS, 0, 3), totalElements: 60 } });

    const pagination = el.querySelector('app-pagination')!;
    expect(pagination.querySelector('.page-number')?.textContent?.replace(/\s+/g, ' ').trim()).toBe(
      'Page 1 / 3',
    );
    expect(pagination.querySelector<HTMLButtonElement>('button.previous')?.disabled).toBe(true);
    pagination.querySelector<HTMLButtonElement>('button.next')!.click();
    await settle();

    const req = listRequest();
    expect(req.request.params.get('page')).toBe('1');
    expect(req.request.params.get('size')).toBe('25');
    expect(url()).toBe('/customers?page=2');
    req.flush(page(ITEMS, 1, 3));
  });

  it('opens the customer page on a row click', async () => {
    await render();

    rows()[1].querySelector<HTMLElement>('.city')!.click();
    await settle();

    expect(url()).toBe(`/customers/${C2}`);
  });

  it('shows the "New" button only with crm.write', async () => {
    await render();
    expect(el.querySelector('a.new')?.getAttribute('href')).toBe('/customers/new');
    expect(el.querySelector('a.new')?.textContent?.trim()).toBe(fr.crm.customers.list.new);
  });

  it('hides the "New" button without crm.write, the list staying readable', async () => {
    await render('/customers', { permissions: ['audit.read'] });

    expect(el.querySelector('a.new')).toBeNull();
    expect(rows()).toHaveLength(2);
  });

  it('shows a load error with a retry button', async () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        provideRouter([{ path: 'customers', component: CustomerList }]),
      ],
    });
    TestBed.inject(TranslateService).setTranslation('fr', fr);
    TestBed.inject(TranslateService).use('fr');
    http = TestBed.inject(HttpTestingController);
    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/customers');
    el = harness.routeNativeElement!;
    http.expectOne('/api/v1/team').flush([]);
    listRequest().flush({ detail: 'SQL' }, { status: 500, statusText: 'x' });
    await settle();

    expect(el.querySelector('.load-error span')?.textContent?.trim()).toBe(
      fr.common.list.loadError,
    );
    expect(el.textContent).not.toContain('SQL');
    el.querySelector<HTMLButtonElement>('.load-error button.retry')!.click();
    await settle();
    listRequest().flush(page(ITEMS));
    await settle();
    expect(rows()).toHaveLength(2);
  });

  it('is right-to-left in Arabic, with phones and emails left-to-right', async () => {
    await render('/customers', { lang: 'ar' });

    expect(document.documentElement.dir).toBe('rtl');
    expect(el.querySelector('h1')?.textContent?.trim()).toBe(ar.crm.customers.list.title);
    const atlas = rows()[0];
    expect(atlas.querySelector('.phone bdi')?.getAttribute('dir')).toBe('ltr');
    expect(atlas.querySelector('.email bdi')?.getAttribute('dir')).toBe('ltr');
    expect(cell(atlas, 'type')).toBe(ar.crm.customerType.COMPANY);
  });
});
