import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Component } from '@angular/core';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import fr from '../../../../public/i18n/fr.json';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import { registerAppLocales } from '../../core/i18n/locale-data';
import { DocumentsPage } from './documents-page';
import { leaveWithUploads } from './leave-guard';

@Component({ template: '<p class="elsewhere">ailleurs</p>' })
class Elsewhere {}

const BASE = '/api/v1/files';
const ME = '0190a1b2-0000-7000-8000-000000000001';
const AGENCY = '0190a1b2-0000-7000-8000-0000000000f1';
const TEMPLATES = '0190a1b2-0000-7000-8000-0000000000f2';

describe('DocumentsPage (internal documents of the agency)', () => {
  let http: HttpTestingController;
  let harness: RouterTestingHarness;
  let el: HTMLElement;

  // Les dates des fichiers (formatDate, voir core/i18n/date-time.ts) ont besoin des donnees de langue de l'application
  beforeAll(() => registerAppLocales());

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([
          // Meme garde de sortie que la vraie route (app.routes.ts)
          { path: 'documents', component: DocumentsPage, canDeactivate: [leaveWithUploads] },
          { path: 'elsewhere', component: Elsewhere },
        ]),
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        {
          provide: CurrentUserService,
          useValue: { profile: signal({ id: ME }), has: () => false },
        },
      ],
    });
    TestBed.inject(TranslateService).setTranslation('fr', fr);
    TestBed.inject(LanguageService).use('fr');
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  async function open(url: string): Promise<void> {
    harness = await RouterTestingHarness.create();
    await harness.navigateByUrl(url);
    el = harness.routeNativeElement!;
    http.expectOne('/api/v1/team').flush([]);
    http.expectOne(`${BASE}/workspaces/internal/folders`).flush([
      {
        id: AGENCY,
        parentId: null,
        name: 'AGENCY',
        systemKey: 'AGENCY',
        sensitive: false,
        version: 0,
      },
      {
        id: TEMPLATES,
        parentId: null,
        name: 'TEMPLATES',
        systemKey: 'TEMPLATES',
        sensitive: false,
        version: 0,
      },
    ]);
    http
      .expectOne(`${BASE}/usage`)
      .flush({ usedBytes: 0, quotaBytes: 1024 * 1024, maxFileBytes: 1024 * 1024 });
    await harness.fixture.whenStable();
    harness.detectChanges();
  }

  it('shows the title and the internal space, with its standard folders', async () => {
    await open('/documents');

    expect(el.querySelector('h1')?.textContent?.trim()).toBe(fr.documents.title);
    expect(el.querySelector('.crumb-current')?.textContent?.trim()).toBe(
      fr.documents.workspace.internal,
    );
    expect(
      Array.from(el.querySelectorAll('.folder-link .folder-name')).map((e) =>
        e.textContent?.trim(),
      ),
    ).toEqual([fr.documents.systemFolder.AGENCY, fr.documents.systemFolder.TEMPLATES]);
  });

  it('opens the folder given by the URL parameter', async () => {
    await open(`/documents?folder=${TEMPLATES}`);
    http
      .expectOne((r) => r.method === 'GET' && r.url === `${BASE}/folders/${TEMPLATES}/files`)
      .flush({ items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 });
    await harness.fixture.whenStable();
    harness.detectChanges();

    expect(el.querySelector('.crumb-current')?.textContent?.trim()).toBe(
      fr.documents.systemFolder.TEMPLATES,
    );
    expect(el.querySelector('button.upload')).not.toBeNull();
  });

  describe('leaving the screen (exit guard of the route)', () => {
    const uploadUrl = `${BASE}/folders/${TEMPLATES}/files`;
    const settle = async () => {
      await harness.fixture.whenStable();
      harness.detectChanges();
    };
    /** Pendant que la navigation attend la reponse de l'utilisateur, l'ecran n'est jamais « stable » (le routeur est occupe). */
    const tick = async () => {
      await new Promise((resolve) => setTimeout(resolve));
      harness.detectChanges();
      await new Promise((resolve) => setTimeout(resolve));
      harness.detectChanges();
    };

    /** Ouvre le dossier Modeles et y depose un fichier : l'envoi reste en cours (sans reponse). */
    async function startUpload() {
      await open(`/documents?folder=${TEMPLATES}`);
      http
        .expectOne((r) => r.method === 'GET' && r.url === uploadUrl)
        .flush({ items: [], page: 0, size: 25, totalElements: 0, totalPages: 0 });
      await settle();
      const input = el.querySelector('input.file-input') as HTMLInputElement;
      Object.defineProperty(input, 'files', {
        value: [new File(['x'.repeat(8)], 'modele.pdf')],
        configurable: true,
      });
      input.dispatchEvent(new Event('change'));
      await settle();
      return http.expectOne((r) => r.method === 'POST' && r.url === uploadUrl);
    }

    it('leaves without any question when nothing is being uploaded', async () => {
      await open('/documents');

      const done = await TestBed.inject(Router).navigateByUrl('/elsewhere');

      expect(done).toBe(true);
      expect(TestBed.inject(Router).url).toBe('/elsewhere');
    });

    it('asks in the dialog of the application, and the navigation waits for the answer', async () => {
      const upload = await startUpload();

      const navigation = TestBed.inject(Router).navigateByUrl('/elsewhere');
      await tick();

      expect(TestBed.inject(Router).url).toBe(`/documents?folder=${TEMPLATES}`);
      expect(el.querySelector('app-confirm-dialog .title')?.textContent?.trim()).toBe(
        fr.documents.leave.title,
      );

      // « Rester ici » : on reste, l'envoi continue
      (el.querySelector('app-confirm-dialog button.cancel') as HTMLElement).click();
      await tick();
      expect(await navigation).toBe(false);
      expect(TestBed.inject(Router).url).toBe(`/documents?folder=${TEMPLATES}`);
      expect(upload.cancelled).toBe(false);
      expect(el.querySelector('app-confirm-dialog')).toBeNull();

      // L'envoi n'a pas de reponse dans ce test : on l'abandonne avec l'ecran
      harness.fixture.destroy();
      http.match(() => true);
    });

    it('cancels the uploads cleanly when the user confirms, and then leaves', async () => {
      const upload = await startUpload();

      const navigation = TestBed.inject(Router).navigateByUrl('/elsewhere');
      await tick();
      (el.querySelector('app-confirm-dialog button.confirm') as HTMLElement).click();
      await tick();

      expect(await navigation).toBe(true);
      expect(TestBed.inject(Router).url).toBe('/elsewhere');
      expect(upload.cancelled).toBe(true);
    });

    it('does not ask when only the scan is pending', async () => {
      await open(`/documents?folder=${TEMPLATES}`);
      http
        .expectOne((r) => r.method === 'GET' && r.url === uploadUrl)
        .flush({
          items: [
            {
              id: '0190a1b2-0000-7000-8000-0000000000a1',
              folderId: TEMPLATES,
              name: 'modele.pdf',
              contentType: 'application/pdf',
              size: 8,
              status: 'PENDING',
              scanSignature: null,
              scannedAt: null,
              sensitive: false,
              sha256: null,
              createdAt: '2026-12-14T10:00:00Z',
              createdBy: ME,
              version: 0,
              deletedAt: null,
              deletedBy: null,
            },
          ],
          page: 0,
          size: 25,
          totalElements: 1,
          totalPages: 1,
        });
      await settle();

      const done = await TestBed.inject(Router).navigateByUrl('/elsewhere');

      expect(done).toBe(true);
      expect(el.querySelector('app-confirm-dialog')).toBeNull();
    });
  });
});
