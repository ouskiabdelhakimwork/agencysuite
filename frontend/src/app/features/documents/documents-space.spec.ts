import { HttpEventType, provideHttpClient } from '@angular/common/http';
import {
  HttpTestingController,
  TestRequest,
  provideHttpClientTesting,
} from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import ar from '../../../../public/i18n/ar.json';
import en from '../../../../public/i18n/en.json';
import fr from '../../../../public/i18n/fr.json';
import {
  FILE_STATUSES,
  FileResponse,
  FolderResponse,
  SYSTEM_FOLDER_KEYS,
  UsageResponse,
  WorkspaceType,
} from '../../core/api/files-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import { registerAppLocales } from '../../core/i18n/locale-data';
import { REVOKE_DELAY_MS } from './save-blob';
import { DocumentsSpace } from './documents-space';

const BASE = '/api/v1/files';
const MIB = 1024 * 1024;
const CUSTOMER = '0190a1b2-0000-7000-8000-0000000000c1';
const ME = '0190a1b2-0000-7000-8000-000000000001';
const COLLEAGUE = '0190a1b2-0000-7000-8000-000000000002';
const GONE = '0190a1b2-0000-7000-8000-000000000003';
const F_IDENTITY = '0190a1b2-0000-7000-8000-0000000000f1';
const F_CONTRACTS = '0190a1b2-0000-7000-8000-0000000000f2';
const F_INVOICES = '0190a1b2-0000-7000-8000-0000000000f3';
const F_MISC = '0190a1b2-0000-7000-8000-0000000000f4';
const F_ARABIC = '0190a1b2-0000-7000-8000-0000000000f5';
const F_SEMINAR = '0190a1b2-0000-7000-8000-0000000000f6';
const F_PHOTOS = '0190a1b2-0000-7000-8000-0000000000f7';
const NOT_THERE = '0190a1b2-0000-7000-8000-0000000000ff';

const TEAM = [
  { id: ME, fullName: 'Zineb Manager', status: 'ACTIVE' },
  { id: COLLEAGUE, fullName: 'Ali Sales', status: 'ACTIVE' },
];

function folder(id: string, name: string, over: Partial<FolderResponse> = {}): FolderResponse {
  return { id, parentId: null, name, systemKey: null, sensitive: false, version: 0, ...over };
}

const FOLDERS: FolderResponse[] = [
  folder(F_IDENTITY, 'IDENTITY', { systemKey: 'IDENTITY', sensitive: true }),
  folder(F_CONTRACTS, 'CONTRACTS', { systemKey: 'CONTRACTS' }),
  folder(F_INVOICES, 'INVOICES', { systemKey: 'INVOICES' }),
  folder(F_MISC, 'MISC', { systemKey: 'MISC' }),
  folder(F_ARABIC, 'مستندات الرحلة'),
  folder(F_SEMINAR, 'Séminaire 2026', { parentId: F_MISC }),
  folder(F_PHOTOS, 'Photos', { parentId: F_SEMINAR }),
];

let counter = 0;
function file(name: string, over: Partial<FileResponse> = {}): FileResponse {
  counter++;
  return {
    id: `0190a1b2-0000-7000-8000-${String(counter).padStart(12, '0')}`,
    folderId: F_CONTRACTS,
    name,
    contentType: 'application/pdf',
    size: 1.5 * MIB,
    status: 'CLEAN',
    scanSignature: null,
    scannedAt: null,
    sensitive: false,
    sha256: null,
    createdAt: '2026-12-13T10:30:00Z',
    createdBy: ME,
    version: 0,
    deletedAt: null,
    deletedBy: null,
    ...over,
  };
}

const USAGE: UsageResponse = { usedBytes: 10 * MIB, quotaBytes: 100 * MIB, maxFileBytes: 25 * MIB };

function page(items: FileResponse[], over: object = {}) {
  return {
    items,
    page: 0,
    size: 25,
    totalElements: items.length,
    totalPages: items.length === 0 ? 0 : 1,
    ...over,
  };
}

function problem(status: number, code: string, extra: Record<string, unknown> = {}) {
  return { type: `urn:agencysuite:problem:${code}`, title: 'x', status, ...extra };
}

/** Sans isolats bidirectionnels (U+2068 et U+2069) : pour comparer le texte d'une annonce. */
function plain(text: string | null | undefined): string {
  return (text ?? '').replace(/[⁨⁩]/g, '').replace(/\s+/g, ' ').trim();
}

describe('DocumentsSpace', () => {
  let http: HttpTestingController;
  let fixture: ComponentFixture<DocumentsSpace>;
  let el: HTMLElement;
  let permissions: ReturnType<typeof signal<string[]>>;
  let logged: string[];

  beforeEach(() => {
    registerAppLocales();
    permissions = signal<string[]>([]);
    logged = [];
    for (const level of ['error', 'warn', 'log', 'info', 'debug'] as const) {
      vi.spyOn(console, level).mockImplementation((...args: unknown[]) => {
        logged.push(args.map(String).join(' '));
      });
    }
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        {
          provide: CurrentUserService,
          useValue: {
            profile: signal({ id: ME, fullName: 'Zineb Manager' }),
            has: (permission: string) => permissions().includes(permission),
          },
        },
      ],
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.setTranslation('ar', ar);
    translate.setTranslation('en', en);
    translate.use('fr');
    TestBed.inject(LanguageService).use('fr');
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    vi.useRealTimers();
    vi.restoreAllMocks();
    // Un test en arabe ne doit pas laisser la page en miroir au suivant
    document.documentElement.lang = 'fr';
    document.documentElement.dir = 'ltr';
    try {
      http.verify();
    } finally {
      // Meme si une requete est restee ouverte, le test suivant repart d'un TestBed propre
      TestBed.resetTestingModule();
    }
  });

  /**
   * Laisse l'ecran finir ce qu'il a entrepris. Horloge simulee : whenStable() attendrait un minuteur de
   * l'ordonnanceur qui ne part jamais tant que l'horloge est figee ; on la fait avancer de zero.
   */
  const settle = async () => {
    if (vi.isFakeTimers()) {
      await vi.advanceTimersByTimeAsync(0);
    } else {
      await fixture.whenStable();
    }
    fixture.detectChanges();
  };

  /** Attend qu'une condition devienne vraie, l'ecran etant rafraichi a chaque essai. */
  const eventually = (assertion: () => void) =>
    vi.waitFor(() => {
      fixture.detectChanges();
      assertion();
    });

  interface Options {
    readonly type?: WorkspaceType;
    readonly id?: string | null;
    readonly archived?: boolean;
    readonly url?: string;
    readonly folders?: FolderResponse[];
    readonly foldersError?: number;
    readonly usage?: UsageResponse | null;
    readonly permissions?: string[];
  }

  /** Ouvre l'espace et repond a ses trois appels (equipe, dossiers, espace utilise). */
  async function open(options: Options = {}): Promise<void> {
    const type = options.type ?? 'customer';
    const id = type === 'internal' ? null : (options.id ?? CUSTOMER);
    permissions.set(options.permissions ?? []);
    await TestBed.inject(Router).navigateByUrl(options.url ?? '/');
    fixture = TestBed.createComponent(DocumentsSpace);
    fixture.componentRef.setInput('type', type);
    fixture.componentRef.setInput('workspaceId', id);
    fixture.componentRef.setInput('archived', options.archived ?? false);
    el = fixture.nativeElement as HTMLElement;
    fixture.detectChanges();

    // L'annuaire de l'equipe est charge une seule fois par TestBed : pas d'appel a la reouverture
    http.match('/api/v1/team').forEach((request) => request.flush(TEAM));
    const foldersUrl =
      type === 'internal'
        ? `${BASE}/workspaces/internal/folders`
        : `${BASE}/workspaces/${type}/${id}/folders`;
    const folders = http.expectOne(foldersUrl);
    if (options.foldersError) {
      folders.flush(problem(options.foldersError, 'not-found'), {
        status: options.foldersError,
        statusText: 'Error',
      });
    } else {
      folders.flush(options.folders ?? FOLDERS);
    }
    const usage = http.expectOne(`${BASE}/usage`);
    if (options.usage === null) {
      usage.flush(problem(500, 'internal'), { status: 500, statusText: 'Server Error' });
    } else {
      usage.flush(options.usage ?? USAGE);
    }
    await settle();
  }

  const filesUrl = (folderId: string) => `${BASE}/folders/${folderId}/files`;

  /** Les requetes de liste d'un dossier (lecture, pas depot). */
  function listRequest(folderId: string): TestRequest {
    return http.expectOne((r) => r.method === 'GET' && r.url === filesUrl(folderId));
  }

  async function flushFiles(folderId: string, items: FileResponse[], over: object = {}) {
    listRequest(folderId).flush(page(items, over));
    await settle();
  }

  /** Ouvre un dossier (comme le ferait un clic sur un lien) et repond a la liste de ses fichiers. */
  async function enter(folderId: string, items: FileResponse[]): Promise<void> {
    await TestBed.inject(Router).navigateByUrl(`/?folder=${folderId}`);
    await settle();
    await flushFiles(folderId, items);
  }

  const text = (selector: string, root: ParentNode = el) =>
    root.querySelector(selector)?.textContent?.replace(/\s+/g, ' ').trim();
  const all = (selector: string, root: ParentNode = el) =>
    Array.from(root.querySelectorAll(selector));
  const click = async (selector: string, root: ParentNode = el) => {
    (root.querySelector(selector) as HTMLElement).click();
    await settle();
  };
  /** Nom complet d'un fichier affiche (extension comprise) : porte par le groupe etiquete de FileName. */
  const fullName = (selector: string, root: ParentNode = el) =>
    root.querySelector(`${selector} .file-label`)?.getAttribute('aria-label') ?? undefined;

  describe('the root of the space', () => {
    it('opens the space of a customer, of a traveler, and the internal space', async () => {
      await open({ type: 'traveler', id: CUSTOMER });
      expect(text('.crumb-current')).toBe(fr.documents.workspace.traveler);
      fixture.destroy();

      await open({ type: 'internal' });
      expect(text('.crumb-current')).toBe(fr.documents.workspace.internal);
    });

    it('lists the root folders: standard folders named by their translated key, then the folders of users', async () => {
      await open({});

      expect(all('.folder-link .folder-name').map((e) => e.textContent?.trim())).toEqual([
        fr.documents.systemFolder.IDENTITY,
        fr.documents.systemFolder.CONTRACTS,
        fr.documents.systemFolder.INVOICES,
        fr.documents.systemFolder.MISC,
        'مستندات الرحلة',
      ]);
      // Sous-dossiers : seulement dans leur dossier
      expect(el.textContent).not.toContain('Séminaire');
    });

    it('shows the name typed by a user as text isolated for bidirectional reading, never as HTML', async () => {
      const hostile = folder(F_ARABIC, '<img src=x onerror=alert(1)>مستندات');
      await open({ folders: [hostile] });

      const name = el.querySelector('.folder-link .folder-name bdi');
      expect(name?.textContent).toBe('<img src=x onerror=alert(1)>مستندات');
      expect(el.querySelector('.folder-link img')).toBeNull();
    });

    it('links each folder with its identifier only, never with its name', async () => {
      await open({});

      const hrefs = all('a.folder-link').map((a) => a.getAttribute('href'));
      expect(hrefs).toEqual([
        `/?folder=${F_IDENTITY}`,
        `/?folder=${F_CONTRACTS}`,
        `/?folder=${F_INVOICES}`,
        `/?folder=${F_MISC}`,
        `/?folder=${F_ARABIC}`,
      ]);
    });

    it('has no upload button at the root, and says that a folder must be opened', async () => {
      await open({});

      expect(el.querySelector('button.upload')).toBeNull();
      expect(text('.root-hint')).toBe(fr.documents.rootHint);
      expect(all('.crumb-link')).toHaveLength(0);
    });

    it('reads no list of files before a folder is opened', async () => {
      await open({});

      http.expectNone((r) => r.url.includes('/folders/') && r.url.endsWith('/files'));
    });

    it('says so when there is no folder at all', async () => {
      await open({ folders: [] });

      expect(text('.empty-root')).toBe(fr.documents.empty.root);
    });
  });

  describe('navigation (path and list)', () => {
    it('opens a folder from the URL: its files, its columns, and its path', async () => {
      await open({ url: `/?folder=${F_CONTRACTS}` });
      await flushFiles(F_CONTRACTS, [file('contrat.pdf')]);

      expect(all('th').map((th) => th.textContent?.trim())).toEqual([
        fr.documents.columns.name,
        fr.documents.columns.size,
        fr.documents.columns.date,
        fr.documents.columns.author,
        fr.documents.columns.status,
        fr.common.list.actions,
      ]);
      expect(all('.breadcrumb li').map((li) => li.textContent?.trim())).toEqual([
        fr.documents.workspace.customer,
        fr.documents.systemFolder.CONTRACTS,
      ]);
    });

    it('builds the path from the root to a deep folder, each parent a link and the current one not', async () => {
      await open({ url: `/?folder=${F_PHOTOS}` });
      await flushFiles(F_PHOTOS, []);

      const items = all('.breadcrumb li');
      expect(items.map((li) => li.textContent?.trim())).toEqual([
        fr.documents.workspace.customer,
        fr.documents.systemFolder.MISC,
        'Séminaire 2026',
        'Photos',
      ]);
      expect(all('.breadcrumb a.crumb-link').map((a) => a.getAttribute('href'))).toEqual([
        '/',
        `/?folder=${F_MISC}`,
        `/?folder=${F_SEMINAR}`,
      ]);
      expect(el.querySelector('.crumb-current')?.getAttribute('aria-current')).toBe('page');
    });

    it('shows the sub-folders of the folder, then its files', async () => {
      await open({ url: `/?folder=${F_MISC}` });
      await flushFiles(F_MISC, [file('divers.pdf', { folderId: F_MISC })]);

      expect(all('.folder-link .folder-name').map((e) => e.textContent?.trim())).toEqual([
        'Séminaire 2026',
      ]);
      expect(fullName('td.name')).toBe('divers.pdf');
    });

    it('goes down and up by the links, the position being the folder parameter of the URL', async () => {
      await open({});
      const router = TestBed.inject(Router);

      await click(`a.folder-link[data-folder="${F_MISC}"]`);
      expect(router.url).toBe(`/?folder=${F_MISC}`);
      await flushFiles(F_MISC, []);

      await click(`a.folder-link[data-folder="${F_SEMINAR}"]`);
      expect(router.url).toBe(`/?folder=${F_SEMINAR}`);
      await flushFiles(F_SEMINAR, []);

      // Un clic sur un element du chemin remonte
      await click(`a.crumb-link[href="/?folder=${F_MISC}"]`);
      expect(router.url).toBe(`/?folder=${F_MISC}`);
      await flushFiles(F_MISC, []);

      await click('a.crumb-link');
      expect(router.url).toBe('/');
      expect(el.querySelector('table')).toBeNull();
    });

    it('keeps the position when the page is reloaded: the folder comes back from the URL', async () => {
      await open({ url: `/?folder=${F_SEMINAR}` });
      await flushFiles(F_SEMINAR, [file('programme.pdf', { folderId: F_SEMINAR })]);

      expect(text('.crumb-current')).toBe('Séminaire 2026');
      expect(fullName('td.name')).toBe('programme.pdf');
    });

    it('never puts the name of a file or of a folder in the URL, in the requests, or in the console', async () => {
      await open({ url: `/?folder=${F_ARABIC}` });
      await flushFiles(F_ARABIC, [file('جواز السفر - كريم.pdf', { folderId: F_ARABIC })]);
      await TestBed.inject(Router).navigateByUrl(`/?folder=${F_PHOTOS}`);
      await settle();
      await flushFiles(F_PHOTOS, []);

      expect(TestBed.inject(Router).url).not.toContain('Photos');
      expect(TestBed.inject(Router).url).not.toContain('Séminaire');
      const logs = logged.join('\n');
      for (const secret of ['جواز', 'كريم', 'مستندات الرحلة', 'Séminaire', 'Photos']) {
        expect(logs).not.toContain(secret);
      }
    });

    it('shows nothing at the end of the list but an explicit empty state when the folder is empty', async () => {
      await open({ url: `/?folder=${F_CONTRACTS}` });
      await flushFiles(F_CONTRACTS, []);

      expect(text('.empty-folder')).toBe(fr.documents.empty.folder);
      expect(el.querySelector('table')).toBeNull();
    });

    it('says that there is no file, not that the folder is empty, when it still holds folders', async () => {
      await open({ url: `/?folder=${F_MISC}` });
      await flushFiles(F_MISC, []);

      expect(text('.empty-folder')).toBe(fr.documents.empty.files);
      expect(el.querySelectorAll('.folder-link')).toHaveLength(1);
    });

    it('pages the list of files like the other lists', async () => {
      await open({ url: `/?folder=${F_CONTRACTS}` });
      await flushFiles(F_CONTRACTS, [file('a.pdf')], { totalElements: 60, totalPages: 3 });

      await click('app-pagination button.next');
      const next = http.expectOne(
        (r) =>
          r.method === 'GET' && r.url === filesUrl(F_CONTRACTS) && r.params.get('page') === '1',
      );
      next.flush(page([file('b.pdf')], { page: 1, totalElements: 60, totalPages: 3 }));
      await settle();

      expect(fullName('td.name')).toBe('b.pdf');
    });

    describe('a position that no longer exists', () => {
      it.each([
        [
          'a folder that the user cannot see (Identity without identity.read, deleted...)',
          NOT_THERE,
        ],
        ['a value that is not an identifier', 'passeport-karim'],
      ])('shows « not found » and goes back to the root for %s', async (_label, param) => {
        await open({ url: `/?folder=${param}` });

        // Le retour a la racine est une navigation : on attend qu'elle ait eu lieu
        await vi.waitFor(() => expect(TestBed.inject(Router).url).toBe('/'));
        await settle();
        expect(text('app-notice')).toContain(fr.documents.notFound.folder);
        expect(all('.folder-link').length).toBeGreaterThan(0);
        http.expectNone((r) => r.url.endsWith('/files'));
      });

      it('goes back to the root without crashing on a 404 of the list of files', async () => {
        await open({ url: `/?folder=${F_CONTRACTS}` });

        listRequest(F_CONTRACTS).flush(problem(404, 'not-found'), {
          status: 404,
          statusText: 'Not Found',
        });
        await vi.waitFor(() => expect(TestBed.inject(Router).url).toBe('/'));
        await settle();

        expect(text('app-notice')).toContain(fr.documents.notFound.folder);
        expect(all('.folder-link').length).toBeGreaterThan(0);
      });
    });

    it('says that the space cannot be found on a 404, with no leftover of the screen', async () => {
      await open({ foldersError: 404 });

      expect(text('.not-found')).toBe(fr.documents.notFound.workspace);
      expect(el.querySelector('.folder-list')).toBeNull();
    });

    it('offers to retry when the space cannot be loaded, and loads it on retry', async () => {
      await open({ foldersError: 500 });
      expect(text('.load-error')).toContain(fr.documents.loadError);

      await click('.load-error .retry');
      http.expectOne(`${BASE}/workspaces/customer/${CUSTOMER}/folders`).flush(FOLDERS);
      await settle();

      expect(el.querySelectorAll('.folder-link')).toHaveLength(5);
    });

    it('offers to retry when the files of a folder cannot be loaded', async () => {
      await open({ url: `/?folder=${F_CONTRACTS}` });
      listRequest(F_CONTRACTS).flush(problem(500, 'internal'), {
        status: 500,
        statusText: 'Server Error',
      });
      await settle();
      expect(text('.load-error')).toContain(fr.documents.filesLoadError);

      await click('.load-error .retry');
      await flushFiles(F_CONTRACTS, [file('a.pdf')]);

      expect(fullName('td.name')).toBe('a.pdf');
    });
  });

  describe('the list of files', () => {
    it('shows name, size, date, author and state of a file, with the typed name isolated', async () => {
      await open({ url: `/?folder=${F_CONTRACTS}` });
      await flushFiles(F_CONTRACTS, [file('جواز السفر.pdf', { createdBy: COLLEAGUE })]);

      const row = el.querySelector('tbody tr')!;
      // Nom sans extension isole dans un <bdi>, extension a part (voir « file name and extension » plus bas)
      expect(text('td.name bdi', row)).toBe('جواز السفر');
      expect(text('td.name .file-ext', row)).toBe('pdf');
      expect(fullName('td.name', row)).toBe('جواز السفر.pdf');
      expect(text('td.size', row)).toBe('1,5 Mo');
      expect(text('td.date', row)).toMatch(/13\/12\/2026/);
      expect(text('td.author', row)).toBe('Ali Sales');
      expect(text('td.status .badge', row)).toBe(fr.documents.status.CLEAN);
    });

    it('shows « Utilisateur inconnu » for an author who is not in the directory', async () => {
      await open({ url: `/?folder=${F_CONTRACTS}` });
      await flushFiles(F_CONTRACTS, [file('a.pdf', { createdBy: GONE })]);

      expect(text('td.author')).toBe(fr.common.owner.unknown);
    });

    it('shows the name as text, never as HTML', async () => {
      await open({ url: `/?folder=${F_CONTRACTS}` });
      await flushFiles(F_CONTRACTS, [file('<b>gras</b>.pdf')]);

      expect(el.querySelector('td.name b')).toBeNull();
      expect(text('td.name .file-stem')).toBe('<b>gras</b>');
      expect(fullName('td.name')).toBe('<b>gras</b>.pdf');
    });

    it.each([
      ['PENDING', 'badge-info', fr.documents.status.PENDING],
      ['CLEAN', 'badge-success', fr.documents.status.CLEAN],
      ['INFECTED', 'badge-danger', fr.documents.status.INFECTED],
      ['SCAN_FAILED', 'badge-warning', fr.documents.status.SCAN_FAILED],
      ['UPLOADING', 'badge-neutral', fr.documents.status.UPLOADING],
    ] as const)('shows the state %s as a pill', async (status, cssClass, label) => {
      await open({ url: `/?folder=${F_CONTRACTS}` });
      await flushFiles(F_CONTRACTS, [file('a.pdf', { status })]);
      // Un fichier PENDING declenche la mise a jour automatique : rien a repondre ici, le test s'arrete avant 3 s

      const badge = el.querySelector('td.status .badge')!;
      expect(badge.textContent?.trim()).toBe(label);
      expect(badge.classList).toContain(cssClass);
    });

    it('says that an infected file was deleted for security, and never shows its signature', async () => {
      await open({ url: `/?folder=${F_CONTRACTS}` });
      await flushFiles(F_CONTRACTS, [
        file('a.pdf', { status: 'INFECTED', scanSignature: 'Eicar-Test-Signature' }),
      ]);

      expect(text('.infected-note')).toBe(fr.documents.infectedNote);
      expect(el.textContent).not.toContain('Eicar');
    });

    it('offers the download only for a file that is « Prêt »', async () => {
      await open({ url: `/?folder=${F_CONTRACTS}` });
      await flushFiles(F_CONTRACTS, [
        file('prêt.pdf', { status: 'CLEAN' }),
        file('analyse.pdf', { status: 'PENDING' }),
        file('infecté.pdf', { status: 'INFECTED' }),
        file('échec.pdf', { status: 'SCAN_FAILED' }),
      ]);

      const withDownload = all('tbody tr')
        .filter((row) => row.querySelector('button.download'))
        .map((row) => fullName('td.name', row));
      expect(withDownload).toEqual(['prêt.pdf']);
    });
  });

  describe('the used space', () => {
    it('shows « X utilisés sur Y » and the gauge, with the note on the trash', async () => {
      await open({});

      expect(text('.usage-figures')).toBe(`10 Mo ${fr.documents.usage.usedOf} 100 Mo`);
      expect((el.querySelector('progress.meter') as HTMLProgressElement).value).toBe(10);
      expect(text('.usage-note')).toBe(fr.documents.usage.trash);
      expect(el.querySelector('.usage-alert')).toBeNull();
      expect(el.querySelector('.usage-warning')).toBeNull();
    });

    it('turns to the alert colour above 90 %, and not at 90 %', async () => {
      await open({ usage: { ...USAGE, usedBytes: 90 * MIB } });
      expect(el.querySelector('progress.meter')?.classList).not.toContain('alert');

      fixture.destroy();
      await open({ usage: { ...USAGE, usedBytes: 91 * MIB } });

      expect(el.querySelector('progress.meter')?.classList).toContain('alert');
      expect(text('.usage-warning')).toBe(fr.documents.usage.almostFull);
    });

    it('shows a full gauge when the quota is zero and something is used (no subscription)', async () => {
      await open({ usage: { usedBytes: 5 * MIB, quotaBytes: 0, maxFileBytes: 25 * MIB } });

      expect((el.querySelector('progress.meter') as HTMLProgressElement).value).toBe(100);
      expect(el.querySelector('progress.meter')?.classList).toContain('alert');
    });

    it('shows no gauge at all when the usage cannot be read: no made-up figure', async () => {
      await open({ usage: null });

      expect(el.querySelector('.usage')).toBeNull();
      expect(el.querySelectorAll('.folder-link')).toHaveLength(5);
    });
  });

  describe('rights shown in the interface (comfort: the server decides)', () => {
    const open_ = (options: Options = {}) => open({ url: `/?folder=${F_CONTRACTS}`, ...options });

    it('offers « Relancer » for a failed scan to the author of the file', async () => {
      await open_();
      await flushFiles(F_CONTRACTS, [file('a.pdf', { status: 'SCAN_FAILED', createdBy: ME })]);

      expect(el.querySelector('button.rescan')).not.toBeNull();
    });

    it('offers « Relancer » to a manager (files.manage) for the file of someone else', async () => {
      await open_({ permissions: ['files.manage'] });
      await flushFiles(F_CONTRACTS, [
        file('a.pdf', { status: 'SCAN_FAILED', createdBy: COLLEAGUE }),
      ]);

      expect(el.querySelector('button.rescan')).not.toBeNull();
    });

    it('hides « Relancer » for the file of someone else without files.manage', async () => {
      await open_();
      await flushFiles(F_CONTRACTS, [
        file('a.pdf', { status: 'SCAN_FAILED', createdBy: COLLEAGUE }),
      ]);

      expect(el.querySelector('button.rescan')).toBeNull();
    });

    it('offers « Relancer » only for a failed scan', async () => {
      await open_({ permissions: ['files.manage'] });
      await flushFiles(F_CONTRACTS, [
        file('a.pdf', { status: 'CLEAN' }),
        file('b.pdf', { status: 'INFECTED' }),
      ]);

      expect(el.querySelector('button.rescan')).toBeNull();
    });

    it('hides the upload and « Relancer » for an archived record, and keeps the download', async () => {
      await open_({ archived: true, permissions: ['files.manage'] });
      await flushFiles(F_CONTRACTS, [
        file('a.pdf', { status: 'CLEAN' }),
        file('b.pdf', { status: 'SCAN_FAILED' }),
      ]);

      expect(el.querySelector('button.upload')).toBeNull();
      expect(el.querySelector('button.rescan')).toBeNull();
      expect(el.querySelector('button.download')).not.toBeNull();
    });

    it('asks a new scan, shows the file « En analyse » and starts following it', async () => {
      vi.useFakeTimers();
      await open_();
      const failed = file('a.pdf', { status: 'SCAN_FAILED' });
      await flushFiles(F_CONTRACTS, [failed]);

      await click('button.rescan');
      const req = http.expectOne(`${BASE}/files/${failed.id}/rescan`);
      expect(req.request.method).toBe('POST');
      req.flush({ ...failed, status: 'PENDING' });
      await settle();

      expect(text('td.status .badge')).toBe(fr.documents.status.PENDING);
      expect(el.querySelector('button.rescan')).toBeNull();
      expect(text('app-notice')).toContain(fr.documents.rescan.requested);

      // Un fichier est de nouveau en analyse : la liste est relue au bout de 3 secondes
      await vi.advanceTimersByTimeAsync(3000);
      await flushFiles(F_CONTRACTS, [{ ...failed, status: 'CLEAN' }]);
      expect(text('td.status .badge')).toBe(fr.documents.status.CLEAN);
    });

    it('shows the message of the server when the new scan is refused', async () => {
      await open_();
      const failed = file('a.pdf', { status: 'SCAN_FAILED' });
      await flushFiles(F_CONTRACTS, [failed]);

      await click('button.rescan');
      http.expectOne(`${BASE}/files/${failed.id}/rescan`).flush(
        {
          ...problem(409, 'file-not-rescannable'),
          detail: 'Ce fichier ne peut pas être ré-analysé.',
        },
        { status: 409, statusText: 'Conflict' },
      );
      await settle();

      expect(text('app-notice')).toContain('Ce fichier ne peut pas être ré-analysé.');
      expect(text('td.status .badge')).toBe(fr.documents.status.SCAN_FAILED);
    });
  });

  describe('automatic update of the files being scanned', () => {
    const open_ = () => open({ url: `/?folder=${F_CONTRACTS}` });

    it('reads the state again every 3 seconds while a file is « En analyse », then stops', async () => {
      vi.useFakeTimers();
      await open_();
      const pending = file('a.pdf', { status: 'PENDING' });
      await flushFiles(F_CONTRACTS, [pending]);

      await vi.advanceTimersByTimeAsync(2999);
      http.expectNone((r) => r.url === filesUrl(F_CONTRACTS));
      await vi.advanceTimersByTimeAsync(1);
      await flushFiles(F_CONTRACTS, [pending]);
      expect(text('td.status .badge')).toBe(fr.documents.status.PENDING);

      await vi.advanceTimersByTimeAsync(3000);
      await flushFiles(F_CONTRACTS, [{ ...pending, status: 'CLEAN' }]);
      expect(text('td.status .badge')).toBe(fr.documents.status.CLEAN);
      expect(el.querySelector('button.download')).not.toBeNull();

      // Plus rien en analyse : aucune requete
      await vi.advanceTimersByTimeAsync(60_000);
      http.expectNone((r) => r.url === filesUrl(F_CONTRACTS));
    });

    it('makes no request at all when nothing is being scanned', async () => {
      vi.useFakeTimers();
      await open_();
      await flushFiles(F_CONTRACTS, [file('a.pdf', { status: 'CLEAN' })]);

      await vi.advanceTimersByTimeAsync(30_000);

      http.expectNone((r) => r.url === filesUrl(F_CONTRACTS));
    });

    it('announces a change of state politely to screen readers, without reloading the page', async () => {
      vi.useFakeTimers();
      await open_();
      const pending = file('passeport.pdf', { status: 'PENDING' });
      await flushFiles(F_CONTRACTS, [pending]);
      const region = el.querySelector('[aria-live="polite"]')!;
      expect(region.textContent?.trim()).toBe('');

      await vi.advanceTimersByTimeAsync(3000);
      await flushFiles(F_CONTRACTS, [{ ...pending, status: 'CLEAN' }]);

      expect(plain(region.textContent)).toBe(`passeport.pdf : ${fr.documents.status.CLEAN}.`);
      expect(region.getAttribute('role')).toBe('status');
    });

    it('stops after 2 minutes and offers « Actualiser », which reads again and starts again', async () => {
      vi.useFakeTimers();
      await open_();
      const pending = file('a.pdf', { status: 'PENDING' });
      await flushFiles(F_CONTRACTS, [pending]);

      // 39 lectures (3 s a 117 s), la 40e echeance est l'arret
      for (let second = 3; second < 120; second += 3) {
        await vi.advanceTimersByTimeAsync(3000);
        await flushFiles(F_CONTRACTS, [pending]);
      }
      await vi.advanceTimersByTimeAsync(3000);
      fixture.detectChanges();

      expect(text('.refresh-note')).toBe(fr.documents.autoRefresh.stopped);
      http.expectNone((r) => r.url === filesUrl(F_CONTRACTS));
      await vi.advanceTimersByTimeAsync(60_000);
      http.expectNone((r) => r.url === filesUrl(F_CONTRACTS));

      await click('button.refresh');
      http.expectOne(`${BASE}/usage`).flush(USAGE);
      await flushFiles(F_CONTRACTS, [{ ...pending, status: 'CLEAN' }]);

      expect(text('td.status .badge')).toBe(fr.documents.status.CLEAN);
      expect(el.querySelector('button.refresh')).toBeNull();
    });

    it('stops when the user leaves the screen', async () => {
      vi.useFakeTimers();
      await open_();
      await flushFiles(F_CONTRACTS, [file('a.pdf', { status: 'PENDING' })]);

      fixture.destroy();
      await vi.advanceTimersByTimeAsync(60_000);

      http.expectNone((r) => r.url === filesUrl(F_CONTRACTS));
    });

    it('stops while the browser tab is hidden', async () => {
      vi.useFakeTimers();
      await open_();
      await flushFiles(F_CONTRACTS, [file('a.pdf', { status: 'PENDING' })]);

      vi.spyOn(document, 'visibilityState', 'get').mockReturnValue('hidden');
      document.dispatchEvent(new Event('visibilitychange'));
      await vi.advanceTimersByTimeAsync(60_000);

      http.expectNone((r) => r.url === filesUrl(F_CONTRACTS));
    });

    it('starts again from zero when another folder is opened', async () => {
      vi.useFakeTimers();
      await open_();
      await flushFiles(F_CONTRACTS, [file('a.pdf', { status: 'PENDING' })]);

      await TestBed.inject(Router).navigateByUrl(`/?folder=${F_INVOICES}`);
      await settle();
      await flushFiles(F_INVOICES, [file('f.pdf', { status: 'CLEAN', folderId: F_INVOICES })]);
      await vi.advanceTimersByTimeAsync(60_000);

      // Rien en analyse dans ce dossier : ni lecture de l'ancien dossier, ni du nouveau
      http.expectNone((r) => r.url === filesUrl(F_CONTRACTS));
      http.expectNone((r) => r.url === filesUrl(F_INVOICES));
    });
  });

  describe('download', () => {
    let created: Blob[];
    let saved: { name: string; href: string }[];
    let revoked: string[];

    beforeEach(() => {
      created = [];
      saved = [];
      revoked = [];
      URL.createObjectURL = vi.fn((blob: Blob | MediaSource) => {
        created.push(blob as Blob);
        return `blob:fictif-${created.length}`;
      });
      URL.revokeObjectURL = vi.fn((url: string) => {
        revoked.push(url);
      });
      vi.spyOn(HTMLAnchorElement.prototype, 'click').mockImplementation(function (
        this: HTMLAnchorElement,
      ) {
        saved.push({ name: this.download, href: this.href });
      });
    });

    const download = async (item: FileResponse) => {
      await click('button.download');
      return http.expectOne(`${BASE}/files/${item.id}/content`);
    };

    it('reads the content as a blob through the HTTP client, then saves it under its name and frees the link', async () => {
      vi.useFakeTimers();
      await open({ url: `/?folder=${F_CONTRACTS}` });
      const item = file('جواز السفر.pdf', { size: 7 });
      await flushFiles(F_CONTRACTS, [item]);

      const req = await download(item);
      expect(req.request.method).toBe('GET');
      expect(req.request.responseType).toBe('blob');
      // Jamais un lien vers l'API : le jeton est dans un en-tete, le nom n'est pas dans l'URL
      expect(req.request.urlWithParams).toBe(`${BASE}/files/${item.id}/content`);
      req.flush(new Blob(['contenu'], { type: 'application/pdf' }));
      await settle();

      expect(saved).toEqual([{ name: 'جواز السفر.pdf', href: 'blob:fictif-1' }]);
      expect(created).toHaveLength(1);
      expect(revoked).toEqual([]);
      await vi.advanceTimersByTimeAsync(REVOKE_DELAY_MS);
      expect(revoked).toEqual(['blob:fictif-1']);
      expect(el.querySelector('app-notice')).toBeNull();
    });

    it('never saves a content whose size is not the one of the file, and says so', async () => {
      await open({ url: `/?folder=${F_CONTRACTS}` });
      const item = file('a.pdf', { size: 100 });
      await flushFiles(F_CONTRACTS, [item]);

      (await download(item)).flush(new Blob(['tronqué']));
      await settle();

      expect(saved).toEqual([]);
      expect(created).toEqual([]);
      expect(text('app-notice')).toContain(fr.documents.download.incomplete);
    });

    it('never saves anything when the connection is cut on the way, and says so', async () => {
      await open({ url: `/?folder=${F_CONTRACTS}` });
      const item = file('a.pdf', { size: 100 });
      await flushFiles(F_CONTRACTS, [item]);

      (await download(item)).error(new ProgressEvent('error'), { status: 0 });
      await eventually(() => expect(text('app-notice')).toContain(fr.documents.download.failed));

      expect(saved).toEqual([]);
      expect(el.querySelector('button.download')?.hasAttribute('disabled')).toBe(false);
    });

    it('shows the translated message of the server when it refuses the file (409), not a bare error', async () => {
      await open({ url: `/?folder=${F_CONTRACTS}` });
      const item = file('a.pdf');
      await flushFiles(F_CONTRACTS, [item]);

      (await download(item)).flush(
        new Blob(
          [
            JSON.stringify({
              ...problem(409, 'file-quarantined'),
              detail: 'Ce fichier est en analyse.',
            }),
          ],
          { type: 'application/problem+json' },
        ),
        { status: 409, statusText: 'Conflict' },
      );
      // Le corps d'erreur est un Blob : sa lecture est asynchrone
      await eventually(() => expect(text('app-notice')).toContain('Ce fichier est en analyse.'));

      expect(saved).toEqual([]);
    });

    it('disables the button while the download runs, so the file is not asked twice', async () => {
      await open({ url: `/?folder=${F_CONTRACTS}` });
      const item = file('a.pdf', { size: 3 });
      await flushFiles(F_CONTRACTS, [item]);

      const req = await download(item);
      expect(el.querySelector('button.download')?.hasAttribute('disabled')).toBe(true);
      (el.querySelector('button.download') as HTMLElement).click();
      req.flush(new Blob(['abc']));
      await settle();

      expect(saved).toHaveLength(1);
      expect(el.querySelector('button.download')?.hasAttribute('disabled')).toBe(false);
    });
  });

  describe('upload', () => {
    const uploadUrl = filesUrl(F_CONTRACTS);
    const open_ = async (options: Options = {}) => {
      await open({ url: `/?folder=${F_CONTRACTS}`, ...options });
      await flushFiles(F_CONTRACTS, []);
    };

    const post = () => http.expectOne((r) => r.method === 'POST' && r.url === uploadUrl);
    const noPost = () => http.expectNone((r) => r.method === 'POST');
    /** Abandonne les envois restants : le test n'a pas besoin de leur reponse. */
    const abandon = () => {
      fixture.destroy();
      http.match(() => true);
    };

    /** Choisit des fichiers dans le selecteur (comme le fait le navigateur). */
    async function pick(...files: File[]): Promise<void> {
      const input = el.querySelector('input.file-input') as HTMLInputElement;
      Object.defineProperty(input, 'files', { value: files, configurable: true });
      input.dispatchEvent(new Event('change'));
      await settle();
    }

    function dropEvent(type: string, files: File[], kinds: string[] = ['Files']): Event {
      const event = new Event(type, { bubbles: true, cancelable: true });
      Object.defineProperty(event, 'dataTransfer', { value: { types: kinds, files } });
      return event;
    }

    const pdf = (name = 'passeport.pdf', size = 8) => new File(['x'.repeat(size)], name);

    it('offers « Déposer » in a folder, with a picker that accepts the listed types (photos included)', async () => {
      await open_();

      expect(text('button.upload')).toBe(fr.documents.upload.button);
      const input = el.querySelector('input.file-input') as HTMLInputElement;
      expect(input.multiple).toBe(true);
      expect(input.getAttribute('accept')).toContain('image/jpeg');
      expect(input.getAttribute('accept')).toContain('.pdf');
      expect(input.getAttribute('accept')).not.toContain('.svg');
    });

    it('sends a picked file in the raw body with its name in X-File-Name, and shows the progress then « En analyse »', async () => {
      await open_();
      const file1 = pdf('جواز السفر.pdf', 100);

      await pick(file1);
      const req = post();
      expect(req.request.body).toBe(file1);
      expect(req.request.headers.get('Content-Type')).toBe('application/octet-stream');
      expect(
        decodeURIComponent(req.request.headers.get('X-File-Name')!.replace("UTF-8''", '')),
      ).toBe('جواز السفر.pdf');
      expect(fullName('.upload-item .upload-name')).toBe('جواز السفر.pdf');
      expect(text('.upload-item .upload-name .file-stem')).toBe('جواز السفر');
      expect(text('.upload-item .upload-name .file-ext')).toBe('pdf');

      req.event({ type: HttpEventType.UploadProgress, loaded: 40, total: 100 });
      await settle();
      expect((el.querySelector('.upload-progress') as HTMLProgressElement).value).toBe(40);
      expect(text('.upload-item .upload-state')).toBe('40%');

      req.event({ type: HttpEventType.UploadProgress, loaded: 100, total: 100 });
      await settle();
      expect(text('.upload-item .upload-state')).toBe(fr.documents.upload.finishing);

      const created = file('جواز السفر.pdf', { status: 'PENDING', size: 100 });
      req.flush(created, { status: 201, statusText: 'Created' });
      await settle();

      // Le fichier cree apparait dans le dossier (liste relue) et l'espace utilise est relu
      http.expectOne(`${BASE}/usage`).flush({ ...USAGE, usedBytes: 11 * MIB });
      await flushFiles(F_CONTRACTS, [created]);
      expect(text('.upload-item .badge')).toBe(fr.documents.status.PENDING);
      expect(text('tbody td.status .badge')).toBe(fr.documents.status.PENDING);
      expect(text('.usage-used')).toBe('11 Mo');
    });

    it('sends several files, two at a time at most', async () => {
      await open_();

      await pick(pdf('a.pdf'), pdf('b.pdf'), pdf('c.pdf'));

      const first = http.match((r) => r.method === 'POST');
      expect(first).toHaveLength(2);
      expect(all('.upload-item').map((i) => i.getAttribute('data-state'))).toEqual([
        'uploading',
        'uploading',
        'queued',
      ]);
      first[0].flush(file('a.pdf', { status: 'PENDING' }), { status: 201, statusText: 'Created' });
      await settle();
      http.expectOne(`${BASE}/usage`).flush(USAGE);
      listRequest(F_CONTRACTS).flush(page([]));
      await settle();

      expect(http.match((r) => r.method === 'POST')).toHaveLength(1);
      abandon();
    });

    it('refuses a .svg before sending: immediate message, no request', async () => {
      await open_();

      await pick(pdf('logo.svg'));

      noPost();
      expect(text('.upload-item .upload-error')).toBe(fr.documents.errors.extension);
      expect(all('.upload-item')[0].getAttribute('data-state')).toBe('failed');
    });

    it('refuses a file over the maximum size before sending, naming the limit', async () => {
      await open_();

      await pick(new File([new Uint8Array(25 * MIB + 1)], 'gros.pdf'));

      noPost();
      expect(plain(text('.upload-item .upload-error'))).toBe('Fichier trop gros : 25 Mo au plus.');
    });

    it('refuses a file that does not fit in the remaining space, naming what is left', async () => {
      await open_({
        usage: { usedBytes: 99 * MIB, quotaBytes: 100 * MIB, maxFileBytes: 25 * MIB },
      });

      await pick(new File([new Uint8Array(2 * MIB)], 'a.pdf'));

      noPost();
      expect(plain(text('.upload-item .upload-error'))).toBe('Espace insuffisant : il reste 1 Mo.');
    });

    it('sends the files that pass and refuses the others in the same selection', async () => {
      await open_();

      await pick(pdf('logo.svg'), pdf('ok.pdf'));

      expect(post().request.body).toBeInstanceOf(File);
      expect(all('.upload-item').map((i) => i.getAttribute('data-state'))).toEqual([
        'failed',
        'uploading',
      ]);
      abandon();
    });

    it('cancels an upload in progress: the request is abandoned', async () => {
      await open_();
      await pick(pdf());
      const req = post();

      await click('button.cancel-upload');

      expect(req.cancelled).toBe(true);
      expect(all('.upload-item')[0].getAttribute('data-state')).toBe('cancelled');
      expect(text('.upload-item .upload-state')).toBe(fr.documents.upload.cancelled);
    });

    it('closes a finished line', async () => {
      await open_();
      await pick(pdf('logo.svg'));

      await click('button.dismiss-upload');

      expect(el.querySelector('.uploads')).toBeNull();
    });

    describe('errors of the server, translated', () => {
      it.each([
        ['MACROS', fr.documents.reasons.MACROS],
        ['NOT_ALLOWED', fr.documents.reasons.NOT_ALLOWED],
        ['EXTENSION_MISMATCH', fr.documents.reasons.EXTENSION_MISMATCH],
      ])('shows the reason %s of a refused type', async (reason, message) => {
        await open_();
        await pick(pdf());

        post().flush(problem(415, 'file-type-rejected', { reason, detail: 'Type refusé.' }), {
          status: 415,
          statusText: 'Unsupported Media Type',
        });
        await settle();

        expect(text('.upload-item .upload-error')).toBe(message);
      });

      it.each([
        [413, 'storage-quota-exceeded', 'Espace de stockage insuffisant.'],
        [413, 'file-too-large', 'Fichier trop gros.'],
        [400, 'invalid-file-name', 'Nom de fichier invalide.'],
        [409, 'workspace-archived', 'Fiche archivée.'],
      ])('shows the message of the server for %d %s', async (status, code, detail) => {
        await open_();
        await pick(pdf());

        post().flush({ ...problem(status, code), detail }, { status, statusText: 'Error' });
        await settle();

        expect(text('.upload-item .upload-error')).toBe(detail);
      });

      it('says that the connection was interrupted when the request fails without answer', async () => {
        await open_();
        await pick(pdf());

        post().error(new ProgressEvent('error'), { status: 0 });
        await settle();

        expect(text('.upload-item .upload-error')).toBe(fr.documents.errors.network);
      });

      it('shows no technical message for an unexpected error', async () => {
        await open_();
        await pick(pdf());

        post().flush('java.lang.NullPointerException: at ma.agencysuite', {
          status: 500,
          statusText: 'Server Error',
        });
        await settle();

        expect(text('.upload-item .upload-error')).toBe(fr.common.genericError);
        expect(el.textContent).not.toContain('NullPointer');
      });
    });

    describe('drag and drop', () => {
      it('sends the files dropped on the list, and highlights the zone while a file is dragged over it', async () => {
        await open_();
        const zone = el.querySelector('section.documents')!;

        const over = dropEvent('dragover', [pdf()]);
        zone.dispatchEvent(over);
        await settle();
        expect(over.defaultPrevented).toBe(true);
        expect(zone.classList).toContain('dragging');

        const drop = dropEvent('drop', [pdf('a.pdf'), pdf('b.pdf')]);
        zone.dispatchEvent(drop);
        await settle();

        expect(drop.defaultPrevented).toBe(true);
        expect(zone.classList).not.toContain('dragging');
        expect(http.match((r) => r.method === 'POST')).toHaveLength(2);
        abandon();
      });

      it('does not react to something dragged that is not a file (text, link)', async () => {
        await open_();
        const zone = el.querySelector('section.documents')!;

        const over = dropEvent('dragover', [], ['text/plain']);
        zone.dispatchEvent(over);
        const drop = dropEvent('drop', [], ['text/plain']);
        zone.dispatchEvent(drop);
        await settle();

        expect(over.defaultPrevented).toBe(false);
        expect(drop.defaultPrevented).toBe(false);
        expect(zone.classList).not.toContain('dragging');
        noPost();
      });

      it('applies the same checks to a dropped file as to a picked one', async () => {
        await open_();

        el.querySelector('section.documents')!.dispatchEvent(dropEvent('drop', [pdf('logo.svg')]));
        await settle();

        noPost();
        expect(text('.upload-item .upload-error')).toBe(fr.documents.errors.extension);
      });

      it('keeps the browser from opening a file dropped at the root, and says where to drop', async () => {
        await open({});
        const zone = el.querySelector('section.documents')!;

        const drop = dropEvent('drop', [pdf()]);
        zone.dispatchEvent(drop);
        await settle();

        expect(drop.defaultPrevented).toBe(true);
        noPost();
        expect(text('app-notice')).toContain(fr.documents.rootHint);
      });

      it('refuses a drop on an archived record, with a message and without any request', async () => {
        await open({ url: `/?folder=${F_CONTRACTS}`, archived: true });
        await flushFiles(F_CONTRACTS, []);
        const zone = el.querySelector('section.documents')!;

        const over = dropEvent('dragover', [pdf()]);
        zone.dispatchEvent(over);
        await settle();
        expect(zone.classList).not.toContain('dragging');
        zone.dispatchEvent(dropEvent('drop', [pdf()]));
        await settle();

        noPost();
        expect(text('app-notice')).toContain(fr.documents.archivedHint);
      });
    });

    it('abandons the uploads in progress when the screen is left', async () => {
      await open_();
      await pick(pdf());
      const req = post();

      fixture.destroy();

      expect(req.cancelled).toBe(true);
    });

    describe('leaving the screen with an upload in progress', () => {
      const dialog = () => el.querySelector('app-confirm-dialog');

      it('lets the user leave at once, with no question, when nothing is being uploaded', async () => {
        await open_();

        expect(fixture.componentInstance.confirmLeave()).toBe(true);
        await settle();
        expect(dialog()).toBeNull();
      });

      it('does not ask when only the scan is pending: the server goes on without the browser', async () => {
        vi.useFakeTimers();
        await open({ url: `/?folder=${F_CONTRACTS}` });
        await flushFiles(F_CONTRACTS, [file('analyse.pdf', { status: 'PENDING' })]);

        expect(fixture.componentInstance.confirmLeave()).toBe(true);
        await settle();
        expect(dialog()).toBeNull();
        abandon();
      });

      it('asks in the dialog of the application, and stays on the screen when the user stays', async () => {
        await open_();
        await pick(pdf());
        const req = post();

        const answer = fixture.componentInstance.confirmLeave();
        await settle();

        expect(answer).toBeInstanceOf(Promise);
        expect(text('app-confirm-dialog .title')).toBe(fr.documents.leave.title);
        expect(text('app-confirm-dialog .message')).toBe(fr.documents.leave.message);
        expect(text('app-confirm-dialog button.cancel')).toBe(fr.documents.leave.stay);
        expect(text('app-confirm-dialog button.confirm')).toBe(fr.documents.leave.confirm);

        await click('app-confirm-dialog button.cancel');

        await expect(answer).resolves.toBe(false);
        expect(dialog()).toBeNull();
        expect(req.cancelled).toBe(false);
        expect(all('.upload-item')[0].getAttribute('data-state')).toBe('uploading');
        abandon();
      });

      it('cancels the uploads in progress when the user confirms: the request is interrupted', async () => {
        await open_();
        await pick(pdf('a.pdf'), pdf('b.pdf'), pdf('c.pdf'));
        const [first, second] = http.match((r) => r.method === 'POST');
        expect(all('.upload-item').map((i) => i.getAttribute('data-state'))).toEqual([
          'uploading',
          'uploading',
          'queued',
        ]);

        const answer = fixture.componentInstance.confirmLeave();
        await settle();
        await click('app-confirm-dialog button.confirm');

        await expect(answer).resolves.toBe(true);
        expect(first.cancelled).toBe(true);
        expect(second.cancelled).toBe(true);
        // Aucune ligne « en cours » : la troisieme n'est jamais partie
        expect(all('.upload-item').map((i) => i.getAttribute('data-state'))).toEqual([
          'cancelled',
          'cancelled',
          'cancelled',
        ]);
        http.expectNone((r) => r.method === 'POST');
        expect(fixture.componentInstance.confirmLeave()).toBe(true);
      });

      it('asks a single question when it is asked twice', async () => {
        await open_();
        await pick(pdf());
        post();

        const first = fixture.componentInstance.confirmLeave();
        const second = fixture.componentInstance.confirmLeave();
        await settle();

        expect(second).toBe(first);
        expect(all('app-confirm-dialog')).toHaveLength(1);
        abandon();
      });
    });

    describe('closing or reloading the tab with an upload in progress', () => {
      const BEFORE_UNLOAD = 'beforeunload';
      const unload = () => {
        const event = new Event(BEFORE_UNLOAD, { cancelable: true });
        window.dispatchEvent(event);
        return event;
      };

      it('does not listen to beforeunload when nothing is being uploaded', async () => {
        const add = vi.spyOn(window, 'addEventListener');
        await open_();

        expect(add).not.toHaveBeenCalledWith(BEFORE_UNLOAD, expect.any(Function));
        expect(unload().defaultPrevented).toBe(false);
      });

      it('adds the listener when an upload starts, which makes the browser warn, and removes it when it ends', async () => {
        const add = vi.spyOn(window, 'addEventListener');
        const remove = vi.spyOn(window, 'removeEventListener');
        await open_();

        await pick(pdf());
        const req = post();
        expect(add).toHaveBeenCalledWith(BEFORE_UNLOAD, expect.any(Function));
        expect(unload().defaultPrevented).toBe(true);

        req.flush(file('passeport.pdf', { status: 'PENDING' }), {
          status: 201,
          statusText: 'Created',
        });
        await settle();

        expect(remove).toHaveBeenCalledWith(BEFORE_UNLOAD, expect.any(Function));
        expect(unload().defaultPrevented).toBe(false);
        abandon();
      });

      it('removes the listener when the upload is cancelled, and when it fails', async () => {
        await open_();
        await pick(pdf('a.pdf'));
        post();
        expect(unload().defaultPrevented).toBe(true);
        await click('button.cancel-upload');
        expect(unload().defaultPrevented).toBe(false);

        await pick(pdf('b.pdf'));
        post().flush(problem(413, 'file-too-large', { maxBytes: 1 }), {
          status: 413,
          statusText: 'Content Too Large',
        });
        await settle();
        expect(unload().defaultPrevented).toBe(false);
      });

      it('does not warn while only the scan is pending', async () => {
        vi.useFakeTimers();
        await open({ url: `/?folder=${F_CONTRACTS}` });
        await flushFiles(F_CONTRACTS, [file('analyse.pdf', { status: 'PENDING' })]);

        expect(unload().defaultPrevented).toBe(false);
        abandon();
      });

      it('removes the listener when the screen is destroyed during an upload', async () => {
        const remove = vi.spyOn(window, 'removeEventListener');
        await open_();
        await pick(pdf());
        post();
        expect(unload().defaultPrevented).toBe(true);

        fixture.destroy();

        expect(remove).toHaveBeenCalledWith(BEFORE_UNLOAD, expect.any(Function));
        expect(unload().defaultPrevented).toBe(false);
      });
    });

    it('does not write the name of a file in the console', async () => {
      await open_();
      await pick(pdf('كريم-passeport-secret.pdf'));
      post().flush(problem(415, 'file-type-rejected', { reason: 'MACROS' }), {
        status: 415,
        statusText: 'Unsupported Media Type',
      });
      await settle();

      expect(logged.join('\n')).not.toContain('secret');
      expect(logged.join('\n')).not.toContain('كريم');
    });
  });

  describe('translations', () => {
    it.each([
      ['fr', fr],
      ['en', en],
      ['ar', ar],
    ])(
      '%s names every standard folder, every state and every reason of refusal',
      (_code, file_) => {
        for (const key of SYSTEM_FOLDER_KEYS) {
          expect(file_.documents.systemFolder[key], key).toBeTruthy();
        }
        for (const status of FILE_STATUSES) {
          expect(file_.documents.status[status], status).toBeTruthy();
        }
        for (const reason of ['NOT_ALLOWED', 'MACROS', 'EXTENSION_MISMATCH'] as const) {
          expect(file_.documents.reasons[reason], reason).toBeTruthy();
        }
      },
    );

    it('writes sizes with Latin digits in Arabic, the page being mirrored', async () => {
      await TestBed.inject(LanguageService).use('ar');
      await open({ url: `/?folder=${F_CONTRACTS}` });
      await flushFiles(F_CONTRACTS, [file('جواز.pdf')]);

      expect(text('td.size')).toBe(`1.5 ${ar.common.units.MB}`);
      expect(text('.usage-used')).toBe(`10 ${ar.common.units.MB}`);
      expect(el.querySelector('td.size bdi')).not.toBeNull();
      expect(document.documentElement.dir).toBe('rtl');
      document.documentElement.dir = 'ltr';
      document.documentElement.lang = 'fr';
    });
  });
});
