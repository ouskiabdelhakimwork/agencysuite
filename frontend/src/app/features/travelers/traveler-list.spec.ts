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
import { TravelerItem } from '../../core/api/travelers-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import { TravelerList } from './traveler-list';

const TRAVELERS_URL = '/api/v1/travelers';
const ME_ID = '0190a1b2-0000-7000-8000-000000000001';
const T1 = '0190a1b2-0000-7000-8000-0000000000e1';
const T2 = '0190a1b2-0000-7000-8000-0000000000e2';

const ITEMS: TravelerItem[] = [
  {
    id: T1,
    lastName: 'Bennani',
    firstName: 'Yasmine',
    lastNameAr: 'بناني',
    firstNameAr: 'ياسمين',
    nationality: 'MA',
    email: 'yasmine@example.test',
    phone: '+212600000002',
    archived: false,
  },
  {
    id: T2,
    lastName: 'Martin',
    firstName: 'Claire',
    lastNameAr: null,
    firstNameAr: null,
    nationality: 'FR',
    email: null,
    phone: null,
    archived: false,
  },
];

function page(items: TravelerItem[], number = 0, totalPages = 1): PageResponse<TravelerItem> {
  return { items, page: number, size: 25, totalElements: items.length, totalPages };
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

describe('TravelerList', () => {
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
    return http.expectOne((r) => r.url === TRAVELERS_URL && r.method === 'GET');
  }

  async function render(
    url = '/travelers',
    options: { permissions?: string[]; lang?: string } = {},
  ): Promise<TestRequest> {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        provideRouter([
          { path: 'travelers', component: TravelerList },
          { path: 'travelers/:id', component: Stub },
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
    const req = listRequest();
    req.flush(page(ITEMS));
    await settle();
    return req;
  }

  function rows(): HTMLTableRowElement[] {
    return Array.from(el.querySelectorAll<HTMLTableRowElement>('table.travelers tbody tr'));
  }

  function cell(row: HTMLElement, name: string): string | undefined {
    return row.querySelector(`.${name}`)?.textContent?.replace(/\s+/g, ' ').trim();
  }

  function url(): string {
    return TestBed.inject(Router).url;
  }

  it('shows the columns, the Arabic name right-to-left and the nationality name', async () => {
    const req = await render();

    expect(req.request.params.toString()).toBe('archived=false&page=0&size=25&sort=name');
    const [yasmine, claire] = rows();
    expect(cell(yasmine, 'last-name')).toBe('Bennani');
    expect(cell(yasmine, 'first-name')).toBe('Yasmine');
    const arabic = yasmine.querySelector('.name-ar bdi')!;
    expect(arabic.getAttribute('dir')).toBe('rtl');
    expect(arabic.getAttribute('lang')).toBe('ar');
    expect(arabic.textContent?.trim()).toBe('بناني ياسمين');
    expect(cell(yasmine, 'nationality')).toBe('Maroc');
    expect(yasmine.querySelector('.phone bdi')?.getAttribute('dir')).toBe('ltr');
    expect(cell(yasmine, 'phone')).toBe('+212600000002');
    expect(cell(claire, 'nationality')).toBe('France');
    expect(el.querySelector('a.new')?.getAttribute('href')).toBe('/travelers/new');
  });

  it('searches after a short pause, keeps the state in the URL and cancels the previous call', async () => {
    await render();

    const input = el.querySelector<HTMLInputElement>('app-search-box input')!;
    input.value = 'benn';
    input.dispatchEvent(new Event('input'));
    await sleep(350);
    await settle();
    const first = listRequest();
    expect(first.request.params.get('q')).toBe('benn');
    expect(url()).toBe('/travelers?q=benn');

    el.querySelector<HTMLButtonElement>('.tab-archived')!.click();
    await settle();
    const second = listRequest();
    expect(first.cancelled).toBe(true);
    expect(second.request.params.get('archived')).toBe('true');
    expect(url()).toBe('/travelers?q=benn&archived=true');
    second.flush(page([]));
    await settle();
    expect(el.querySelector('.empty')?.textContent?.trim()).toBe(fr.common.list.empty);
  });

  it('reads the state from the URL and sorts', async () => {
    const req = await render('/travelers?q=martin&archived=true&page=2&sort=-createdAt');
    expect(req.request.params.get('q')).toBe('martin');
    expect(req.request.params.get('page')).toBe('1');
    expect(el.querySelector<HTMLSelectElement>('select.sort')?.value).toBe('-createdAt');

    const sort = el.querySelector<HTMLSelectElement>('select.sort')!;
    sort.value = '-updatedAt';
    sort.dispatchEvent(new Event('change'));
    await settle();
    const sorted = listRequest();
    expect(sorted.request.params.get('sort')).toBe('-updatedAt');
    expect(sorted.request.params.get('page')).toBe('0');
    sorted.flush(page(ITEMS));
  });

  it('opens the traveler page on a row click', async () => {
    await render();

    rows()[1].querySelector<HTMLElement>('.nationality')!.click();
    await settle();

    expect(url()).toBe(`/travelers/${T2}`);
  });

  it('hides the "New" button without crm.write', async () => {
    await render('/travelers', { permissions: [] });

    expect(el.querySelector('a.new')).toBeNull();
    expect(rows()).toHaveLength(2);
  });

  it('keeps phones left-to-right in Arabic', async () => {
    await render('/travelers', { lang: 'ar' });

    expect(document.documentElement.dir).toBe('rtl');
    expect(el.querySelector('h1')?.textContent?.trim()).toBe(ar.crm.travelers.list.title);
    expect(rows()[0].querySelector('.phone bdi')?.getAttribute('dir')).toBe('ltr');
    expect(cell(rows()[0], 'nationality')).toBe('المغرب');
  });
});
