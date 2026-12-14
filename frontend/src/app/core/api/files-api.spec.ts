import {
  HttpBackend,
  HttpXhrBackend,
  provideHttpClient,
  withInterceptors,
  withXhr,
} from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { XhrFactory } from '@angular/common';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom, toArray } from 'rxjs';
import { AuthSession } from '../auth/auth-session';
import { authTokenInterceptor } from '../http/auth-token.interceptor';
import {
  FILE_STATUSES,
  FileResponse,
  FilesApi,
  UploadEvent,
  fileNameHeader,
  isFileStatus,
} from './files-api';

const BASE = '/api/v1/files';
const CUSTOMER = '0190a1b2-0000-7000-8000-0000000000c1';
const FOLDER = '0190a1b2-0000-7000-8000-0000000000f1';
const FOLDER_2 = '0190a1b2-0000-7000-8000-0000000000f2';
const FILE_ID = '0190a1b2-0000-7000-8000-0000000000a1';

const CREATED: FileResponse = {
  id: FILE_ID,
  folderId: FOLDER,
  name: 'passeport.pdf',
  contentType: 'application/pdf',
  size: 1234,
  status: 'PENDING',
  scanSignature: null,
  scannedAt: null,
  sensitive: false,
  sha256: null,
  createdAt: '2026-12-13T10:00:00Z',
  createdBy: '0190a1b2-0000-7000-8000-000000000001',
  version: 0,
  deletedAt: null,
  deletedBy: null,
};

/** Decode un en-tete RFC 5987, comme le fait FileNames.fromHeader cote serveur. */
function decodeHeader(value: string): string {
  const prefix = "UTF-8''";
  expect(value.startsWith(prefix)).toBe(true);
  const encoded = value.slice(prefix.length);
  // Seulement de l'ASCII imprimable : un en-tete HTTP ne transporte rien d'autre de fiable
  expect(encoded).toMatch(/^[\x21-\x7e]*$/);
  return decodeURIComponent(encoded);
}

describe('fileNameHeader (RFC 5987)', () => {
  it.each([
    ['rapport.pdf', "UTF-8''rapport.pdf"],
    ['mon fichier.pdf', "UTF-8''mon%20fichier.pdf"],
    ['sans titre (2).pdf', "UTF-8''sans%20titre%20%282%29.pdf"],
    ["l'été.png", "UTF-8''l%27%C3%A9t%C3%A9.png"],
    ['a*b.txt', "UTF-8''a%2Ab.txt"],
    ['"citation".txt', "UTF-8''%22citation%22.txt"],
    ['100%.csv', "UTF-8''100%25.csv"],
  ])('encodes %s', (name, expected) => {
    expect(fileNameHeader(name)).toBe(expected);
    expect(decodeHeader(fileNameHeader(name))).toBe(name);
  });

  it('encodes an Arabic name in percent-encoded UTF-8, ASCII only', () => {
    const name = 'جواز السفر.pdf';
    const header = fileNameHeader(name);
    expect(header).toBe("UTF-8''%D8%AC%D9%88%D8%A7%D8%B2%20%D8%A7%D9%84%D8%B3%D9%81%D8%B1.pdf");
    expect(decodeHeader(header)).toBe(name);
  });

  it('keeps a name with invisible direction marks intact once decoded', () => {
    const name = 'passeport‏-علي.pdf';
    expect(decodeHeader(fileNameHeader(name))).toBe(name);
  });
});

describe('FilesApi', () => {
  let api: FilesApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(FilesApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('opens the space of a customer, of a traveler and the internal space', () => {
    void firstValueFrom(api.folders({ type: 'customer', id: CUSTOMER }));
    expect(http.expectOne(`${BASE}/workspaces/customer/${CUSTOMER}/folders`).request.method).toBe(
      'GET',
    );

    void firstValueFrom(api.folders({ type: 'traveler', id: CUSTOMER }));
    http.expectOne(`${BASE}/workspaces/traveler/${CUSTOMER}/folders`).flush([]);

    void firstValueFrom(api.folders({ type: 'internal', id: null }));
    http.expectOne(`${BASE}/workspaces/internal/folders`).flush([]);
  });

  it('lists a folder by name, 25 per page, from page 0 by default', () => {
    void firstValueFrom(api.list(FOLDER));
    const req = http.expectOne((r) => r.url === `${BASE}/folders/${FOLDER}/files`);
    expect(req.request.method).toBe('GET');
    expect(req.request.params.toString()).toBe('page=0&size=25&sort=name');
    req.flush({ items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 });
  });

  it('sends the page, the size and the sort', () => {
    void firstValueFrom(api.list(FOLDER, { page: 2, size: 50, sort: '-createdAt' }));
    const req = http.expectOne((r) => r.url === `${BASE}/folders/${FOLDER}/files`);
    expect(req.request.params.get('page')).toBe('2');
    expect(req.request.params.get('size')).toBe('50');
    expect(req.request.params.get('sort')).toBe('-createdAt');
    req.flush({});
  });

  it('reads a file, the usage, and asks a new scan with POST', () => {
    void firstValueFrom(api.get(FILE_ID));
    expect(http.expectOne(`${BASE}/files/${FILE_ID}`).request.method).toBe('GET');

    void firstValueFrom(api.usage());
    expect(http.expectOne(`${BASE}/usage`).request.method).toBe('GET');

    void firstValueFrom(api.rescan(FILE_ID));
    const rescan = http.expectOne(`${BASE}/files/${FILE_ID}/rescan`);
    expect(rescan.request.method).toBe('POST');
    expect(rescan.request.body).toBeNull();
  });

  it('downloads the content as a blob', async () => {
    const done = firstValueFrom(api.download(FILE_ID));
    const req = http.expectOne(`${BASE}/files/${FILE_ID}/content`);
    expect(req.request.method).toBe('GET');
    expect(req.request.responseType).toBe('blob');
    req.flush(new Blob(['contenu'], { type: 'application/pdf' }));
    expect((await done).size).toBe(7);
  });

  describe('folders: create, rename, move, delete', () => {
    it('creates a folder at the root of each kind of space', () => {
      void firstValueFrom(api.createFolder({ type: 'customer', id: CUSTOMER }, 'Visas 2027'));
      const customer = http.expectOne(`${BASE}/workspaces/customer/${CUSTOMER}/folders`);
      expect(customer.request.method).toBe('POST');
      expect(customer.request.body).toEqual({ name: 'Visas 2027' });

      void firstValueFrom(api.createFolder({ type: 'internal', id: null }, 'مستندات'));
      const internal = http.expectOne(`${BASE}/workspaces/internal/folders`);
      expect(internal.request.method).toBe('POST');
      expect(internal.request.body).toEqual({ name: 'مستندات' });
    });

    it('creates a subfolder, renames, moves to a folder or to the root, and deletes', () => {
      void firstValueFrom(api.createSubfolder(FOLDER, 'Photos'));
      const created = http.expectOne(`${BASE}/folders/${FOLDER}/folders`);
      expect(created.request.method).toBe('POST');
      expect(created.request.body).toEqual({ name: 'Photos' });

      void firstValueFrom(api.renameFolder(FOLDER, 'Images'));
      const renamed = http.expectOne(`${BASE}/folders/${FOLDER}`);
      expect(renamed.request.method).toBe('PATCH');
      expect(renamed.request.body).toEqual({ name: 'Images' });

      void firstValueFrom(api.moveFolder(FOLDER, FOLDER_2));
      const moved = http.expectOne(`${BASE}/folders/${FOLDER}/move`);
      expect(moved.request.method).toBe('POST');
      expect(moved.request.body).toEqual({ parentId: FOLDER_2 });

      // Racine de l'espace : parentId nul (jamais absent ni vide)
      void firstValueFrom(api.moveFolder(FOLDER, null));
      expect(http.expectOne(`${BASE}/folders/${FOLDER}/move`).request.body).toEqual({
        parentId: null,
      });

      void firstValueFrom(api.deleteFolder(FOLDER));
      const deleted = http.expectOne(`${BASE}/folders/${FOLDER}`);
      expect(deleted.request.method).toBe('DELETE');
    });
  });

  describe('files: rename, move, trash, restore', () => {
    it('renames with PATCH and the new name in the body, never in the URL', () => {
      void firstValueFrom(api.renameFile(FILE_ID, 'عقد الرحلة.pdf'));
      const req = http.expectOne(`${BASE}/files/${FILE_ID}`);
      expect(req.request.method).toBe('PATCH');
      expect(req.request.body).toEqual({ name: 'عقد الرحلة.pdf' });
      expect(req.request.urlWithParams).not.toContain('pdf');
    });

    it('moves with POST and the target folder in the body', () => {
      void firstValueFrom(api.moveFile(FILE_ID, FOLDER_2));
      const req = http.expectOne(`${BASE}/files/${FILE_ID}/move`);
      expect(req.request.method).toBe('POST');
      expect(req.request.body).toEqual({ folderId: FOLDER_2 });
    });

    it('puts a file in the trash with DELETE', () => {
      void firstValueFrom(api.deleteFile(FILE_ID));
      const req = http.expectOne(`${BASE}/files/${FILE_ID}`);
      expect(req.request.method).toBe('DELETE');
    });

    it('restores a file and returns the folder it went back to', async () => {
      const done = firstValueFrom(api.restoreFile(FILE_ID));
      const req = http.expectOne(`${BASE}/files/${FILE_ID}/restore`);
      expect(req.request.method).toBe('POST');
      expect(req.request.body).toBeNull();
      const body = {
        file: CREATED,
        folder: {
          id: FOLDER,
          parentId: null,
          name: 'MISC',
          systemKey: 'MISC',
          sensitive: false,
          version: 0,
        },
        renamed: true,
      };
      req.flush(body);
      expect(await done).toEqual(body);
    });

    it('reads the trash of each kind of space, 25 per page from page 0', () => {
      void firstValueFrom(api.trash({ type: 'customer', id: CUSTOMER }));
      const customer = http.expectOne(
        (r) => r.url === `${BASE}/workspaces/customer/${CUSTOMER}/trash`,
      );
      expect(customer.request.method).toBe('GET');
      expect(customer.request.params.toString()).toBe('page=0&size=25');
      customer.flush({});

      void firstValueFrom(api.trash({ type: 'traveler', id: CUSTOMER }, { page: 3, size: 10 }));
      const traveler = http.expectOne(
        (r) => r.url === `${BASE}/workspaces/traveler/${CUSTOMER}/trash`,
      );
      expect(traveler.request.params.toString()).toBe('page=3&size=10');
      traveler.flush({});

      void firstValueFrom(api.trash({ type: 'internal', id: null }));
      http.expectOne((r) => r.url === `${BASE}/workspaces/internal/trash`).flush({});
    });
  });

  describe('upload', () => {
    it('sends the file itself as an octet-stream body, never a multipart form', () => {
      const file = new File(['%PDF-1.7'], 'passeport.pdf', { type: 'application/pdf' });
      void firstValueFrom(api.upload(FOLDER, file));

      const req = http.expectOne(`${BASE}/folders/${FOLDER}/files`);
      expect(req.request.method).toBe('POST');
      expect(req.request.body).toBe(file);
      expect(req.request.body).not.toBeInstanceOf(FormData);
      // Le type annonce par le fichier (application/pdf) n'est jamais celui de la requete
      expect(req.request.headers.get('Content-Type')).toBe('application/octet-stream');
      expect(req.request.headers.get('X-File-Name')).toBe("UTF-8''passeport.pdf");
      expect(req.request.reportProgress).toBe(true);
      req.flush(CREATED, { status: 201, statusText: 'Created' });
    });

    it.each([
      'جواز السفر.pdf',
      'mon fichier (copie).pdf',
      'l\'été "final".png',
      'a*b.txt',
      'عقد Atlas 2026.docx',
    ])('encodes the name %s in X-File-Name so that it decodes to the same name', (name) => {
      const file = new File(['x'], name);
      void firstValueFrom(api.upload(FOLDER, file));
      const req = http.expectOne(`${BASE}/folders/${FOLDER}/files`);
      expect(decodeHeader(req.request.headers.get('X-File-Name')!)).toBe(name);
      req.flush(CREATED, { status: 201, statusText: 'Created' });
    });

    it('never puts the name of the file in the URL or in the parameters', () => {
      const file = new File(['x'], 'passeport-karim.pdf');
      void firstValueFrom(api.upload(FOLDER, file));
      const req = http.expectOne(`${BASE}/folders/${FOLDER}/files`);
      expect(req.request.urlWithParams).not.toContain('passeport');
      expect(req.request.urlWithParams).not.toContain('karim');
      req.flush(CREATED, { status: 201, statusText: 'Created' });
    });

    it('emits the progress, then the created file; the transport events are not forwarded', async () => {
      const events = firstValueFrom(api.upload(FOLDER, new File(['x'], 'a.pdf')).pipe(toArray()));
      const req = http.expectOne(`${BASE}/folders/${FOLDER}/files`);
      req.event({ type: 1, loaded: 50, total: 200 }); // HttpEventType.UploadProgress
      req.event({ type: 1, loaded: 200, total: 200 });
      req.flush(CREATED, { status: 201, statusText: 'Created' });

      expect(await events).toEqual<UploadEvent[]>([
        { kind: 'progress', loaded: 50, total: 200 },
        { kind: 'progress', loaded: 200, total: 200 },
        { kind: 'done', file: CREATED },
      ]);
    });

    it('aborts the request when the subscriber leaves (cancel)', () => {
      const subscription = api.upload(FOLDER, new File(['x'], 'a.pdf')).subscribe();
      const req = http.expectOne(`${BASE}/folders/${FOLDER}/files`);
      subscription.unsubscribe();
      expect(req.cancelled).toBe(true);
    });

    it('propagates the error of the server untouched', async () => {
      const result = firstValueFrom(api.upload(FOLDER, new File(['x'], 'a.svg'))).catch(
        (error: unknown) => error,
      );
      http
        .expectOne(`${BASE}/folders/${FOLDER}/files`)
        .flush(
          { type: 'urn:agencysuite:problem:file-type-rejected', reason: 'NOT_ALLOWED' },
          { status: 415, statusText: 'Unsupported Media Type' },
        );
      expect(((await result) as { status: number }).status).toBe(415);
    });
  });

  it('knows the backend file statuses', () => {
    expect(FILE_STATUSES).toEqual(['UPLOADING', 'PENDING', 'CLEAN', 'INFECTED', 'SCAN_FAILED']);
    expect(isFileStatus('CLEAN')).toBe(true);
    expect(isFileStatus('QUARANTINED')).toBe(false);
  });
});

/**
 * Faux XMLHttpRequest : seul moyen de verifier, avec le vrai HttpXhrBackend et les vrais intercepteurs, que
 * la progression d'envoi est rapportee et que l'annulation abandonne l'envoi (le backend de test remplace
 * le transport, il ne le prouve pas).
 */
class FakeXhr {
  static instances: FakeXhr[] = [];
  readonly DONE = 4;
  readyState = 0;
  status = 0;
  statusText = '';
  response: unknown = null;
  responseText = '';
  responseURL = '';
  responseType = '';
  withCredentials = false;
  timeout = 0;
  method = '';
  url = '';
  body: unknown = null;
  aborted = false;
  readonly headers = new Map<string, string>();
  private readonly listeners = new Map<string, Set<(event: unknown) => void>>();
  private readonly uploadListeners = new Map<string, Set<(event: unknown) => void>>();
  readonly upload = {
    addEventListener: (type: string, fn: (event: unknown) => void) =>
      add(this.uploadListeners, type, fn),
    removeEventListener: (type: string, fn: (event: unknown) => void) =>
      this.uploadListeners.get(type)?.delete(fn),
  };

  constructor() {
    FakeXhr.instances.push(this);
  }

  open(method: string, url: string): void {
    this.method = method;
    this.url = url;
  }
  setRequestHeader(name: string, value: string): void {
    this.headers.set(name.toLowerCase(), value);
  }
  send(body: unknown): void {
    this.body = body;
    this.readyState = 1;
  }
  abort(): void {
    this.aborted = true;
    this.readyState = this.DONE;
  }
  getAllResponseHeaders(): string {
    return '';
  }
  addEventListener(type: string, fn: (event: unknown) => void): void {
    add(this.listeners, type, fn);
  }
  removeEventListener(type: string, fn: (event: unknown) => void): void {
    this.listeners.get(type)?.delete(fn);
  }

  /** Progression d'envoi. */
  progress(loaded: number, total: number): void {
    for (const fn of this.uploadListeners.get('progress') ?? []) {
      fn({ loaded, total, lengthComputable: true });
    }
  }
  /** Reponse du serveur (JSON). */
  respond(status: number, body: unknown): void {
    this.readyState = this.DONE;
    this.status = status;
    this.statusText = status === 201 ? 'Created' : 'Error';
    this.response = JSON.stringify(body);
    for (const fn of this.listeners.get('load') ?? []) {
      fn({});
    }
  }
}

function add(
  map: Map<string, Set<(event: unknown) => void>>,
  type: string,
  fn: (event: unknown) => void,
): void {
  map.set(type, (map.get(type) ?? new Set()).add(fn));
}

describe('FilesApi over the XHR backend (the one of the application)', () => {
  let api: FilesApi;

  beforeEach(() => {
    FakeXhr.instances = [];
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(withXhr(), withInterceptors([authTokenInterceptor])),
        { provide: XhrFactory, useValue: { build: () => new FakeXhr() } },
      ],
    });
    TestBed.inject(AuthSession).connect({ accessToken: () => 'token-fictif', startLogin: vi.fn() });
    api = TestBed.inject(FilesApi);
  });

  it('is served by the XHR backend', () => {
    expect(TestBed.inject(HttpBackend)).toBeInstanceOf(HttpXhrBackend);
  });

  it('reports the upload progress and then the created file', async () => {
    const file = new File(['x'.repeat(100)], 'passeport.pdf');
    const events: UploadEvent[] = [];
    const finished = new Promise<void>((resolve) =>
      api.upload(FOLDER, file).subscribe({ next: (e) => events.push(e), complete: resolve }),
    );

    const xhr = FakeXhr.instances[0];
    expect(xhr.method).toBe('POST');
    expect(xhr.url).toBe(`${BASE}/folders/${FOLDER}/files`);
    // L'intercepteur existant s'applique a l'envoi (URL /api/ : jeton ; jamais ailleurs)
    expect(xhr.headers.get('authorization')).toBe('Bearer token-fictif');
    expect(xhr.headers.get('content-type')).toBe('application/octet-stream');
    expect(xhr.headers.get('x-file-name')).toBe("UTF-8''passeport.pdf");
    expect(xhr.body).toBe(file);

    xhr.progress(40, 100);
    xhr.progress(100, 100);
    xhr.respond(201, CREATED);
    await finished;

    expect(events).toEqual<UploadEvent[]>([
      { kind: 'progress', loaded: 40, total: 100 },
      { kind: 'progress', loaded: 100, total: 100 },
      { kind: 'done', file: CREATED },
    ]);
  });

  it('aborts the XMLHttpRequest when the upload is cancelled', () => {
    const subscription = api.upload(FOLDER, new File(['x'], 'a.pdf')).subscribe();
    const xhr = FakeXhr.instances[0];
    expect(xhr.aborted).toBe(false);

    subscription.unsubscribe();

    expect(xhr.aborted).toBe(true);
  });
});
