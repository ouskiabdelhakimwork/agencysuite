import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { firstValueFrom } from 'rxjs';
import { BrandingApi, BrandingResponse, MAX_LOGO_BYTES } from './branding-api';

const BRANDING: BrandingResponse = {
  primary: '#1F5FAD',
  primaryText: '#FFFFFF',
  secondary: '#10213A',
  secondaryText: '#FFFFFF',
  logoVersion: 2,
};

describe('BrandingApi', () => {
  let api: BrandingApi;
  let http: HttpTestingController;

  beforeEach(() => {
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    api = TestBed.inject(BrandingApi);
    http = TestBed.inject(HttpTestingController);
  });

  afterEach(() => http.verify());

  it('reads the branding of the current agency', async () => {
    const result = firstValueFrom(api.get());
    const req = http.expectOne('/api/v1/me/branding');
    expect(req.request.method).toBe('GET');
    req.flush(BRANDING);
    expect(await result).toEqual(BRANDING);
  });

  it('sets both colors in one call', async () => {
    const result = firstValueFrom(api.putColors('#1F5FAD', '#10213A'));
    const req = http.expectOne('/api/v1/me/branding/colors');
    expect(req.request.method).toBe('PUT');
    expect(req.request.body).toEqual({ primary: '#1F5FAD', secondary: '#10213A' });
    req.flush(BRANDING);
    expect(await result).toEqual(BRANDING);
  });

  it('goes back to the product theme with two null colors', async () => {
    const result = firstValueFrom(api.putColors(null, null));
    const req = http.expectOne('/api/v1/me/branding/colors');
    expect(req.request.body).toEqual({ primary: null, secondary: null });
    req.flush({ ...BRANDING, primary: null, secondary: null, logoVersion: null });
    expect((await result).primary).toBeNull();
  });

  it('uploads the logo as a raw body, never as a form', async () => {
    const file = new Blob([new Uint8Array([1, 2, 3])], { type: 'image/png' });
    const result = firstValueFrom(api.putLogo(file));
    const req = http.expectOne('/api/v1/me/branding/logo');
    expect(req.request.method).toBe('PUT');
    expect(req.request.headers.get('Content-Type')).toBe('application/octet-stream');
    expect(req.request.body).toBe(file);
    req.flush({ ...BRANDING, logoVersion: 3 });
    expect((await result).logoVersion).toBe(3);
  });

  it('removes the logo', async () => {
    const result = firstValueFrom(api.deleteLogo());
    const req = http.expectOne('/api/v1/me/branding/logo');
    expect(req.request.method).toBe('DELETE');
    req.flush(null, { status: 204, statusText: 'No Content' });
    await result;
  });

  it('reads the logo as a blob, at an address that carries its version', async () => {
    const result = firstValueFrom(api.logo(4));
    const req = http.expectOne('/api/v1/me/branding/logo?v=4');
    expect(req.request.method).toBe('GET');
    expect(req.request.responseType).toBe('blob');
    const blob = new Blob([new Uint8Array([9])], { type: 'image/png' });
    req.flush(blob);
    expect(await result).toBeInstanceOf(Blob);
  });

  it('limits a logo to 1 Mio, like the server', () => {
    expect(MAX_LOGO_BYTES).toBe(1_048_576);
  });
});
