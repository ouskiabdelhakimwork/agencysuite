import { provideHttpClient } from '@angular/common/http';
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
  FileResponse,
  FolderResponse,
  RestoredFileResponse,
  UsageResponse,
  WorkspaceType,
} from '../../core/api/files-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import { registerAppLocales } from '../../core/i18n/locale-data';
import { DocumentsSpace } from './documents-space';

/**
 * Gestion dans l'espace de documents (lot 3b) : renommer, deplacer et mettre a la corbeille un fichier ; creer,
 * renommer, deplacer et supprimer un dossier ; la corbeille de l'espace et la restauration. La navigation, le
 * depot, le suivi de l'analyse et le telechargement sont dans documents-space.spec.ts.
 */

const BASE = '/api/v1/files';
const MIB = 1024 * 1024;
const CUSTOMER = '0190a1b2-0000-7000-8000-0000000000c1';
const ME = '0190a1b2-0000-7000-8000-000000000001';
const COLLEAGUE = '0190a1b2-0000-7000-8000-000000000002';
const F_IDENTITY = '0190a1b2-0000-7000-8000-0000000000f1';
const F_CONTRACTS = '0190a1b2-0000-7000-8000-0000000000f2';
const F_MISC = '0190a1b2-0000-7000-8000-0000000000f4';
const F_ARABIC = '0190a1b2-0000-7000-8000-0000000000f5';
const F_SEMINAR = '0190a1b2-0000-7000-8000-0000000000f6';
const F_PHOTOS = '0190a1b2-0000-7000-8000-0000000000f7';
const F_LEVEL3 = '0190a1b2-0000-7000-8000-0000000000f8';
const F_LEVEL4 = '0190a1b2-0000-7000-8000-0000000000f9';
const F_LEVEL5 = '0190a1b2-0000-7000-8000-0000000000fa';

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

function problem(status: number, code: string, detail: string) {
  return { type: `urn:agencysuite:problem:${code}`, title: 'x', status, detail };
}

const REFUSED = { status: 409, statusText: 'Conflict' };

/** Valeur isolee pour la lecture bidirectionnelle (U+2068 ... U+2069), comme dans les messages de l'ecran. */
const isolated = (text: string) => `⁨${text}⁩`;

describe('DocumentsSpace: management', () => {
  let http: HttpTestingController;
  let fixture: ComponentFixture<DocumentsSpace>;
  let el: HTMLElement;
  let permissions: ReturnType<typeof signal<string[]>>;

  beforeEach(() => {
    registerAppLocales();
    permissions = signal<string[]>([]);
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
    document.documentElement.lang = 'fr';
    document.documentElement.dir = 'ltr';
    try {
      http.verify();
    } finally {
      TestBed.resetTestingModule();
    }
  });

  const settle = async () => {
    await fixture.whenStable();
    fixture.detectChanges();
  };

  interface Options {
    readonly type?: WorkspaceType;
    readonly archived?: boolean;
    readonly url?: string;
    readonly folders?: FolderResponse[];
    readonly permissions?: string[];
  }

  /** Ouvre l'espace et repond a ses appels (equipe, dossiers, espace utilise). */
  async function open(options: Options = {}): Promise<void> {
    const type = options.type ?? 'customer';
    const id = type === 'internal' ? null : CUSTOMER;
    permissions.set(options.permissions ?? []);
    await TestBed.inject(Router).navigateByUrl(options.url ?? '/');
    fixture = TestBed.createComponent(DocumentsSpace);
    fixture.componentRef.setInput('type', type);
    fixture.componentRef.setInput('workspaceId', id);
    fixture.componentRef.setInput('archived', options.archived ?? false);
    el = fixture.nativeElement as HTMLElement;
    fixture.detectChanges();
    http.match('/api/v1/team').forEach((request) => request.flush(TEAM));
    http.expectOne(foldersUrl(type)).flush(options.folders ?? FOLDERS);
    http.expectOne(`${BASE}/usage`).flush(USAGE);
    await settle();
  }

  const foldersUrl = (type: WorkspaceType = 'customer') =>
    type === 'internal'
      ? `${BASE}/workspaces/internal/folders`
      : `${BASE}/workspaces/${type}/${CUSTOMER}/folders`;
  const filesUrl = (folderId: string) => `${BASE}/folders/${folderId}/files`;
  const trashUrl = `${BASE}/workspaces/customer/${CUSTOMER}/trash`;

  const listRequest = (folderId: string): TestRequest =>
    http.expectOne((r) => r.method === 'GET' && r.url === filesUrl(folderId));
  async function flushFiles(folderId: string, items: FileResponse[]) {
    listRequest(folderId).flush(page(items));
    await settle();
  }
  /** Ouvre un dossier par l'URL et repond a sa liste de fichiers. */
  async function openFolder(folderId: string, items: FileResponse[], options: Options = {}) {
    await open({ url: `/?folder=${folderId}`, ...options });
    await flushFiles(folderId, items);
  }
  /** Repond a la relecture des dossiers de l'espace. */
  async function flushFolders(list: FolderResponse[] = FOLDERS) {
    http.expectOne({ method: 'GET', url: foldersUrl() }).flush(list);
    await settle();
  }
  const request = (method: string, url: string) =>
    http.expectOne((r) => r.method === method && r.url === url);

  const text = (selector: string, root: ParentNode = el) =>
    root.querySelector(selector)?.textContent?.replace(/\s+/g, ' ').trim();
  const all = (selector: string, root: ParentNode = el) =>
    Array.from(root.querySelectorAll(selector));
  const click = async (selector: string, root: ParentNode = el) => {
    const target = root.querySelector(selector) as HTMLElement | null;
    expect(target, `${selector} is on screen`).not.toBeNull();
    target!.click();
    await settle();
  };
  const fullName = (selector: string, root: ParentNode = el) =>
    root.querySelector(`${selector} .file-label`)?.getAttribute('aria-label') ?? undefined;
  const notice = () => text('app-notice .notice-text');
  /** Attend qu'une condition devienne vraie : la suite d'un appel (relecture, puis message) arrive apres le retour de flush(). */
  const eventually = (assertion: () => void) =>
    vi.waitFor(() => {
      fixture.detectChanges();
      assertion();
    });

  /** Saisit dans le champ du dialogue de nom, puis valide le formulaire. */
  async function typeName(value: string, submit = true): Promise<void> {
    const input = el.querySelector('app-name-dialog input.name-input') as HTMLInputElement;
    input.value = value;
    input.dispatchEvent(new Event('input'));
    await settle();
    if (submit) {
      await click('app-name-dialog button[type="submit"]');
    }
  }

  const rowOf = (name: string) =>
    all('tbody tr').find((row) => fullName('td.name', row) === name) as HTMLElement;

  // -------------------------------------------------------------------------------------------------
  describe('rights shown in the interface (comfort: the server decides)', () => {
    it('offers rename, move and trash to the author of a file', async () => {
      await openFolder(F_CONTRACTS, [file('contrat.pdf')]);

      const row = rowOf('contrat.pdf');
      expect(text('button.rename', row)).toContain(fr.documents.file.rename.action);
      expect(text('button.move', row)).toContain(fr.documents.file.move.action);
      expect(text('button.trash', row)).toContain(fr.documents.file.trash.action);
    });

    it('keeps rename and move, but hides the trash, for the file of someone else without files.manage', async () => {
      await openFolder(F_CONTRACTS, [file('autre.pdf', { createdBy: COLLEAGUE })]);

      const row = rowOf('autre.pdf');
      expect(row.querySelector('button.rename')).not.toBeNull();
      expect(row.querySelector('button.move')).not.toBeNull();
      expect(row.querySelector('button.trash')).toBeNull();
    });

    it('offers the trash to a manager (files.manage) for the file of someone else', async () => {
      await openFolder(F_CONTRACTS, [file('autre.pdf', { createdBy: COLLEAGUE })], {
        permissions: ['files.manage'],
      });

      expect(rowOf('autre.pdf').querySelector('button.trash')).not.toBeNull();
    });

    it('hides every change on an archived record, keeps the download and the trash to consult', async () => {
      await openFolder(F_CONTRACTS, [file('contrat.pdf')], { archived: true });

      const row = rowOf('contrat.pdf');
      expect(row.querySelector('button.download')).not.toBeNull();
      for (const button of ['rename', 'move', 'trash']) {
        expect(row.querySelector(`button.${button}`), button).toBeNull();
      }
      for (const button of ['new-folder', 'rename-folder', 'move-folder', 'delete-folder']) {
        expect(el.querySelector(`button.${button}`), button).toBeNull();
      }
      expect(el.querySelector('button.open-trash')).not.toBeNull();
    });
  });

  // -------------------------------------------------------------------------------------------------
  describe('renaming a file', () => {
    it('edits the name without its extension, the extension staying fixed beside the field', async () => {
      await openFolder(F_CONTRACTS, [file('contrat.pdf')]);

      await click('button.rename', rowOf('contrat.pdf'));

      expect((el.querySelector('input.name-input') as HTMLInputElement).value).toBe('contrat');
      const fixed = el.querySelector('.fixed-extension')!;
      expect(fixed.textContent).toBe('pdf');
      expect(fixed.getAttribute('dir')).toBe('ltr');
      expect(text('.extension-hint')).toBe(fr.documents.nameDialog.extensionHint);
    });

    it('sends the new name with the unchanged extension, and updates the line without reading the list again', async () => {
      const original = file('contrat.pdf');
      await openFolder(F_CONTRACTS, [original]);
      await click('button.rename', rowOf('contrat.pdf'));

      await typeName('contrat signé');

      const req = request('PATCH', `${BASE}/files/${original.id}`);
      expect(req.request.body).toEqual({ name: 'contrat signé.pdf' });
      req.flush({ ...original, name: 'contrat signé.pdf', version: 1 });
      await settle();

      expect(el.querySelector('app-name-dialog')).toBeNull();
      expect(fullName('td.name')).toBe('contrat signé.pdf');
      expect(notice()).toBe(fr.documents.file.rename.done);
    });

    it('keeps an Arabic name and its Latin extension in the right order, the extension not editable', async () => {
      const original = file('عقد الرحلة.pdf');
      await openFolder(F_CONTRACTS, [original]);
      await click('button.rename', rowOf('عقد الرحلة.pdf'));

      expect((el.querySelector('input.name-input') as HTMLInputElement).value).toBe('عقد الرحلة');
      expect(el.querySelector('.fixed-extension')?.textContent).toBe('pdf');
      await typeName('عقد مراكش');

      const req = request('PATCH', `${BASE}/files/${original.id}`);
      expect(req.request.body).toEqual({ name: 'عقد مراكش.pdf' });
      req.flush({ ...original, name: 'عقد مراكش.pdf' });
      await settle();
      expect(text('td.name .file-stem')).toBe('عقد مراكش');
      expect(text('td.name .file-ext')).toBe('pdf');
    });

    it('cuts at the last dot only: « contrat.v2.pdf » is edited as « contrat.v2 »', async () => {
      const original = file('contrat.v2.pdf');
      await openFolder(F_CONTRACTS, [original]);
      await click('button.rename', rowOf('contrat.v2.pdf'));

      expect((el.querySelector('input.name-input') as HTMLInputElement).value).toBe('contrat.v2');
      await typeName('contrat.v3');

      const req = request('PATCH', `${BASE}/files/${original.id}`);
      expect(req.request.body).toEqual({ name: 'contrat.v3.pdf' });
      req.flush({ ...original, name: 'contrat.v3.pdf' });
      await settle();
    });

    it('never lets the typed text change the real extension: it is added after, not replaced', async () => {
      const original = file('contrat.pdf');
      await openFolder(F_CONTRACTS, [original]);
      await click('button.rename', rowOf('contrat.pdf'));

      await typeName('contrat.docx');

      const req = request('PATCH', `${BASE}/files/${original.id}`);
      expect(req.request.body).toEqual({ name: 'contrat.docx.pdf' });
      req.flush({ ...original, name: 'contrat.docx.pdf' });
      await settle();
    });

    it('edits the whole name of a file without extension, and shows no fixed extension', async () => {
      const original = file('notes', { contentType: 'text/plain' });
      await openFolder(F_CONTRACTS, [original]);
      await click('button.rename', rowOf('notes'));

      expect(el.querySelector('.fixed-extension')).toBeNull();
      expect(el.querySelector('.extension-hint')).toBeNull();
      expect((el.querySelector('input.name-input') as HTMLInputElement).value).toBe('notes');
      await typeName('carnet');

      const req = request('PATCH', `${BASE}/files/${original.id}`);
      expect(req.request.body).toEqual({ name: 'carnet' });
      req.flush({ ...original, name: 'carnet' });
      await settle();
    });

    it('refuses a blank name without any request', async () => {
      await openFolder(F_CONTRACTS, [file('contrat.pdf')]);
      await click('button.rename', rowOf('contrat.pdf'));

      await typeName('   ');

      http.expectNone((r) => r.method === 'PATCH');
      expect(text('app-name-dialog .field-error')).toBe(fr.common.form.required);
      expect(el.querySelector('app-name-dialog')).not.toBeNull();
    });

    it('keeps the dialog open with the message of the server when the name is refused', async () => {
      const original = file('contrat.pdf');
      await openFolder(F_CONTRACTS, [original]);
      await click('button.rename', rowOf('contrat.pdf'));
      await typeName('a/b');

      request('PATCH', `${BASE}/files/${original.id}`).flush(
        problem(400, 'invalid-file-name', 'Nom de fichier invalide.'),
        { status: 400, statusText: 'Bad Request' },
      );
      await settle();

      expect(text('app-name-dialog .form-error')).toBe('Nom de fichier invalide.');
      expect(fullName('td.name')).toBe('contrat.pdf');
    });

    it('closes the dialog on « Annuler » without any request', async () => {
      await openFolder(F_CONTRACTS, [file('contrat.pdf')]);
      await click('button.rename', rowOf('contrat.pdf'));

      await click('app-name-dialog button.cancel');

      expect(el.querySelector('app-name-dialog')).toBeNull();
    });
  });

  // -------------------------------------------------------------------------------------------------
  describe('moving a file', () => {
    it('browses the folders of the space with the path and the list, and shows the file with its extension apart', async () => {
      await openFolder(F_CONTRACTS, [file('عقد.pdf')]);
      await click('button.move', rowOf('عقد.pdf'));

      const picker = el.querySelector('app-folder-picker')!;
      expect(text('.subject .file-stem', picker)).toBe('عقد');
      expect(text('.subject .file-ext', picker)).toBe('pdf');
      // La racine : seuls les dossiers de l'espace (jamais ceux d'ailleurs), sans sous-dossiers
      expect(all('.picker-folder', picker).map((b) => b.textContent?.trim())).toEqual([
        fr.documents.systemFolder.IDENTITY,
        fr.documents.systemFolder.CONTRACTS,
        fr.documents.systemFolder.MISC,
        'مستندات الرحلة',
      ]);

      await click(`.picker-folder[data-folder="${F_MISC}"]`, picker);
      expect(all('.picker-folder', picker).map((b) => b.textContent?.trim())).toEqual([
        'Séminaire 2026',
      ]);
      expect(all('.picker-path li', picker).map((li) => li.textContent?.trim())).toEqual([
        fr.documents.workspace.customer,
        fr.documents.systemFolder.MISC,
      ]);
      // Retour par le fil de navigation
      await click('.picker-path button.crumb-link', picker);
      expect(all('.picker-folder', picker)).toHaveLength(4);
    });

    it('does not offer the root as a destination for a file, nor the folder it is already in', async () => {
      await openFolder(F_CONTRACTS, [file('contrat.pdf')]);
      await click('button.move', rowOf('contrat.pdf'));
      const picker = el.querySelector('app-folder-picker')!;

      // Racine : « Deplacer ici » inactif, avec la consigne
      expect((picker.querySelector('button.confirm') as HTMLButtonElement).disabled).toBe(true);
      expect(text('.picker-hint', picker)).toBe(fr.documents.picker.chooseFolder);

      // Dossier actuel : inactif aussi
      await click(`.picker-folder[data-folder="${F_CONTRACTS}"]`, picker);
      expect((picker.querySelector('button.confirm') as HTMLButtonElement).disabled).toBe(true);
      expect(text('.picker-hint', picker)).toBe(fr.documents.picker.alreadyHere);
    });

    it('moves the file to the chosen folder, then reads the folder again: the file is gone from it', async () => {
      const original = file('contrat.pdf');
      await openFolder(F_CONTRACTS, [original]);
      await click('button.move', rowOf('contrat.pdf'));
      const picker = el.querySelector('app-folder-picker')!;
      await click(`.picker-folder[data-folder="${F_MISC}"]`, picker);
      await click('.picker-folder', picker);
      await click('button.confirm', picker);

      const req = request('POST', `${BASE}/files/${original.id}/move`);
      expect(req.request.body).toEqual({ folderId: F_SEMINAR });
      req.flush({ ...original, folderId: F_SEMINAR });
      await settle();
      await flushFiles(F_CONTRACTS, []);

      await eventually(() => {
        expect(el.querySelector('app-folder-picker')).toBeNull();
        expect(notice()).toBe(fr.documents.file.move.done);
        expect(el.querySelector('tbody tr')).toBeNull();
      });
    });

    it('keeps the dialog open with the message of the server when the move is refused', async () => {
      const original = file('passeport.pdf', { sensitive: true });
      await openFolder(F_CONTRACTS, [original]);
      await click('button.move', rowOf('passeport.pdf'));
      const picker = el.querySelector('app-folder-picker')!;
      await click(`.picker-folder[data-folder="${F_MISC}"]`, picker);
      await click('button.confirm', picker);

      request('POST', `${BASE}/files/${original.id}/move`).flush(
        problem(
          409,
          'sensitive-move-refused',
          'Ce fichier sensible ne peut pas sortir du dossier Identité.',
        ),
        REFUSED,
      );
      await settle();

      expect(text('app-folder-picker .form-error')).toBe(
        'Ce fichier sensible ne peut pas sortir du dossier Identité.',
      );
    });
  });

  // -------------------------------------------------------------------------------------------------
  describe('putting a file in the trash', () => {
    it('asks for confirmation in the application dialog, naming the file with its extension apart', async () => {
      await openFolder(F_CONTRACTS, [file('عقد الرحلة.pdf')]);

      await click('button.trash', rowOf('عقد الرحلة.pdf'));

      const dialog = el.querySelector('app-confirm-dialog')!;
      expect(text('.title', dialog)).toBe(fr.documents.file.trash.title);
      expect(text('.subject .file-stem', dialog)).toBe('عقد الرحلة');
      expect(text('.subject .file-ext', dialog)).toBe('pdf');
      expect(text('.message', dialog)).toBe(fr.documents.file.trash.message);
      http.expectNone((r) => r.method === 'DELETE');
    });

    it('does nothing when the user cancels', async () => {
      await openFolder(F_CONTRACTS, [file('contrat.pdf')]);
      await click('button.trash', rowOf('contrat.pdf'));

      await click('app-confirm-dialog button.cancel');

      expect(el.querySelector('app-confirm-dialog')).toBeNull();
      http.expectNone((r) => r.method === 'DELETE');
    });

    it('deletes on confirmation, reads the folder again and says it went to the trash', async () => {
      const original = file('contrat.pdf');
      await openFolder(F_CONTRACTS, [original]);
      await click('button.trash', rowOf('contrat.pdf'));

      await click('app-confirm-dialog button.confirm');
      request('DELETE', `${BASE}/files/${original.id}`).flush(null, {
        status: 204,
        statusText: 'No Content',
      });
      await settle();
      await flushFiles(F_CONTRACTS, []);

      await eventually(() => {
        expect(el.querySelector('app-confirm-dialog')).toBeNull();
        expect(notice()).toBe(fr.documents.file.trash.done);
        expect(text('.empty-folder')).toBe(fr.documents.empty.folder);
      });
    });

    it('shows the message of the server when it refuses (403), without keeping the dialog', async () => {
      const original = file('contrat.pdf');
      await openFolder(F_CONTRACTS, [original]);
      await click('button.trash', rowOf('contrat.pdf'));
      await click('app-confirm-dialog button.confirm');

      request('DELETE', `${BASE}/files/${original.id}`).flush(
        problem(403, 'permission-denied', "Vous n'avez pas le droit de supprimer ce fichier."),
        { status: 403, statusText: 'Forbidden' },
      );
      await settle();

      expect(el.querySelector('app-confirm-dialog')).toBeNull();
      expect(notice()).toBe("Vous n'avez pas le droit de supprimer ce fichier.");
    });
  });

  // -------------------------------------------------------------------------------------------------
  describe('folders', () => {
    it('creates a folder at the root of the space', async () => {
      await open();

      await click('button.new-folder');
      expect(text('app-name-dialog .title')).toBe(fr.documents.folder.create.title);
      await typeName('Visas 2027');

      const req = request('POST', `${BASE}/workspaces/customer/${CUSTOMER}/folders`);
      expect(req.request.body).toEqual({ name: 'Visas 2027' });
      req.flush(folder('0190a1b2-0000-7000-8000-0000000000b1', 'Visas 2027'), {
        status: 201,
        statusText: 'Created',
      });
      await settle();
      await flushFolders([
        ...FOLDERS,
        folder('0190a1b2-0000-7000-8000-0000000000b1', 'Visas 2027'),
      ]);

      await eventually(() => {
        expect(notice()).toBe(fr.documents.folder.create.done);
        expect(all('.folder-link .folder-name').map((e) => e.textContent?.trim())).toContain(
          'Visas 2027',
        );
      });
    });

    it('creates the internal space folder with the internal URL', async () => {
      await open({ type: 'internal' });

      await click('button.new-folder');
      await typeName('Modèles 2027');

      const req = request('POST', `${BASE}/workspaces/internal/folders`);
      expect(req.request.body).toEqual({ name: 'Modèles 2027' });
      req.flush(folder('0190a1b2-0000-7000-8000-0000000000b2', 'Modèles 2027'), {
        status: 201,
        statusText: 'Created',
      });
      await settle();
      http.expectOne({ method: 'GET', url: foldersUrl('internal') }).flush(FOLDERS);
      await settle();
    });

    it('creates a sub-folder in the folder that is open, a standard folder included', async () => {
      await openFolder(F_CONTRACTS, []);

      expect(text('button.new-folder')).toBe(fr.documents.folder.newSub);
      await click('button.new-folder');
      await typeName('2027');

      const req = request('POST', `${BASE}/folders/${F_CONTRACTS}/folders`);
      expect(req.request.body).toEqual({ name: '2027' });
      req.flush(folder('0190a1b2-0000-7000-8000-0000000000b3', '2027', { parentId: F_CONTRACTS }), {
        status: 201,
        statusText: 'Created',
      });
      await settle();
      await flushFolders();
    });

    it('keeps the dialog open with the message of the server when the name is taken', async () => {
      await open();
      await click('button.new-folder');
      await typeName('Photos');

      request('POST', `${BASE}/workspaces/customer/${CUSTOMER}/folders`).flush(
        problem(409, 'folder-name-taken', 'Un dossier porte déjà ce nom.'),
        REFUSED,
      );
      await settle();

      expect(text('app-name-dialog .form-error')).toBe('Un dossier porte déjà ce nom.');
    });

    it('offers no rename, move or delete for a standard folder, but still a new sub-folder', async () => {
      await openFolder(F_CONTRACTS, []);

      for (const button of ['rename-folder', 'move-folder', 'delete-folder']) {
        expect(el.querySelector(`button.${button}`), button).toBeNull();
      }
      expect(el.querySelector('button.new-folder')).not.toBeNull();
    });

    it('offers no sub-folder below the maximum depth, but a rename, a move and a delete', async () => {
      const deep = [
        ...FOLDERS,
        folder(F_LEVEL3, 'Niveau 3', { parentId: F_PHOTOS }),
        folder(F_LEVEL4, 'Niveau 4', { parentId: F_LEVEL3 }),
        folder(F_LEVEL5, 'Niveau 5', { parentId: F_LEVEL4 }),
      ];
      await openFolder(F_LEVEL5, [], { folders: deep });

      expect(el.querySelector('button.new-folder')).toBeNull();
      expect(el.querySelector('button.rename-folder')).not.toBeNull();
    });

    it('renames a folder of the user, starting from its current name', async () => {
      await openFolder(F_SEMINAR, []);

      await click('button.rename-folder');
      expect((el.querySelector('input.name-input') as HTMLInputElement).value).toBe(
        'Séminaire 2026',
      );
      expect(el.querySelector('.fixed-extension')).toBeNull();
      await typeName('Séminaire 2027');

      const req = request('PATCH', `${BASE}/folders/${F_SEMINAR}`);
      expect(req.request.body).toEqual({ name: 'Séminaire 2027' });
      req.flush({ ...FOLDERS[4], name: 'Séminaire 2027' });
      await settle();
      await flushFolders(
        FOLDERS.map((f) => (f.id === F_SEMINAR ? { ...f, name: 'Séminaire 2027' } : f)),
      );

      await eventually(() => {
        expect(notice()).toBe(fr.documents.folder.rename.done);
        expect(text('.crumb-current')).toBe('Séminaire 2027');
      });
    });

    it('does not read the files again, nor go back to the first page, when the folders are read again', async () => {
      await openFolder(F_SEMINAR, []);
      await click('button.rename-folder');
      await typeName('Séminaire 2027');
      request('PATCH', `${BASE}/folders/${F_SEMINAR}`).flush({
        ...FOLDERS[4],
        name: 'Séminaire 2027',
      });
      await settle();
      await flushFolders(
        FOLDERS.map((f) => (f.id === F_SEMINAR ? { ...f, name: 'Séminaire 2027' } : f)),
      );

      await eventually(() => expect(notice()).toBe(fr.documents.folder.rename.done));
      // Le verify() de fin de test echoue si une lecture des fichiers etait restee en attente
      http.expectNone((r) => r.url === filesUrl(F_SEMINAR));
    });

    it('moves a folder, never offering itself or what it contains, with the root allowed', async () => {
      await openFolder(F_SEMINAR, []);
      await click('button.move-folder');

      const picker = el.querySelector('app-folder-picker')!;
      // Racine : ni « Séminaire » ni « Photos » (son contenu) ; la racine est une arrivee valide
      expect(all('.picker-folder', picker).map((b) => b.getAttribute('data-folder'))).toEqual([
        F_IDENTITY,
        F_CONTRACTS,
        F_MISC,
        F_ARABIC,
      ]);
      await click(`.picker-folder[data-folder="${F_MISC}"]`, picker);
      expect(all('.picker-folder', picker)).toHaveLength(0);
      expect(text('.picker-empty', picker)).toBe(fr.documents.picker.empty);
      // Dans son dossier actuel (Divers) : rien a faire
      expect((picker.querySelector('button.confirm') as HTMLButtonElement).disabled).toBe(true);

      // A la racine de l'espace : parentId nul
      await click('.picker-path button.crumb-link', picker);
      await click('button.confirm', picker);
      const req = request('POST', `${BASE}/folders/${F_SEMINAR}/move`);
      expect(req.request.body).toEqual({ parentId: null });
      req.flush({ ...FOLDERS[4], parentId: null });
      await settle();
      await flushFolders(FOLDERS.map((f) => (f.id === F_SEMINAR ? { ...f, parentId: null } : f)));

      await eventually(() => {
        expect(notice()).toBe(fr.documents.folder.move.done);
        // Le dossier ouvert est toujours le meme, son chemin est a jour : racine, puis lui
        expect(all('.breadcrumb li')).toHaveLength(2);
      });
    });

    it('deletes an empty folder on confirmation and goes back to its parent', async () => {
      await openFolder(F_PHOTOS, []);
      await click('button.delete-folder');

      const dialog = el.querySelector('app-confirm-dialog')!;
      expect(text('.title', dialog)).toBe(fr.documents.folder.delete.title);
      expect(text('.subject', dialog)).toBe('Photos');
      await click('button.confirm', dialog);

      request('DELETE', `${BASE}/folders/${F_PHOTOS}`).flush(null, {
        status: 204,
        statusText: 'No Content',
      });
      await settle();

      // Le dossier supprime est quitte (son parent s'ouvre), puis les dossiers sont relus
      let folders!: TestRequest;
      await vi.waitFor(() => {
        folders = http.expectOne({ method: 'GET', url: foldersUrl() });
      });
      folders.flush(FOLDERS.filter((f) => f.id !== F_PHOTOS));
      await settle();
      await vi.waitFor(() => {
        listRequest(F_SEMINAR).flush(page([]));
      });
      await settle();

      expect(TestBed.inject(Router).url).toBe(`/?folder=${F_SEMINAR}`);
      expect(notice()).toBe(fr.documents.folder.delete.done);
      expect(text('.crumb-current')).toBe('Séminaire 2026');
    });

    it('shows the message of the server and stays where it is when the folder is not empty', async () => {
      await openFolder(F_SEMINAR, []);
      await click('button.delete-folder');
      await click('app-confirm-dialog button.confirm');

      request('DELETE', `${BASE}/folders/${F_SEMINAR}`).flush(
        problem(409, 'folder-not-empty', "Ce dossier n'est pas vide."),
        REFUSED,
      );
      await settle();

      expect(el.querySelector('app-confirm-dialog')).toBeNull();
      expect(notice()).toBe("Ce dossier n'est pas vide.");
      expect(TestBed.inject(Router).url).toBe(`/?folder=${F_SEMINAR}`);
    });

    it('does not put the name of a folder in the URL or in a request path', async () => {
      await openFolder(F_SEMINAR, []);
      await click('button.rename-folder');
      await typeName('Confidentiel');

      const req = request('PATCH', `${BASE}/folders/${F_SEMINAR}`);
      expect(req.request.urlWithParams).not.toContain('Confidentiel');
      req.flush({ ...FOLDERS[4], name: 'Confidentiel' });
      await settle();
      await flushFolders();
      expect(TestBed.inject(Router).url).not.toContain('Confidentiel');
    });
  });

  // -------------------------------------------------------------------------------------------------
  describe('the trash of the space', () => {
    const deleted = (name: string, over: Partial<FileResponse> = {}) =>
      file(name, { deletedAt: '2026-12-12T09:00:00Z', deletedBy: COLLEAGUE, ...over });

    async function openTrash(items: FileResponse[], options: Options = {}, listed = true) {
      await open(options);
      await click('button.open-trash');
      http.expectOne((r) => r.method === 'GET' && r.url === trashUrl).flush(page(items));
      if (listed) {
        await settle();
      }
    }

    it('opens from the root and from a folder, asks the first page, and replaces the folders', async () => {
      await open();
      await click('button.open-trash');

      const req = http.expectOne((r) => r.method === 'GET' && r.url === trashUrl);
      expect(req.request.params.get('page')).toBe('0');
      req.flush(page([deleted('vieux.pdf')]));
      await settle();

      expect(text('.trash-title')).toBe(fr.documents.trash.title);
      expect(el.querySelector('.folder-list')).toBeNull();
      expect(el.querySelector('.breadcrumb')).toBeNull();
      expect(text('.trash-note')).toBe(fr.documents.trash.note);
    });

    it('lists the deleted files: name with extension apart, size, date and who deleted them', async () => {
      await openTrash([deleted('عقد قديم.pdf')]);

      const row = el.querySelector('tbody tr')!;
      expect(text('td.name .file-stem', row)).toBe('عقد قديم');
      expect(text('td.name .file-ext', row)).toBe('pdf');
      expect(fullName('td.name', row)).toBe('عقد قديم.pdf');
      expect(text('td.size', row)).toBe('1,5 Mo');
      expect(text('td.date', row)).toMatch(/12\/12\/2026/);
      expect(text('td.author', row)).toBe('Ali Sales');
    });

    it('says so when the trash is empty', async () => {
      await openTrash([]);

      expect(text('.empty-trash')).toBe(fr.documents.trash.empty);
    });

    it('offers to retry when the trash cannot be read', async () => {
      await open();
      await click('button.open-trash');
      http
        .expectOne((r) => r.url === trashUrl)
        .flush(problem(500, 'internal', 'x'), {
          status: 500,
          statusText: 'Server Error',
        });
      await settle();
      expect(text('.load-error span')).toBe(fr.documents.trash.loadError);

      await click('.load-error button.retry');
      http.expectOne((r) => r.url === trashUrl).flush(page([deleted('vieux.pdf')]));
      await settle();
      expect(el.querySelector('tbody tr')).not.toBeNull();
    });

    it('restores a file and says in which folder it went back', async () => {
      const trashed = deleted('contrat.pdf', { createdBy: ME });
      await openTrash([trashed]);

      await click('button.restore');
      const req = request('POST', `${BASE}/files/${trashed.id}/restore`);
      const restored: RestoredFileResponse = {
        file: { ...trashed, deletedAt: null, deletedBy: null },
        folder: FOLDERS[1],
        renamed: false,
      };
      req.flush(restored);
      await settle();
      // La corbeille est relue : le fichier n'y est plus
      http.expectOne((r) => r.url === trashUrl).flush(page([]));
      await settle();

      expect(notice()).toBe(
        fr.documents.trash.restored.replace(
          '{{folder}}',
          isolated(fr.documents.systemFolder.CONTRACTS),
        ),
      );
      expect(text('.empty-trash')).toBe(fr.documents.trash.empty);
    });

    it('says that the file was renamed when its name was already taken, with the folder of a user', async () => {
      const trashed = deleted('contrat.pdf', { createdBy: ME });
      await openTrash([trashed]);

      await click('button.restore');
      request('POST', `${BASE}/files/${trashed.id}/restore`).flush({
        file: { ...trashed, name: 'contrat (2).pdf', deletedAt: null, deletedBy: null },
        folder: FOLDERS[4],
        renamed: true,
      } satisfies RestoredFileResponse);
      await settle();
      http.expectOne((r) => r.url === trashUrl).flush(page([]));
      await settle();

      expect(notice()).toBe(
        fr.documents.trash.restoredRenamed.replace('{{folder}}', isolated('Séminaire 2026')),
      );
    });

    it('never writes the name of the file in the message of restoration', async () => {
      const trashed = deleted('secret-passeport.pdf', { createdBy: ME });
      await openTrash([trashed]);

      await click('button.restore');
      request('POST', `${BASE}/files/${trashed.id}/restore`).flush({
        file: { ...trashed, deletedAt: null, deletedBy: null },
        folder: FOLDERS[2],
        renamed: true,
      } satisfies RestoredFileResponse);
      await settle();
      http.expectOne((r) => r.url === trashUrl).flush(page([]));
      await settle();

      expect(notice()).not.toContain('secret');
    });

    it('shows the message of the server when the restoration is refused', async () => {
      const trashed = deleted('contrat.pdf', { createdBy: ME });
      await openTrash([trashed]);

      await click('button.restore');
      request('POST', `${BASE}/files/${trashed.id}/restore`).flush(
        problem(409, 'workspace-archived', 'Cette fiche est archivée.'),
        REFUSED,
      );
      await settle();

      expect(notice()).toBe('Cette fiche est archivée.');
      expect(el.querySelector('tbody tr')).not.toBeNull();
    });

    it('offers « Restaurer » to the author or to files.manage, never otherwise, never on an archived record', async () => {
      await openTrash([
        deleted('à moi.pdf', { createdBy: ME }),
        deleted('à un collègue.pdf', { createdBy: COLLEAGUE }),
      ]);
      expect(
        all('tbody tr').map((row) => ({
          name: fullName('td.name', row),
          restore: row.querySelector('button.restore') !== null,
        })),
      ).toEqual([
        { name: 'à moi.pdf', restore: true },
        { name: 'à un collègue.pdf', restore: false },
      ]);
      fixture.destroy();

      await openTrash([deleted('à un collègue.pdf', { createdBy: COLLEAGUE })], {
        permissions: ['files.manage'],
      });
      expect(el.querySelector('button.restore')).not.toBeNull();
      fixture.destroy();

      await openTrash([deleted('à moi.pdf', { createdBy: ME })], {
        permissions: ['files.manage'],
        archived: true,
      });
      expect(el.querySelector('tbody tr')).not.toBeNull();
      expect(el.querySelector('button.restore')).toBeNull();
    });

    it('pages the trash like the other lists', async () => {
      await open();
      await click('button.open-trash');
      http
        .expectOne((r) => r.url === trashUrl)
        .flush(page([deleted('a.pdf')], { totalPages: 2, totalElements: 30 }));
      await settle();

      await click('app-pagination button.next');
      const req = http.expectOne((r) => r.url === trashUrl);
      expect(req.request.params.get('page')).toBe('1');
      req.flush(page([deleted('b.pdf')], { page: 1, totalPages: 2, totalElements: 30 }));
      await settle();

      expect(fullName('td.name')).toBe('b.pdf');
    });

    it('goes back to the folders and reads the open folder again', async () => {
      await openFolder(F_CONTRACTS, [file('a.pdf')]);
      await click('button.open-trash');
      http.expectOne((r) => r.url === trashUrl).flush(page([]));
      await settle();

      await click('button.back-to-folders');
      await flushFiles(F_CONTRACTS, [file('a.pdf'), file('restauré.pdf')]);

      expect(el.querySelector('.trash-title')).toBeNull();
      expect(all('tbody tr')).toHaveLength(2);
    });
  });

  // -------------------------------------------------------------------------------------------------
  describe('translations and reading direction', () => {
    it.each([
      ['fr', fr],
      ['en', en],
      ['ar', ar],
    ])('%s has the management messages with the parameters they need', (_code, lang) => {
      expect(lang.documents.trash.restored).toContain('{{folder}}');
      expect(lang.documents.trash.restoredRenamed).toContain('{{folder}}');
    });

    it('mirrors the management screen in Arabic and keeps the file name in the right order', async () => {
      await TestBed.inject(LanguageService).use('ar');
      await openFolder(F_CONTRACTS, [file('عقد الرحلة.pdf')]);

      expect(document.documentElement.dir).toBe('rtl');
      expect(text('button.new-folder')).toBe(ar.documents.folder.newSub);
      expect(text('td.name .file-stem')).toBe('عقد الرحلة');
      expect(el.querySelector('td.name .file-ext')?.getAttribute('dir')).toBe('ltr');
      await click('button.rename', rowOf('عقد الرحلة.pdf'));
      expect(text('app-name-dialog .title')).toBe(ar.documents.file.rename.title);
    });
  });
});
