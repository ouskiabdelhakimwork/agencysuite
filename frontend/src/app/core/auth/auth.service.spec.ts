import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideTranslateService } from '@ngx-translate/core';
import { OAuthService } from 'angular-oauth2-oidc';
import { AppConfig, AppConfigError, AppConfigService } from '../config/app-config';
import { LanguageService } from '../i18n/language.service';
import { ModuleAccessService } from '../modules/module-access.service';
import { AuthService } from './auth.service';
import { CurrentUserService } from './current-user.service';

const PROFILE = {
  id: '0190a1b2-0000-7000-8000-000000000001',
  email: 'test.user@example.test',
  fullName: 'Test User',
  agency: { id: '0190a1b2-0000-7000-8000-000000000002', name: 'Agence Test' },
  roles: ['MANAGER'],
  permissions: ['quote.read'],
};

/** Identite visuelle d'une agence qui n'a rien personnalise (GET /api/v1/me/branding). */
const PRODUCT_BRANDING = {
  primary: null,
  primaryText: null,
  secondary: null,
  secondaryText: null,
  logoVersion: null,
};

/** Contenu de config.json (emetteur distinct de la valeur locale : il vient bien du fichier). */
const CONFIG: AppConfig = {
  oidc: {
    issuer: 'https://auth.example.test/realms/agencysuite',
    clientId: 'agencysuite-frontend',
  },
};

/** Lecture de config.json simulee (le service reel est teste dans app-config.spec.ts). */
function fakeConfig() {
  return {
    load: vi.fn<() => Promise<AppConfig>>().mockResolvedValue(CONFIG),
    reload: vi.fn<() => Promise<AppConfig>>().mockResolvedValue(CONFIG),
  };
}

/** Bibliotheque OIDC simulee : seules les methodes utilisees par AuthService. */
function fakeOAuth() {
  return {
    configure: vi.fn(),
    loadDiscoveryDocument: vi.fn().mockResolvedValue({}),
    tryLogin: vi.fn().mockResolvedValue(true),
    hasValidAccessToken: vi.fn().mockReturnValue(false),
    getAccessToken: vi.fn().mockReturnValue('access-token'),
    setupAutomaticSilentRefresh: vi.fn(),
    initCodeFlow: vi.fn(),
    logOut: vi.fn(),
  };
}

describe('AuthService', () => {
  let oauth: ReturnType<typeof fakeOAuth>;
  let config: ReturnType<typeof fakeConfig>;
  let http: HttpTestingController;

  beforeEach(() => {
    oauth = fakeOAuth();
    config = fakeConfig();
    TestBed.configureTestingModule({
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        { provide: OAuthService, useValue: oauth },
        { provide: AppConfigService, useValue: config },
      ],
    });
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => {
    http.verify();
    localStorage.clear();
    history.replaceState(null, '', '/');
  });

  describe('login event', () => {
    const LOGIN_EVENTS = '/api/v1/me/login-events';

    async function answerProfileAndModules(): Promise<void> {
      http.expectOne('/api/v1/me').flush(PROFILE);
      http.expectOne('/api/v1/me/modules').flush({ modules: [] });
      // L'identite visuelle est lue une fois le profil connu.
      await new Promise((resolve) => setTimeout(resolve));
      http.expectOne('/api/v1/me/branding').flush(PRODUCT_BRANDING);
    }

    it('reports a single login right after a successful login callback', async () => {
      history.replaceState(null, '', '/?state=abc&code=xyz&iss=x');
      oauth.hasValidAccessToken.mockReturnValue(true);
      const auth = TestBed.inject(AuthService);

      await auth.init();
      await auth.init();

      const event = http.expectOne(LOGIN_EVENTS);
      expect(event.request.method).toBe('POST');
      event.flush(null, { status: 204, statusText: 'No Content' });
      await answerProfileAndModules();
    });

    it('reports nothing on a reload with an already stored token', async () => {
      oauth.hasValidAccessToken.mockReturnValue(true);
      const auth = TestBed.inject(AuthService);

      await auth.init();

      http.expectNone(LOGIN_EVENTS);
      await answerProfileAndModules();
    });

    it('reports nothing when the login callback is rejected', async () => {
      history.replaceState(null, '', '/?state=abc&code=xyz');
      oauth.tryLogin.mockRejectedValue(new Error('invalid_nonce_in_state'));
      oauth.hasValidAccessToken.mockReturnValue(true);
      const auth = TestBed.inject(AuthService);

      await auth.init();

      http.expectNone(LOGIN_EVENTS);
      await answerProfileAndModules();
    });

    it('ignores a failed login report', async () => {
      history.replaceState(null, '', '/?state=abc&code=xyz');
      oauth.hasValidAccessToken.mockReturnValue(true);
      const auth = TestBed.inject(AuthService);

      await auth.init();
      http.expectOne(LOGIN_EVENTS).flush('boom', { status: 500, statusText: 'Server Error' });
      await answerProfileAndModules();

      expect(auth.state()).toBe('authenticated');
    });
  });

  it('is authenticated when discovery succeeds and a valid token exists', async () => {
    oauth.hasValidAccessToken.mockReturnValue(true);
    const auth = TestBed.inject(AuthService);
    expect(auth.state()).toBe('initializing');

    await auth.init();

    expect(auth.state()).toBe('authenticated');
    expect(config.load).toHaveBeenCalledTimes(1);
    expect(oauth.configure).toHaveBeenCalledWith(
      expect.objectContaining({
        issuer: 'https://auth.example.test/realms/agencysuite',
        clientId: 'agencysuite-frontend',
        responseType: 'code',
        scope: 'openid profile email organization',
      }),
    );
    expect(oauth.tryLogin).toHaveBeenCalled();
    expect(oauth.setupAutomaticSilentRefresh).toHaveBeenCalled();
    expect(auth.accessToken()).toBe('access-token');
    // Apres la connexion : profil et modules charges, puis l'identite visuelle de l'agence.
    http.expectOne('/api/v1/me').flush(PROFILE);
    http.expectOne('/api/v1/me/modules').flush({ modules: ['TRAVEL'] });
    await new Promise((resolve) => setTimeout(resolve));
    http.expectOne('/api/v1/me/branding').flush(PRODUCT_BRANDING);
  });

  describe('branding', () => {
    const BRANDING = {
      primary: '#1F5FAD',
      primaryText: '#FFFFFF',
      secondary: '#10213A',
      secondaryText: '#FFFFFF',
      logoVersion: null,
    };
    const settle = () => new Promise((resolve) => setTimeout(resolve));

    afterEach(() => document.documentElement.removeAttribute('style'));

    it('reads the agency colors once the profile is known, and applies them', async () => {
      oauth.hasValidAccessToken.mockReturnValue(true);
      const auth = TestBed.inject(AuthService);
      await auth.init();

      http.expectOne('/api/v1/me').flush(PROFILE);
      http.expectOne('/api/v1/me/modules').flush({ modules: [] });
      await settle();
      http.expectOne('/api/v1/me/branding').flush(BRANDING);
      await settle();

      expect(document.documentElement.style.getPropertyValue('--brand-secondary')).toBe('#10213A');
    });

    it('does not read it for an account the agency refuses', async () => {
      oauth.hasValidAccessToken.mockReturnValue(true);
      const auth = TestBed.inject(AuthService);
      await auth.init();

      http
        .expectOne('/api/v1/me')
        .flush(
          { type: 'urn:agencysuite:problem:access-denied' },
          { status: 403, statusText: 'Forbidden' },
        );
      http.expectOne('/api/v1/me/modules').flush({ modules: [] });
      await settle();

      http.expectNone('/api/v1/me/branding');
    });

    it('keeps the product theme, without breaking the sign-in, when the reading fails', async () => {
      oauth.hasValidAccessToken.mockReturnValue(true);
      const auth = TestBed.inject(AuthService);
      await auth.init();

      http.expectOne('/api/v1/me').flush(PROFILE);
      http.expectOne('/api/v1/me/modules').flush({ modules: [] });
      await settle();
      http.expectOne('/api/v1/me/branding').flush('boom', { status: 500, statusText: 'Error' });
      await settle();

      expect(auth.state()).toBe('authenticated');
      expect(document.documentElement.style.getPropertyValue('--brand-secondary')).toBe('');
    });

    it('goes back to the product theme at sign-out', async () => {
      oauth.hasValidAccessToken.mockReturnValue(true);
      const auth = TestBed.inject(AuthService);
      await auth.init();
      http.expectOne('/api/v1/me').flush(PROFILE);
      http.expectOne('/api/v1/me/modules').flush({ modules: [] });
      await settle();
      http.expectOne('/api/v1/me/branding').flush(BRANDING);
      await settle();
      expect(document.documentElement.style.getPropertyValue('--brand-primary')).toBe('#1F5FAD');

      auth.logout();

      expect(document.documentElement.style.getPropertyValue('--brand-primary')).toBe('');
      expect(document.documentElement.style.getPropertyValue('--brand-secondary')).toBe('');
    });
  });

  it('is unauthenticated without a valid token, and sends no API request', async () => {
    const auth = TestBed.inject(AuthService);

    await auth.init();

    expect(auth.state()).toBe('unauthenticated');
    expect(auth.accessToken()).toBeNull();
    expect(oauth.setupAutomaticSilentRefresh).not.toHaveBeenCalled();
    http.expectNone('/api/v1/me');
  });

  it('is unauthenticated when the login callback is rejected', async () => {
    oauth.tryLogin.mockRejectedValue(new Error('invalid_nonce_in_state'));
    const auth = TestBed.inject(AuthService);

    await expect(auth.init()).resolves.toBeUndefined();

    expect(auth.state()).toBe('unauthenticated');
  });

  it('is unavailable when discovery fails, and init() does not reject', async () => {
    oauth.loadDiscoveryDocument.mockRejectedValue(new Error('net::ERR_CONNECTION_REFUSED'));
    const auth = TestBed.inject(AuthService);

    await expect(auth.init()).resolves.toBeUndefined();

    expect(auth.state()).toBe('unavailable');
    expect(oauth.tryLogin).not.toHaveBeenCalled();
  });

  it('is unavailable when the configuration is missing or invalid, without contacting the provider', async () => {
    config.load.mockRejectedValue(new AppConfigError('oidc.issuer'));
    const auth = TestBed.inject(AuthService);

    await expect(auth.init()).resolves.toBeUndefined();

    expect(auth.state()).toBe('unavailable');
    expect(oauth.configure).not.toHaveBeenCalled();
    expect(oauth.loadDiscoveryDocument).not.toHaveBeenCalled();
    expect(oauth.tryLogin).not.toHaveBeenCalled();
  });

  it('initializes only once for parallel init() calls', async () => {
    const auth = TestBed.inject(AuthService);

    await Promise.all([auth.init(), auth.init()]);

    expect(config.load).toHaveBeenCalledTimes(1);
    expect(oauth.loadDiscoveryDocument).toHaveBeenCalledTimes(1);
  });

  it('retry() initializes again', async () => {
    oauth.loadDiscoveryDocument.mockRejectedValueOnce(new Error('down'));
    const auth = TestBed.inject(AuthService);
    await auth.init();
    expect(auth.state()).toBe('unavailable');

    await auth.retry();

    expect(oauth.loadDiscoveryDocument).toHaveBeenCalledTimes(2);
    expect(auth.state()).toBe('unauthenticated');
  });

  it('retry() reads the configuration again and uses the corrected file', async () => {
    config.load.mockRejectedValue(new AppConfigError('oidc.issuer'));
    const corrected: AppConfig = {
      oidc: {
        issuer: 'https://auth2.example.test/realms/agencysuite',
        clientId: 'agencysuite-frontend',
      },
    };
    config.reload.mockResolvedValue(corrected);
    const auth = TestBed.inject(AuthService);
    await auth.init();
    expect(auth.state()).toBe('unavailable');

    await auth.retry();

    expect(config.reload).toHaveBeenCalledTimes(1);
    expect(oauth.configure).toHaveBeenCalledWith(
      expect.objectContaining({ issuer: 'https://auth2.example.test/realms/agencysuite' }),
    );
    expect(auth.state()).toBe('unauthenticated');
  });

  it.each(['ar', 'en', 'fr'])('login() passes ui_locales=%s from the current language', (code) => {
    TestBed.inject(LanguageService).use(code);
    const auth = TestBed.inject(AuthService);

    auth.login();

    expect(oauth.initCodeFlow).toHaveBeenCalledWith('', { ui_locales: code });
  });

  it('login() starts a single redirection', () => {
    const auth = TestBed.inject(AuthService);

    auth.login();
    auth.login();

    expect(oauth.initCodeFlow).toHaveBeenCalledTimes(1);
  });

  it('logout() clears the modules and the profile, then logs out from OIDC', async () => {
    oauth.hasValidAccessToken.mockReturnValue(true);
    const auth = TestBed.inject(AuthService);
    const user = TestBed.inject(CurrentUserService);
    const modules = TestBed.inject(ModuleAccessService);
    await auth.init();
    http.expectOne('/api/v1/me').flush(PROFILE);
    http.expectOne('/api/v1/me/modules').flush({ modules: ['TRAVEL'] });
    await Promise.all([user.load(), modules.load()]);
    await new Promise((resolve) => setTimeout(resolve));
    http.expectOne('/api/v1/me/branding').flush(PRODUCT_BRANDING);
    expect(user.profile()?.fullName).toBe('Test User');
    expect(modules.has('TRAVEL')).toBe(true);

    auth.logout();

    expect(user.profile()).toBeNull();
    expect(user.state()).toBe('idle');
    expect(user.has('quote.read')).toBe(false);
    expect(modules.has('TRAVEL')).toBe(false);
    expect(modules.state()).toBe('idle');
    expect(oauth.logOut).toHaveBeenCalledTimes(1);
    expect(auth.state()).toBe('unauthenticated');
  });
});
