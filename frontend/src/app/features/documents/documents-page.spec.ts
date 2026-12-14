import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import fr from '../../../../public/i18n/fr.json';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import { DocumentsPage } from './documents-page';

const BASE = '/api/v1/files';
const ME = '0190a1b2-0000-7000-8000-000000000001';
const AGENCY = '0190a1b2-0000-7000-8000-0000000000f1';
const TEMPLATES = '0190a1b2-0000-7000-8000-0000000000f2';

describe('DocumentsPage (internal documents of the agency)', () => {
  let http: HttpTestingController;
  let harness: RouterTestingHarness;
  let el: HTMLElement;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([{ path: 'documents', component: DocumentsPage }]),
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
});
