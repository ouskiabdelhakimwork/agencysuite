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
import { SupplierItem } from '../../core/api/suppliers-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import { SupplierList } from './supplier-list';

const SUPPLIERS_URL = '/api/v1/suppliers';
const ME_ID = '0190a1b2-0000-7000-8000-000000000001';
const S1 = '0190a1b2-0000-7000-8000-0000000000a1';
const S2 = '0190a1b2-0000-7000-8000-0000000000a2';

const ITEMS: SupplierItem[] = [
  {
    id: S1,
    type: 'RIAD',
    name: 'Riad Atlas Test',
    city: 'Marrakech',
    country: 'MA',
    defaultCurrency: 'EUR',
    phone: '+212524000000',
    email: 'reservation@riad.example.test',
    archived: false,
    productCount: 3,
  },
  {
    id: S2,
    type: 'TRANSPORT',
    name: 'Transports Test',
    city: null,
    country: 'FR',
    defaultCurrency: 'MAD',
    phone: null,
    email: null,
    archived: false,
    productCount: 0,
  },
];

function page(items: SupplierItem[], number = 0, totalPages = 1): PageResponse<SupplierItem> {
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

describe('SupplierList', () => {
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
    return http.expectOne((r) => r.url === SUPPLIERS_URL && r.method === 'GET');
  }

  async function render(
    url = '/suppliers',
    options: { permissions?: string[]; result?: PageResponse<SupplierItem>; lang?: string } = {},
  ): Promise<TestRequest> {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        provideRouter([
          { path: 'suppliers', component: SupplierList },
          { path: 'suppliers/new', component: Stub },
          { path: 'suppliers/:id', component: Stub },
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
    await harness.navigateByUrl(url);
    el = harness.routeNativeElement!;
    const req = listRequest();
    req.flush(options.result ?? page(ITEMS));
    await settle();
    return req;
  }

  function rows(): HTMLTableRowElement[] {
    return Array.from(el.querySelectorAll<HTMLTableRowElement>('table.suppliers tbody tr'));
  }

  function cell(row: HTMLElement, name: string): string | undefined {
    return row.querySelector(`.${name}`)?.textContent?.replace(/\s+/g, ' ').trim();
  }

  function select(selector: string, value: string): void {
    const element = el.querySelector<HTMLSelectElement>(selector)!;
    element.value = value;
    element.dispatchEvent(new Event('change'));
  }

  function type(box: string, text: string): void {
    const input = el.querySelector<HTMLInputElement>(`app-search-box.${box} input`)!;
    input.value = text;
    input.dispatchEvent(new Event('input'));
  }

  function url(): string {
    return TestBed.inject(Router).url;
  }

  it('shows the columns with translated type and country, isolated currency and phone', async () => {
    const req = await render();

    expect(req.request.params.toString()).toBe('archived=false&page=0&size=25&sort=name');
    const [riad, transport] = rows();
    expect(cell(riad, 'name')).toBe('Riad Atlas Test');
    expect(cell(riad, 'type')).toBe(fr.suppliers.type.RIAD);
    expect(cell(riad, 'city')).toBe('Marrakech');
    expect(cell(riad, 'country')).toBe('Maroc');
    expect(cell(riad, 'currency')).toBe('EUR');
    expect(riad.querySelector('.currency bdi')?.getAttribute('dir')).toBe('ltr');
    expect(cell(riad, 'phone')).toBe('+212524000000');
    expect(riad.querySelector('.phone bdi')?.getAttribute('dir')).toBe('ltr');
    expect(cell(riad, 'product-count')).toBe('3');
    expect(cell(transport, 'type')).toBe(fr.suppliers.type.TRANSPORT);
    expect(cell(transport, 'country')).toBe('France');
    expect(cell(transport, 'product-count')).toBe('0');
  });

  it('labels an unknown supplier type neutrally, never with the raw code', async () => {
    await render('/suppliers', { result: page([{ ...ITEMS[0], type: 'SPA' }]) });

    expect(cell(rows()[0], 'type')).toBe(fr.common.unknownValue);
    expect(el.textContent).not.toContain('SPA');
  });

  it('reads the list state from the URL (shared link or back navigation)', async () => {
    const req = await render(
      '/suppliers?q=atlas&type=RIAD&city=Marrakech&archived=true&page=2&sort=-updatedAt',
      { result: page(ITEMS, 1, 2) },
    );

    const params = req.request.params;
    expect(params.get('q')).toBe('atlas');
    expect(params.get('type')).toBe('RIAD');
    expect(params.get('city')).toBe('Marrakech');
    expect(params.get('archived')).toBe('true');
    expect(params.get('page')).toBe('1');
    expect(params.get('sort')).toBe('-updatedAt');
    expect(el.querySelector<HTMLInputElement>('app-search-box.search input')?.value).toBe('atlas');
    expect(el.querySelector<HTMLInputElement>('app-search-box.filter-city input')?.value).toBe(
      'Marrakech',
    );
    expect(el.querySelector<HTMLSelectElement>('select.filter-type')?.value).toBe('RIAD');
    expect(el.querySelector<HTMLSelectElement>('select.sort')?.value).toBe('-updatedAt');
    expect(el.querySelector('.tab-archived')?.getAttribute('aria-selected')).toBe('true');
  });

  it('ignores unexpected URL values instead of sending them', async () => {
    const req = await render(`/suppliers?type=SPA&sort=secret&page=x&city=${'x'.repeat(101)}`);

    expect(req.request.params.toString()).toBe('archived=false&page=0&size=25&sort=name');
  });

  it('searches after a short typing pause and cancels the previous call', async () => {
    await render('/suppliers?page=2', { result: page(ITEMS, 1, 2) });

    type('search', 'ri');
    await sleep(100);
    http.expectNone((r) => r.url === SUPPLIERS_URL);
    type('search', 'riad');
    await sleep(350);
    await settle();
    const first = listRequest();
    expect(first.request.params.get('q')).toBe('riad');
    expect(first.request.params.get('page')).toBe('0');
    expect(url()).toBe('/suppliers?q=riad');

    type('search', 'riad atlas');
    await sleep(350);
    await settle();
    const second = listRequest();
    expect(first.cancelled).toBe(true);
    expect(second.request.params.get('q')).toBe('riad atlas');
    second.flush(page([ITEMS[0]]));
    await settle();
    expect(rows()).toHaveLength(1);
  });

  it('filters by type and city and switches to the archived tab, back to page 1', async () => {
    await render('/suppliers?q=at&page=3', { result: page(ITEMS, 2, 3) });

    select('select.filter-type', 'RIAD');
    await settle();
    let req = listRequest();
    expect(req.request.params.get('type')).toBe('RIAD');
    expect(req.request.params.get('page')).toBe('0');
    req.flush(page(ITEMS));
    await settle();

    type('filter-city', ' Marrakech ');
    await sleep(350);
    await settle();
    req = listRequest();
    expect(req.request.params.get('city')).toBe('Marrakech');
    req.flush(page(ITEMS));
    await settle();

    el.querySelector<HTMLButtonElement>('.tab-archived')!.click();
    await settle();
    req = listRequest();
    expect(req.request.params.get('archived')).toBe('true');
    expect(url()).toBe('/suppliers?q=at&type=RIAD&city=Marrakech&archived=true');
    req.flush(page([]));
    await settle();
    expect(el.querySelector('.empty')?.textContent?.trim()).toBe(fr.common.list.empty);

    // Ville videe : plus de filtre.
    type('filter-city', '');
    await sleep(350);
    await settle();
    req = listRequest();
    expect(req.request.params.has('city')).toBe(false);
    expect(url()).toBe('/suppliers?q=at&type=RIAD&archived=true');
    req.flush(page([]));
  });

  it('sorts by the newest or recently updated suppliers', async () => {
    await render();

    select('select.sort', '-createdAt');
    await settle();
    const req = listRequest();
    expect(req.request.params.get('sort')).toBe('-createdAt');
    expect(url()).toBe('/suppliers?sort=-createdAt');
    req.flush(page(ITEMS));
  });

  it('paginates 25 rows per page', async () => {
    await render('/suppliers', { result: { ...page(ITEMS, 0, 3), totalElements: 60 } });

    el.querySelector<HTMLButtonElement>('app-pagination button.next')!.click();
    await settle();

    const req = listRequest();
    expect(req.request.params.get('page')).toBe('1');
    expect(req.request.params.get('size')).toBe('25');
    expect(url()).toBe('/suppliers?page=2');
    req.flush(page(ITEMS, 1, 3));
  });

  it('opens the supplier page on a row click', async () => {
    await render();

    rows()[1].querySelector<HTMLElement>('.type')!.click();
    await settle();

    expect(url()).toBe(`/suppliers/${S2}`);
  });

  it('shows the "New" button only with supplier.write', async () => {
    await render();
    expect(el.querySelector('a.new')?.getAttribute('href')).toBe('/suppliers/new');
    expect(el.querySelector('a.new')?.textContent?.trim()).toBe(fr.suppliers.list.new);
  });

  it('hides the "New" button without supplier.write, the list staying readable', async () => {
    // Comptable : crm.write n'ouvre pas l'ecriture fournisseurs.
    await render('/suppliers', { permissions: ['crm.write', 'audit.read'] });

    expect(el.querySelector('a.new')).toBeNull();
    expect(rows()).toHaveLength(2);
  });

  it('shows a load error with a retry button, without server details', async () => {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        provideRouter([{ path: 'suppliers', component: SupplierList }]),
      ],
    });
    TestBed.inject(TranslateService).setTranslation('fr', fr);
    TestBed.inject(TranslateService).use('fr');
    http = TestBed.inject(HttpTestingController);
    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl('/suppliers');
    el = harness.routeNativeElement!;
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

  it('is right-to-left in Arabic, with currencies and phones left-to-right', async () => {
    await render('/suppliers', { lang: 'ar' });

    expect(document.documentElement.dir).toBe('rtl');
    expect(el.querySelector('h1')?.textContent?.trim()).toBe(ar.suppliers.list.title);
    const riad = rows()[0];
    expect(riad.querySelector('.currency bdi')?.getAttribute('dir')).toBe('ltr');
    expect(riad.querySelector('.phone bdi')?.getAttribute('dir')).toBe('ltr');
    expect(cell(riad, 'type')).toBe(ar.suppliers.type.RIAD);
  });
});
