import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { WritableSignal, signal } from '@angular/core';
import { TestBed } from '@angular/core/testing';
import { Router, provideRouter } from '@angular/router';
import { RouterTestingHarness } from '@angular/router/testing';
import { provideTranslateService } from '@ngx-translate/core';
import { routes } from './app.routes';
import { AuthService, AuthState } from './core/auth/auth.service';
import { leaveWithUploads } from './features/documents/leave-guard';

/** Table des routes reelle : la garde de connexion passe avant celles des modules. */
describe('routes', () => {
  let state: WritableSignal<AuthState>;
  let login: ReturnType<typeof vi.fn<() => void>>;
  let http: HttpTestingController;

  beforeEach(() => {
    state = signal<AuthState>('authenticated');
    login = vi.fn<() => void>();
    TestBed.configureTestingModule({
      providers: [
        provideRouter(routes),
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        {
          provide: AuthService,
          useValue: {
            init: () => Promise.resolve(),
            state,
            login,
            retry: vi.fn(),
            logout: vi.fn(),
          },
        },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  async function navigate(url: string): Promise<boolean> {
    const harness = await RouterTestingHarness.create();
    return TestBed.inject(Router)
      .navigateByUrl(url)
      .then(
        (ok) => ok,
        () => false,
      )
      .finally(() => harness.fixture.destroy());
  }

  it('starts the login once and calls no API on a module route without session', async () => {
    state.set('unauthenticated');

    await navigate('/travel');

    expect(login).toHaveBeenCalled();
    http.expectNone('/api/v1/me/modules');
  });

  it('does not loop through the wildcard route without session', async () => {
    state.set('unauthenticated');

    await navigate('/unknown/page');

    expect(login.mock.calls.length).toBeLessThan(5);
  });

  it('redirects every application route to the unavailable page when the provider is down', async () => {
    state.set('unavailable');

    await navigate('/mice');

    expect(TestBed.inject(Router).url).toBe('/connexion-indisponible');
  });

  it.each(['/connexion-indisponible', '/acces-refuse'])(
    'opens the public page %s without session',
    async (url) => {
      state.set('unauthenticated');

      await navigate(url);

      expect(TestBed.inject(Router).url).toBe(url);
      expect(login).not.toHaveBeenCalled();
    },
  );

  it('sends /administration/utilisateurs typed by hand back home without user.manage', async () => {
    const done = navigate('/administration/utilisateurs');
    await new Promise((resolve) => setTimeout(resolve));
    http.expectOne('/api/v1/me').flush({
      id: 'u',
      email: 'sales@example.test',
      fullName: 'Sales User',
      agency: { id: 'a', name: 'Agence Test' },
      roles: ['SALES'],
      permissions: ['identity.read'],
    });
    await done;

    expect(TestBed.inject(Router).url).toBe('/');
    http.expectNone('/api/v1/users');
  });

  it('sends /administration/identite-visuelle typed by hand back home without settings.manage', async () => {
    const done = navigate('/administration/identite-visuelle');
    await new Promise((resolve) => setTimeout(resolve));
    http.expectOne('/api/v1/me').flush({
      id: 'u',
      email: 'accountant@example.test',
      fullName: 'Accountant User',
      agency: { id: 'a', name: 'Agence Test' },
      roles: ['ACCOUNTANT'],
      permissions: ['identity.read', 'audit.read'],
    });
    await done;

    expect(TestBed.inject(Router).url).toBe('/');
    // L'ecran n'est pas charge : aucune lecture de l'identite visuelle
    http.expectNone('/api/v1/me/branding');
  });

  it('opens /administration/identite-visuelle with settings.manage', async () => {
    const done = navigate('/administration/identite-visuelle');
    await new Promise((resolve) => setTimeout(resolve));
    http.expectOne('/api/v1/me').flush({
      id: 'u',
      email: 'manager@example.test',
      fullName: 'Manager User',
      agency: { id: 'a', name: 'Agence Test' },
      roles: ['MANAGER'],
      permissions: ['settings.manage'],
    });
    await done;
    await new Promise((resolve) => setTimeout(resolve));

    expect(TestBed.inject(Router).url).toBe('/administration/identite-visuelle');
    http.expectOne('/api/v1/me/branding').flush({
      primary: null,
      primaryText: null,
      secondary: null,
      secondaryText: null,
      logoVersion: null,
    });
  });

  it.each(['/customers/new', '/travelers/new', '/requests/new'])(
    'sends %s typed by hand back home without crm.write',
    async (url) => {
      const done = navigate(url);
      await new Promise((resolve) => setTimeout(resolve));
      http.expectOne('/api/v1/me').flush({
        id: 'u',
        email: 'reader@example.test',
        fullName: 'Reader User',
        agency: { id: 'a', name: 'Agence Test' },
        roles: ['ACCOUNTANT'],
        permissions: ['identity.read'],
      });
      await done;

      expect(TestBed.inject(Router).url).toBe('/');
      http.expectNone((r) => r.url.startsWith('/api/v1/customers'));
      http.expectNone((r) => r.url.startsWith('/api/v1/travelers'));
      http.expectNone((r) => r.url.startsWith('/api/v1/requests'));
    },
  );

  it('sends /suppliers/new typed by hand back home without supplier.write', async () => {
    const done = navigate('/suppliers/new');
    await new Promise((resolve) => setTimeout(resolve));
    // Comptable : crm.write ne donne pas l'ecriture fournisseurs.
    http.expectOne('/api/v1/me').flush({
      id: 'u',
      email: 'accountant@example.test',
      fullName: 'Accountant User',
      agency: { id: 'a', name: 'Agence Test' },
      roles: ['ACCOUNTANT'],
      permissions: ['crm.write', 'identity.read'],
    });
    await done;

    expect(TestBed.inject(Router).url).toBe('/');
    http.expectNone((r) => r.url.startsWith('/api/v1/suppliers'));
  });

  it.each([
    '/suppliers',
    '/documents',
    '/documents?folder=0190a1b2-0000-7000-8000-0000000000f1',
    '/products/0190a1b2-0000-7000-8000-0000000000b1',
    '/requests',
    '/requests?view=list',
    '/requests/0190a1b2-0000-7000-8000-0000000000a1',
  ])('opens %s without any module subscription', async (url) => {
    const done = navigate(url);
    await new Promise((resolve) => setTimeout(resolve));
    await done;
    await new Promise((resolve) => setTimeout(resolve));

    expect(TestBed.inject(Router).url).toBe(url);
    http.expectNone('/api/v1/me/modules');
    // Appels de la page, annules a sa destruction par navigate().
    http.match((r) => r.url.startsWith('/api/v1/'));
  });

  it('opens the customer list without any module subscription', async () => {
    const done = navigate('/customers');
    await new Promise((resolve) => setTimeout(resolve));
    await done;
    await new Promise((resolve) => setTimeout(resolve));

    expect(TestBed.inject(Router).url).toBe('/customers');
    http.expectNone('/api/v1/me/modules');
    // Appels de la liste, annules a la destruction de la page par navigate().
    http.match('/api/v1/team');
    http.match((r) => r.url === '/api/v1/customers');
  });

  it.each(['documents', 'customers/:id', 'travelers/:id'])(
    'guards the exit of /%s: an upload in progress is never lost without a question',
    (path) => {
      const app = routes.find((route) => route.path === '' && route.children);
      const route = app?.children?.find((child) => child.path === path);

      expect(route?.canDeactivate).toEqual([leaveWithUploads]);
    },
  );

  it('does not guard the exit of the other screens', () => {
    const app = routes.find((route) => route.path === '' && route.children);
    const guarded = (app?.children ?? [])
      .filter((child) => child.canDeactivate !== undefined)
      .map((child) => child.path);

    expect(guarded).toEqual(['customers/:id', 'travelers/:id', 'documents']);
  });

  it('opens an enabled module once signed in', async () => {
    const done = navigate('/travel');
    await new Promise((resolve) => setTimeout(resolve));
    http.expectOne('/api/v1/me/modules').flush({ modules: ['TRAVEL'] });
    await done;

    expect(TestBed.inject(Router).url).toBe('/travel');
  });
});
