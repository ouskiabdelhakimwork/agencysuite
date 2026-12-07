import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { AppConfigError, AppConfigService, CONFIG_URL } from './app-config';

const VALID = {
  oidc: {
    issuer: 'https://auth.example.test/realms/agencysuite',
    clientId: 'agencysuite-frontend',
  },
};

describe('AppConfigService', () => {
  let service: AppConfigService;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(AppConfigService);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  /** Charge la configuration avec cette reponse ; renvoie la promesse du chargement. */
  function loadWith(body: unknown): Promise<unknown> {
    const loaded = service.load();
    const request = http.expectOne(CONFIG_URL);
    expect(request.request.method).toBe('GET');
    request.flush(body as object);
    return loaded;
  }

  it('reads a valid configuration and keeps only the known fields', async () => {
    const config = await loadWith({
      ...VALID,
      extra: 'ignored',
      oidc: { ...VALID.oidc, secret: 'ignored' },
    });

    expect(config).toEqual(VALID);
  });

  it.each(['http://localhost:8180/realms/agencysuite', 'http://127.0.0.1:8180/realms/agencysuite'])(
    'accepts http:// for a local issuer (%s)',
    async (issuer) => {
      const config = await loadWith({ oidc: { ...VALID.oidc, issuer } });

      expect(config).toEqual({ oidc: { ...VALID.oidc, issuer } });
    },
  );

  it.each([
    ['a remote http:// issuer', 'http://auth.example.test/realms/agencysuite'],
    ['a relative issuer', '/realms/agencysuite'],
    ['an issuer without scheme', 'auth.example.test/realms/agencysuite'],
    ['an issuer with another scheme', 'ftp://auth.example.test/realms/agencysuite'],
    ['an issuer with spaces around', ' https://auth.example.test/realms/agencysuite'],
    ['an empty issuer', ''],
    ['a missing issuer', undefined],
    ['a non-string issuer', 42],
  ])('refuses %s', async (_case, issuer) => {
    await expect(loadWith({ oidc: { ...VALID.oidc, issuer } })).rejects.toBeInstanceOf(
      AppConfigError,
    );
  });

  it.each([
    ['an empty clientId', ''],
    ['a clientId with a space', 'agencysuite frontend'],
    ['a missing clientId', undefined],
    ['a non-string clientId', ['agencysuite-frontend']],
  ])('refuses %s', async (_case, clientId) => {
    await expect(loadWith({ oidc: { ...VALID.oidc, clientId } })).rejects.toBeInstanceOf(
      AppConfigError,
    );
  });

  it.each([
    ['text instead of JSON (unreadable file)', '<!doctype html><html></html>'],
    ['an array', [VALID]],
    ['null', null],
    ['no oidc object', { issuer: VALID.oidc.issuer, clientId: VALID.oidc.clientId }],
  ])('refuses %s', async (_case, body) => {
    await expect(loadWith(body)).rejects.toBeInstanceOf(AppConfigError);
  });

  it('fails when the file is missing (404)', async () => {
    const loaded = service.load();
    http.expectOne(CONFIG_URL).flush('Not Found', { status: 404, statusText: 'Not Found' });

    await expect(loaded).rejects.toBeTruthy();
  });

  it('sends a single request for two loads', async () => {
    const first = service.load();
    const second = service.load();
    http.expectOne(CONFIG_URL).flush(VALID);
    await Promise.all([first, second]);

    const third = await service.load();

    http.expectNone(CONFIG_URL);
    expect(third).toEqual(VALID);
  });

  it('does not keep a failure: the next load sends a new request', async () => {
    const failed = service.load();
    http.expectOne(CONFIG_URL).flush('Not Found', { status: 404, statusText: 'Not Found' });
    await expect(failed).rejects.toBeTruthy();

    const loaded = service.load();
    http.expectOne(CONFIG_URL).flush(VALID);

    await expect(loaded).resolves.toEqual(VALID);
  });

  it('reload() reads the file again', async () => {
    const first = service.load();
    http.expectOne(CONFIG_URL).flush(VALID);
    await first;

    const reloaded = service.reload();
    const changed = { oidc: { ...VALID.oidc, clientId: 'other-client' } };
    http.expectOne(CONFIG_URL).flush(changed);

    await expect(reloaded).resolves.toEqual(changed);
  });
});
