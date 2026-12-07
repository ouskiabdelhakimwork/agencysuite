import { CdkDrag, CdkDragDrop, CdkDropList } from '@angular/cdk/drag-drop';
import { provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { Component } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { By } from '@angular/platform-browser';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import ar from '../../../../public/i18n/ar.json';
import fr from '../../../../public/i18n/fr.json';
import { PageResponse } from '../../core/api/crm';
import {
  REQUEST_STATUSES,
  RequestItem,
  RequestResponse,
  RequestStatus,
} from '../../core/api/requests-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import { registerAppLocales } from '../../core/i18n/locale-data';
import { formatMoney } from '../../core/money/money';
import { SEARCH_DELAY_MS } from '../../core/ui/search-box';
import { RequestBoard } from './request-board';
import { RequestsPage } from './requests-page';

const BASE = '/api/v1/requests';
const ME_ID = '0190a1b2-0000-7000-8000-000000000001';
const SALES_ID = '0190a1b2-0000-7000-8000-000000000011';
const R1 = '0190a1b2-0000-7000-8000-0000000000a1';
const R2 = '0190a1b2-0000-7000-8000-0000000000a2';
const R3 = '0190a1b2-0000-7000-8000-0000000000a3';
const R4 = '0190a1b2-0000-7000-8000-0000000000a4';
const DAY = 24 * 60 * 60 * 1000;
const CONFLICT = { status: 409, statusText: 'Conflict' };
const BAD_REQUEST = { status: 400, statusText: 'Bad Request' };

const TEAM = [
  { id: ME_ID, fullName: 'Zineb Manager', status: 'ACTIVE' },
  { id: SALES_ID, fullName: 'Ali Sales', status: 'ACTIVE' },
];

function item(id: string, status: RequestStatus, extra: Partial<RequestItem> = {}): RequestItem {
  return {
    id,
    status,
    statusChangedAt: new Date(Date.now() - 3 * DAY).toISOString(),
    customer: {
      id: '0190a1b2-0000-7000-8000-0000000000c1',
      name: 'Atlas Pharma Test',
      type: 'COMPANY',
    },
    ownerUserId: ME_ID,
    channel: 'WHATSAPP',
    destination: 'Istanbul',
    departureDate: '2027-07-10',
    returnDate: '2027-07-17',
    datesNote: null,
    adults: 2,
    children: 1,
    budget: { amount: '25000.00', currency: 'MAD' },
    version: 3,
    createdAt: '2026-11-01T09:00:00Z',
    ...extra,
  };
}

/** Fiche renvoyee par POST /status. */
function response(i: RequestItem, extra: Partial<RequestResponse> = {}): RequestResponse {
  return {
    ...i,
    source: null,
    lostReason: null,
    lostComment: null,
    description: null,
    updatedAt: '2026-11-30T10:00:00Z',
    ...extra,
  };
}

function page(items: RequestItem[], total = items.length, number = 0): PageResponse<RequestItem> {
  return { items, page: number, size: 25, totalElements: total, totalPages: Math.ceil(total / 25) };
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

type Columns = Partial<Record<RequestStatus, RequestItem[]>>;

interface RenderOptions {
  readonly permissions?: string[];
  readonly columns?: Columns;
  /** Totaux du serveur, quand ils different du nombre de cartes renvoyees. */
  readonly totals?: Partial<Record<RequestStatus, number>>;
  /** Colonne dont le premier chargement echoue. */
  readonly failing?: RequestStatus;
  readonly lang?: string;
  readonly url?: string;
}

@Component({ template: '' })
class Stub {}

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

describe('RequestBoard', () => {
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

  /** Appels de colonnes en attente, par statut. */
  function columnRequests(): Map<string, TestRequest> {
    const requests = http.match((r) => r.url === BASE && r.method === 'GET');
    return new Map(requests.map((r) => [r.request.params.get('status') ?? '', r]));
  }

  /** Ecran Demandes en colonnes ; renvoie les 5 appels de colonnes (deja repondus). */
  async function render(options: RenderOptions = {}): Promise<Map<string, TestRequest>> {
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        provideRouter([
          { path: 'requests', component: RequestsPage },
          { path: 'requests/new', component: Stub },
          { path: 'requests/:id', component: Stub },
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
    await harness.navigateByUrl(options.url ?? '/requests');
    el = harness.routeNativeElement!;
    http.expectOne('/api/v1/team').flush(TEAM);
    await settle();
    const requests = columnRequests();
    expect([...requests.keys()]).toEqual([...REQUEST_STATUSES]);
    for (const [status, req] of requests) {
      if (status === options.failing) {
        req.flush(problem('internal'), { status: 500, statusText: 'Server Error' });
        continue;
      }
      const items = options.columns?.[status as RequestStatus] ?? [];
      req.flush(page(items, options.totals?.[status as RequestStatus] ?? items.length));
    }
    await settle();
    return requests;
  }

  function board(): RequestBoard {
    return harness.fixture.debugElement.query(By.directive(RequestBoard))
      .componentInstance as RequestBoard;
  }

  function column(status: string): HTMLElement {
    return el.querySelector<HTMLElement>(`.column[data-status="${status}"]`)!;
  }

  function cardIds(status: string): (string | null)[] {
    return Array.from(column(status).querySelectorAll('.card')).map((c) =>
      c.getAttribute('data-id'),
    );
  }

  function text(selector: string, root: ParentNode = el): string | undefined {
    return root.querySelector(selector)?.textContent?.replace(/\s+/g, ' ').trim();
  }

  function card(id: string): HTMLElement {
    return el.querySelector<HTMLElement>(`.card[data-id="${id}"]`)!;
  }

  /** Depot simule (evenement CdkDragDrop) de la carte `dragged` dans la colonne `target`. */
  function drop(dragged: RequestItem, target: RequestStatus): void {
    board().dropped({
      item: { data: dragged },
      container: { data: target },
      previousContainer: { data: dragged.status },
      previousIndex: 0,
      currentIndex: 0,
      isPointerOverContainer: true,
      distance: { x: 0, y: 0 },
      dropPoint: { x: 0, y: 0 },
      event: new MouseEvent('mouseup'),
    } as unknown as CdkDragDrop<RequestStatus, RequestStatus, RequestItem>);
  }

  function statusPost(id: string): TestRequest {
    return http.expectOne((r) => r.url === `${BASE}/${id}/status` && r.method === 'POST');
  }

  function shownItem(id: string): RequestItem | undefined {
    return board()
      .columns()
      .flatMap((c) => c.items)
      .find((i) => i.id === id);
  }

  async function submitLost(reason?: string, comment?: string): Promise<void> {
    if (reason) {
      el.querySelector<HTMLInputElement>(`input[data-reason="${reason}"]`)!.click();
    }
    if (comment !== undefined) {
      const area = el.querySelector<HTMLTextAreaElement>('app-lost-reason-dialog textarea')!;
      area.value = comment;
      area.dispatchEvent(new Event('input'));
    }
    el.querySelector<HTMLFormElement>('app-lost-reason-dialog form')!.dispatchEvent(
      new Event('submit'),
    );
    await settle();
  }

  describe('columns', () => {
    it('loads one page per status, most recently changed first', async () => {
      const requests = await render();

      expect([...requests.values()].map((r) => r.request.params.toString())).toEqual(
        REQUEST_STATUSES.map((s) => `status=${s}&page=0&size=25&sort=-statusChangedAt`),
      );
      expect(
        Array.from(el.querySelectorAll('.column h2')).map((h) => h.textContent?.trim()),
      ).toEqual(['Nouvelles', 'En chiffrage', 'Devis envoyé', 'Gagnées', 'Perdues']);
      expect(text('.column[data-status="WON"] .column-empty')).toBe('Aucune demande.');
    });

    it('shows the card: customer, destination, dates, people, budget, owner, channel and age', async () => {
      const withNote = item(R2, 'NEW', {
        departureDate: null,
        returnDate: null,
        datesNote: 'mi-juillet',
        budget: null,
        children: 0,
        ownerUserId: null,
        channel: 'EMAIL',
      });
      await render({ columns: { NEW: [item(R1, 'NEW'), withNote] } });

      expect(text('.column[data-status="NEW"] .column-count')).toBe('2');
      const first = card(R1);
      expect(text('.card-customer', first)).toBe('Atlas Pharma Test');
      expect(first.querySelector('.card-customer')?.getAttribute('href')).toBe(`/requests/${R1}`);
      expect(text('.card-destination', first)).toBe('Istanbul');
      expect(text('.card-dates', first)).toBe('10 juil. 2027 – 17 juil. 2027');
      expect(text('.card-people', first)).toBe('Personnes : 2 + 1');
      expect(first.querySelector('.card-people')?.getAttribute('title')).toBe(
        'Adultes : 2, enfants : 1',
      );
      const budget = first.querySelector('.card-budget')!;
      expect(budget.textContent?.trim()).toBe(
        formatMoney({ amount: '25000.00', currency: 'MAD' }, 'fr'),
      );
      expect(budget.getAttribute('dir')).toBe('ltr');
      expect(text('.owner-initials', first)).toBe('ZM');
      expect(first.querySelector('.owner-initials')?.getAttribute('title')).toBe('Zineb Manager');
      expect(text('.card-footer .sr-only', first)).toBe('Zineb Manager');
      expect(text('.card-channel', first)).toBe('WhatsApp');
      expect(text('.card-age', first)).toContain('3');

      const second = card(R2);
      expect(text('.card-dates', second)).toBe('mi-juillet');
      expect(text('.card-people', second)).toBe('Personnes : 2');
      expect(second.querySelector('.card-budget')).toBeNull();
      expect(second.querySelector('.owner-initials')).toBeNull();
      expect(text('.card-channel', second)).toBe('E-mail');
    });

    it('puts each card date in its own element, so only the break between the two dates is possible', async () => {
      const departureOnly = item(R2, 'NEW', { returnDate: null });
      const withNote = item(R3, 'NEW', {
        departureDate: null,
        returnDate: null,
        datesNote: 'mi-juillet',
      });
      await render({ columns: { NEW: [item(R1, 'NEW'), departureOnly, withNote] } });

      const parts = (id: string) =>
        [...card(id).querySelectorAll('.card-dates .date')].map((d) =>
          d.textContent?.replace(/\s+/g, ' ').trim(),
        );
      // Le tiret reste collé à la première date ; la coupure possible est l'espace entre les deux.
      expect(parts(R1)).toEqual(['10 juil. 2027 –', '17 juil. 2027']);
      expect(text('.card-dates', card(R1))).toBe('10 juil. 2027 – 17 juil. 2027');
      expect(parts(R2)).toEqual(['10 juil. 2027']);
      // La note de dates est du texte libre : pas de .date, elle passe à la ligne normalement.
      expect(parts(R3)).toEqual([]);
      expect(text('.card-dates', card(R3))).toBe('mi-juillet');
    });

    it('loads the next page of a column on "Show more", then hides the button', async () => {
      await render({ columns: { NEW: [item(R1, 'NEW')] }, totals: { NEW: 2 } });

      expect(cardIds('NEW')).toEqual([R1]);
      expect(column('QUOTING').querySelector('.more')).toBeNull();
      column('NEW').querySelector<HTMLButtonElement>('.more')!.click();
      const next = http.expectOne((r) => r.url === BASE && r.params.get('page') === '1');
      expect(next.request.params.get('status')).toBe('NEW');
      expect(next.request.params.get('size')).toBe('25');
      next.flush(page([item(R2, 'NEW')], 2, 1));
      await settle();

      expect(cardIds('NEW')).toEqual([R1, R2]);
      expect(column('NEW').querySelector('.more')).toBeNull();
    });

    it('shows an error in a column and reloads it on "Retry"', async () => {
      await render({ failing: 'WON' });

      expect(text('.column[data-status="WON"] .column-error span')).toBe(fr.common.list.loadError);
      expect(text('.column[data-status="NEW"] .column-empty')).toBe('Aucune demande.');
      column('WON').querySelector<HTMLButtonElement>('.retry')!.click();
      http
        .expectOne((r) => r.url === BASE && r.params.get('status') === 'WON')
        .flush(page([item(R4, 'WON')]));
      await settle();
      expect(cardIds('WON')).toEqual([R4]);
      expect(column('WON').querySelector('.column-error')).toBeNull();
    });
  });

  describe('filters', () => {
    function everyColumn(requests: Map<string, TestRequest>, name: string, value: string) {
      expect(requests.size).toBe(5);
      expect([...requests.values()].map((r) => r.request.params.get(name))).toEqual(
        Array(5).fill(value),
      );
      requests.forEach((r) => r.flush(page([])));
    }

    it('puts the search, "My requests" and the channel in the URL and reloads every column', async () => {
      await render();
      const router = TestBed.inject(Router);

      const search = el.querySelector<HTMLInputElement>('.search-input')!;
      search.value = 'istanbul';
      search.dispatchEvent(new Event('input'));
      await sleep(SEARCH_DELAY_MS + 50);
      await settle();
      expect(router.url).toBe('/requests?q=istanbul');
      everyColumn(columnRequests(), 'q', 'istanbul');
      await settle();

      el.querySelector<HTMLInputElement>('.filter-mine')!.click();
      await settle();
      expect(router.url).toBe(`/requests?q=istanbul&ownerUserId=${ME_ID}`);
      everyColumn(columnRequests(), 'ownerUserId', ME_ID);
      await settle();
      expect(el.querySelector<HTMLInputElement>('.filter-mine')!.checked).toBe(true);
      expect(el.querySelector<HTMLSelectElement>('.filter-owner')!.value).toBe(ME_ID);

      const channel = el.querySelector<HTMLSelectElement>('.filter-channel')!;
      channel.value = 'EMAIL';
      channel.dispatchEvent(new Event('change'));
      await settle();
      expect(router.url).toBe(`/requests?q=istanbul&ownerUserId=${ME_ID}&channel=EMAIL`);
      everyColumn(columnRequests(), 'channel', 'EMAIL');
      await settle();
    });

    it('reads the filters from the URL', async () => {
      const requests = await render({
        url: `/requests?ownerUserId=${SALES_ID}&channel=PHONE&q=fes`,
      });

      expect(requests.get('NEW')!.request.params.toString()).toBe(
        `status=NEW&ownerUserId=${SALES_ID}&channel=PHONE&q=fes&page=0&size=25&sort=-statusChangedAt`,
      );
      expect(el.querySelector<HTMLSelectElement>('.filter-owner')!.value).toBe(SALES_ID);
      expect(el.querySelector<HTMLSelectElement>('.filter-channel')!.value).toBe('PHONE');
      expect(el.querySelector<HTMLInputElement>('.filter-mine')!.checked).toBe(false);
    });
  });

  describe('drag and drop', () => {
    it('only lets a card enter the columns allowed from its status, and highlights them', async () => {
      const newOne = item(R1, 'NEW');
      await render({ columns: { NEW: [newOne] } });
      const accepts = (status: RequestStatus) =>
        board().enterPredicate(
          { data: newOne } as CdkDrag<RequestItem>,
          { data: status } as CdkDropList<RequestStatus>,
        );
      expect(REQUEST_STATUSES.filter(accepts)).toEqual(['QUOTING', 'LOST']);

      const drag = harness.fixture.debugElement.query(By.directive(CdkDrag)).injector.get(CdkDrag);
      drag.started.emit({ source: drag } as never);
      await settle();
      const marked = (cls: string) =>
        Array.from(el.querySelectorAll(`.column.${cls}`)).map((c) => c.getAttribute('data-status'));
      expect(marked('drop-allowed')).toEqual(['QUOTING', 'LOST']);
      expect(marked('drop-refused')).toEqual(['QUOTE_SENT', 'WON']);

      drag.ended.emit({ source: drag } as never);
      await settle();
      expect(marked('drop-allowed')).toEqual([]);
    });

    it('ignores a drop on a column that is not allowed, or on its own column', async () => {
      const newOne = item(R1, 'NEW');
      await render({ columns: { NEW: [newOne] } });

      drop(newOne, 'WON');
      drop(newOne, 'QUOTE_SENT');
      drop(newOne, 'NEW');
      await settle();

      expect(cardIds('NEW')).toEqual([R1]);
      expect(cardIds('WON')).toEqual([]);
      http.expectNone((r) => r.method === 'POST');
    });

    it('moves the card at once, sends the version, then keeps the fresh card', async () => {
      const newOne = item(R1, 'NEW');
      await render({
        columns: { NEW: [newOne, item(R2, 'NEW')], QUOTING: [item(R3, 'QUOTING')] },
      });

      drop(newOne, 'QUOTING');
      await settle();
      // Affichage immediat : la carte est deja dans sa nouvelle colonne, avant la reponse.
      expect(cardIds('NEW')).toEqual([R2]);
      expect(cardIds('QUOTING')).toEqual([R1, R3]);
      expect(text('.column[data-status="NEW"] .column-count')).toBe('1');
      expect(text('.column[data-status="QUOTING"] .column-count')).toBe('2');
      expect(card(R1).classList).toContain('cdk-drag-disabled');

      const req = statusPost(R1);
      expect(req.request.body).toEqual({ version: 3, status: 'QUOTING' });
      req.flush(response({ ...newOne, status: 'QUOTING', version: 4 }));
      await settle();

      expect(shownItem(R1)?.version).toBe(4);
      expect(card(R1).classList).not.toContain('cdk-drag-disabled');
      expect(text('p[role="status"][aria-live="polite"]')).toBe(
        'Demande de Atlas Pharma Test déplacée vers « En chiffrage ».',
      );
    });

    it('asks the reason when dropped in Lost; "Cancel" puts the card back at its place', async () => {
      const second = item(R2, 'NEW');
      await render({ columns: { NEW: [item(R1, 'NEW'), second, item(R3, 'NEW')] } });

      drop(second, 'LOST');
      await settle();
      expect(cardIds('LOST')).toEqual([R2]);
      expect(text('app-lost-reason-dialog h2')).toBe('Demande perdue');
      expect(text('app-lost-reason-dialog .subject')).toBe('Atlas Pharma Test');
      expect(
        Array.from(el.querySelectorAll('app-lost-reason-dialog input[type="radio"]')).map((r) =>
          r.getAttribute('data-reason'),
        ),
      ).toEqual([
        'PRICE',
        'COMPETITOR',
        'DATES_UNAVAILABLE',
        'PROJECT_CANCELLED',
        'NO_RESPONSE',
        'OTHER',
      ]);

      // Raison obligatoire : rien n'est envoye sans elle.
      await submitLost();
      expect(text('app-lost-reason-dialog fieldset .field-error')).toBe(fr.common.form.required);
      http.expectNone((r) => r.method === 'POST');

      el.querySelector<HTMLButtonElement>('app-lost-reason-dialog .cancel')!.click();
      await settle();
      expect(el.querySelector('app-lost-reason-dialog')).toBeNull();
      expect(cardIds('NEW')).toEqual([R1, R2, R3]);
      expect(cardIds('LOST')).toEqual([]);
      expect(text('.column[data-status="NEW"] .column-count')).toBe('3');
    });

    it('sends the reason and the trimmed comment of a loss', async () => {
      const newOne = item(R1, 'NEW');
      await render({ columns: { NEW: [newOne] } });

      drop(newOne, 'LOST');
      await settle();
      await submitLost('PRICE', '  Budget trop juste  ');

      const req = statusPost(R1);
      expect(req.request.body).toEqual({
        version: 3,
        status: 'LOST',
        lostReason: 'PRICE',
        lostComment: 'Budget trop juste',
      });
      req.flush(response({ ...newOne, status: 'LOST', version: 4 }, { lostReason: 'PRICE' }));
      await settle();
      expect(el.querySelector('app-lost-reason-dialog')).toBeNull();
      expect(cardIds('LOST')).toEqual([R1]);
    });

    it('keeps the loss dialog open with the server error under the reason', async () => {
      const newOne = item(R1, 'NEW');
      await render({ columns: { NEW: [newOne] } });

      drop(newOne, 'LOST');
      await settle();
      await submitLost('OTHER');
      statusPost(R1).flush(
        problem('validation-failed', {
          errors: [{ field: 'lostReasonGivenWhenLost', code: 'INVALID' }],
        }),
        BAD_REQUEST,
      );
      await settle();

      expect(el.querySelector('app-lost-reason-dialog')).not.toBeNull();
      expect(text('app-lost-reason-dialog fieldset .field-error')).toBe(
        fr.common.validation.INVALID,
      );
      expect(el.querySelector('app-lost-reason-dialog .form-error')).toBeNull();
      expect(cardIds('LOST')).toEqual([R1]);

      el.querySelector<HTMLButtonElement>('app-lost-reason-dialog .cancel')!.click();
      await settle();
      expect(cardIds('NEW')).toEqual([R1]);
    });

    it('asks a confirmation before Won (final state); "Cancel" puts the card back', async () => {
      const sent = item(R1, 'QUOTE_SENT');
      await render({ columns: { QUOTE_SENT: [sent] } });

      drop(sent, 'WON');
      await settle();
      expect(cardIds('WON')).toEqual([R1]);
      expect(text('app-confirm-dialog .title')).toBe(fr.crm.requests.won.title);
      expect(text('app-confirm-dialog .message')).toBe(fr.crm.requests.won.message);
      // Action positive : bouton primaire, pas le style de danger de l'archivage.
      const confirm = el.querySelector('app-confirm-dialog button.confirm')!;
      expect(confirm.classList).toContain('primary');
      expect(confirm.classList).not.toContain('danger');
      el.querySelector<HTMLButtonElement>('app-confirm-dialog .cancel')!.click();
      await settle();
      expect(cardIds('QUOTE_SENT')).toEqual([R1]);
      expect(cardIds('WON')).toEqual([]);
      http.expectNone((r) => r.method === 'POST');

      drop(sent, 'WON');
      await settle();
      el.querySelector<HTMLButtonElement>('app-confirm-dialog .confirm')!.click();
      await settle();
      const req = statusPost(R1);
      expect(req.request.body).toEqual({ version: 3, status: 'WON' });
      req.flush(response({ ...sent, status: 'WON', version: 4 }));
      await settle();
      expect(cardIds('WON')).toEqual([R1]);
      expect(card(R1).querySelector('.menu-toggle')).toBeNull();
    });

    it('puts the card back with the translated message and reloads the columns on a refused transition', async () => {
      const newOne = item(R1, 'NEW');
      await render({ columns: { NEW: [newOne, item(R2, 'NEW')] } });

      drop(newOne, 'QUOTING');
      await settle();
      statusPost(R1).flush(
        problem('invalid-status-transition', { from: 'QUOTE_SENT', to: 'QUOTING' }),
        CONFLICT,
      );
      await settle();

      expect(cardIds('NEW')).toEqual([R1, R2]);
      expect(cardIds('QUOTING')).toEqual([]);
      expect(text('app-notice .notice-text')).toBe(
        'La demande ne peut pas passer de « Devis envoyé » à « En chiffrage » : elle a changé entre-temps.',
      );
      // Colonnes de depart et d'arrivee, et celle du statut reel.
      const reloads = columnRequests();
      expect([...reloads.keys()]).toEqual(['NEW', 'QUOTING', 'QUOTE_SENT']);
      reloads.get('NEW')!.flush(page([item(R2, 'NEW')]));
      reloads.get('QUOTING')!.flush(page([]));
      reloads.get('QUOTE_SENT')!.flush(page([item(R1, 'QUOTE_SENT', { version: 5 })]));
      await settle();
      expect(cardIds('NEW')).toEqual([R2]);
      expect(cardIds('QUOTE_SENT')).toEqual([R1]);
    });

    it('puts the card back and reloads both columns on a stale version', async () => {
      const newOne = item(R1, 'NEW');
      await render({ columns: { NEW: [newOne] } });

      drop(newOne, 'LOST');
      await settle();
      await submitLost('PRICE');
      statusPost(R1).flush(problem('stale-version'), CONFLICT);
      await settle();

      expect(el.querySelector('app-lost-reason-dialog')).toBeNull();
      expect(cardIds('NEW')).toEqual([R1]);
      expect(cardIds('LOST')).toEqual([]);
      expect(text('app-notice .notice-text')).toBe(fr.crm.requests.errors.stale);
      const reloads = columnRequests();
      expect([...reloads.keys()]).toEqual(['NEW', 'LOST']);
      reloads.forEach((r) => r.flush(page([])));
      await settle();
    });

    it('shows the server detail for any other error, card back in place, without reloading', async () => {
      const newOne = item(R1, 'NEW');
      await render({ columns: { NEW: [newOne] } });

      drop(newOne, 'QUOTING');
      await settle();
      statusPost(R1).flush(problem('permission-denied'), { status: 403, statusText: 'Forbidden' });
      await settle();

      expect(cardIds('NEW')).toEqual([R1]);
      expect(text('app-notice .notice-text')).toBe('Détail du serveur');
      expect(columnRequests().size).toBe(0);
    });

    it('makes nothing draggable nor movable without crm.write', async () => {
      const newOne = item(R1, 'NEW');
      await render({ permissions: [], columns: { NEW: [newOne] } });

      expect(card(R1).classList).toContain('cdk-drag-disabled');
      expect(
        harness.fixture.debugElement
          .queryAll(By.directive(CdkDrag))
          .map((d) => d.injector.get(CdkDrag).disabled),
      ).toEqual([true]);
      expect(el.querySelector('.menu-toggle')).toBeNull();
      expect(el.querySelector('a.new')).toBeNull();

      board().move(newOne, 'QUOTING');
      drop(newOne, 'QUOTING');
      await settle();
      expect(cardIds('NEW')).toEqual([R1]);
      http.expectNone((r) => r.method === 'POST');
    });
  });

  describe('keyboard menu', () => {
    it('offers only the allowed transitions, moves with the arrows and closes on Escape', async () => {
      await render({ columns: { NEW: [item(R1, 'NEW')], WON: [item(R4, 'WON')] } });

      // Gagnee : etat final, pas de menu.
      expect(card(R4).querySelector('.menu-toggle')).toBeNull();

      const toggle = card(R1).querySelector<HTMLButtonElement>('.menu-toggle')!;
      expect(toggle.textContent?.trim()).toBe('Changer le statut');
      expect(toggle.getAttribute('aria-expanded')).toBe('false');
      toggle.click();
      await settle();
      expect(toggle.getAttribute('aria-expanded')).toBe('true');
      const items = Array.from(card(R1).querySelectorAll<HTMLButtonElement>('[role="menuitem"]'));
      expect(items.map((b) => b.textContent?.trim())).toEqual([
        'Passer en chiffrage',
        'Marquer perdue',
      ]);
      expect(document.activeElement).toBe(items[0]);

      const menu = card(R1).querySelector('[role="menu"]')!;
      const key = (k: string) =>
        menu.dispatchEvent(new KeyboardEvent('keydown', { key: k, bubbles: true }));
      key('ArrowDown');
      expect(document.activeElement).toBe(items[1]);
      key('ArrowDown');
      expect(document.activeElement).toBe(items[0]);
      key('ArrowUp');
      expect(document.activeElement).toBe(items[1]);
      key('Escape');
      await settle();
      expect(card(R1).querySelector('[role="menu"]')).toBeNull();
      expect(document.activeElement).toBe(card(R1).querySelector('.menu-toggle'));
    });

    it('closes the menu on a click outside', async () => {
      await render({ columns: { NEW: [item(R1, 'NEW')] } });

      card(R1).querySelector<HTMLButtonElement>('.menu-toggle')!.click();
      await settle();
      expect(card(R1).querySelector('[role="menu"]')).not.toBeNull();
      el.querySelector<HTMLElement>('h1')!.click();
      await settle();
      expect(card(R1).querySelector('[role="menu"]')).toBeNull();
    });

    it('moves the card from the menu, with the same dialogs, and the focus follows it', async () => {
      const newOne = item(R1, 'NEW');
      await render({ columns: { NEW: [newOne] } });

      card(R1).querySelector<HTMLButtonElement>('.menu-toggle')!.click();
      await settle();
      card(R1).querySelector<HTMLButtonElement>('[data-target="LOST"]')!.click();
      await settle();
      expect(el.querySelector('app-lost-reason-dialog')).not.toBeNull();
      el.querySelector<HTMLButtonElement>('app-lost-reason-dialog .cancel')!.click();
      await settle();
      expect(cardIds('NEW')).toEqual([R1]);

      card(R1).querySelector<HTMLButtonElement>('.menu-toggle')!.click();
      await settle();
      card(R1).querySelector<HTMLButtonElement>('[data-target="QUOTING"]')!.click();
      await settle();
      expect(cardIds('QUOTING')).toEqual([R1]);
      statusPost(R1).flush(response({ ...newOne, status: 'QUOTING', version: 4 }));
      await settle();
      expect(document.activeElement).toBe(card(R1).querySelector('.menu-toggle'));
    });
  });

  it('opens the request when a card is clicked', async () => {
    await render({ columns: { QUOTING: [item(R3, 'QUOTING')] } });

    card(R3).querySelector<HTMLElement>('.card-destination')!.click();
    await settle();
    expect(TestBed.inject(Router).url).toBe(`/requests/${R3}`);
  });

  it('lays the columns out right to left in Arabic, amounts left to right', async () => {
    await render({ lang: 'ar', columns: { NEW: [item(R1, 'NEW')] } });

    expect(el.querySelector('.board')?.getAttribute('dir')).toBe('rtl');
    expect(text('.column[data-status="NEW"] h2')).toBe(ar.crm.requests.board.columns.NEW);
    const budget = card(R1).querySelector('.card-budget')!;
    expect(budget.tagName).toBe('BDI');
    expect(budget.getAttribute('dir')).toBe('ltr');
    expect(budget.textContent).not.toMatch(/[٠-٩]/);
  });
});
