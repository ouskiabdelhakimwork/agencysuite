import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { BrandingResponse } from '../api/branding-api';
import { BRAND_CSS_VARIABLES } from './brand-theme';
import { BrandingService } from './branding.service';

const URL_BASE = '/api/v1/me/branding';

const DARK: BrandingResponse = {
  primary: '#1F5FAD',
  primaryText: '#FFFFFF',
  secondary: '#10213A',
  secondaryText: '#FFFFFF',
  logoVersion: null,
};

const PRODUCT: BrandingResponse = {
  primary: null,
  primaryText: null,
  secondary: null,
  secondaryText: null,
  logoVersion: null,
};

const BOOM = { status: 500, statusText: 'Server Error' };
const NOT_FOUND = { status: 404, statusText: 'Not Found' };

describe('BrandingService', () => {
  let service: BrandingService;
  let http: HttpTestingController;
  let root: HTMLElement;
  let created: string[];
  let revoked: string[];
  const original = { create: URL.createObjectURL, revoke: URL.revokeObjectURL };

  beforeEach(() => {
    created = [];
    revoked = [];
    // jsdom n'a pas ces deux fonctions : adresses temporaires numérotées, pour suivre leur libération.
    URL.createObjectURL = () => {
      const url = `blob:test/${created.length + 1}`;
      created.push(url);
      return url;
    };
    URL.revokeObjectURL = (url: string) => {
      revoked.push(url);
    };
    TestBed.configureTestingModule({
      providers: [provideHttpClient(), provideHttpClientTesting()],
    });
    service = TestBed.inject(BrandingService);
    http = TestBed.inject(HttpTestingController);
    root = document.documentElement;
  });

  afterEach(() => {
    http.verify();
    root.removeAttribute('style');
    URL.createObjectURL = original.create;
    URL.revokeObjectURL = original.revoke;
  });

  function brandVariables(): Record<string, string> {
    return Object.fromEntries(
      BRAND_CSS_VARIABLES.map((name) => [name, root.style.getPropertyValue(name)] as const).filter(
        ([, value]) => value !== '',
      ),
    );
  }

  async function settle(): Promise<void> {
    await new Promise((resolve) => setTimeout(resolve));
  }

  const png = () => new Blob([new Uint8Array([1])], { type: 'image/png' });

  describe('colors', () => {
    it('leaves the product theme in place until the answer arrives', async () => {
      const loading = service.load();

      expect(brandVariables()).toEqual({});
      expect(service.branding()).toBeNull();
      http.expectOne(URL_BASE).flush(DARK);
      expect(await loading).toBe(true);
    });

    it('applies the brand variables on <html> once the answer arrives', async () => {
      const loading = service.load();
      http.expectOne(URL_BASE).flush(DARK);
      await loading;

      expect(service.branding()).toEqual(DARK);
      expect(root.style.getPropertyValue('--brand-primary')).toBe('#1F5FAD');
      expect(root.style.getPropertyValue('--brand-primary-strong')).toBe('#1F5FAD');
      expect(root.style.getPropertyValue('--on-primary')).toBe('#FFFFFF');
      expect(root.style.getPropertyValue('--brand-secondary')).toBe('#10213A');
      expect(root.style.getPropertyValue('--on-secondary')).toBe('#FFFFFF');
      expect(Object.keys(brandVariables()).sort()).toEqual([...BRAND_CSS_VARIABLES].sort());
    });

    it('never touches the error, success, warning or status colors', async () => {
      root.style.setProperty('--danger', 'sentinel');
      root.style.setProperty('--success', 'sentinel');
      root.style.setProperty('--warning', 'sentinel');
      root.style.setProperty('--info', 'sentinel');
      root.style.setProperty('--violet', 'sentinel');
      root.style.setProperty('--on-color', 'sentinel');

      const loading = service.load();
      http.expectOne(URL_BASE).flush(DARK);
      await loading;
      service.apply(PRODUCT);
      service.apply(DARK);

      for (const name of [
        '--danger',
        '--success',
        '--warning',
        '--info',
        '--violet',
        '--on-color',
      ]) {
        expect(root.style.getPropertyValue(name), name).toBe('sentinel');
      }
      service.clear();
      for (const name of [
        '--danger',
        '--success',
        '--warning',
        '--info',
        '--violet',
        '--on-color',
      ]) {
        expect(root.style.getPropertyValue(name), name).toBe('sentinel');
      }
    });

    it('sets nothing when the agency kept the product colors', async () => {
      const loading = service.load();
      http.expectOne(URL_BASE).flush(PRODUCT);
      await loading;

      expect(brandVariables()).toEqual({});
      expect(service.logoUrl()).toBeNull();
    });

    it('removes the variables when the colors go back to the product theme', () => {
      service.apply(DARK);
      expect(Object.keys(brandVariables())).toHaveLength(BRAND_CSS_VARIABLES.length);

      service.apply(PRODUCT);

      expect(brandVariables()).toEqual({});
    });

    it('applies new colors at once, without another request (the manager who just saved)', () => {
      service.apply(DARK);
      service.apply({
        ...DARK,
        primary: '#ED1C24',
        secondary: '#F5E663',
        secondaryText: '#000000',
      });

      expect(root.style.getPropertyValue('--brand-primary')).toBe('#ED1C24');
      expect(root.style.getPropertyValue('--on-secondary')).toBe('#000000');
    });

    it('keeps the product theme, without error, when the answer fails', async () => {
      const loading = service.load();
      http.expectOne(URL_BASE).flush('boom', BOOM);

      expect(await loading).toBe(false);
      expect(brandVariables()).toEqual({});
      expect(service.branding()).toBeNull();
      expect(service.logoStatus()).toBe('none');
    });

    it('keeps what was displayed when a later reading fails', async () => {
      service.apply(DARK);
      const loading = service.load();
      http.expectOne(URL_BASE).flush('boom', BOOM);

      expect(await loading).toBe(false);
      expect(root.style.getPropertyValue('--brand-primary')).toBe('#1F5FAD');
    });
  });

  describe('logo', () => {
    it('reads the logo as a blob once the answer arrives, at an address that carries its version', async () => {
      const loading = service.load();
      http.expectOne(URL_BASE).flush({ ...DARK, logoVersion: 3 });
      await loading;
      expect(service.logoStatus()).toBe('loading');
      expect(service.logoUrl()).toBeNull();

      http.expectOne(`${URL_BASE}/logo?v=3`).flush(png());
      await settle();

      expect(service.logoStatus()).toBe('ready');
      expect(service.logoUrl()).toBe('blob:test/1');
    });

    it('shows no logo, and no error, when the agency has none', async () => {
      const loading = service.load();
      http.expectOne(URL_BASE).flush(DARK);
      await loading;

      expect(service.logoUrl()).toBeNull();
      expect(service.logoStatus()).toBe('none');
      expect(created).toEqual([]);
    });

    it('goes back to the product brand when the logo cannot be read, keeping the colors', async () => {
      service.apply({ ...DARK, logoVersion: 3 });
      http.expectOne(`${URL_BASE}/logo?v=3`).flush(new Blob(['missing']), NOT_FOUND);
      await settle();

      expect(service.logoUrl()).toBeNull();
      expect(service.logoStatus()).toBe('error');
      expect(root.style.getPropertyValue('--brand-primary')).toBe('#1F5FAD');
    });

    it('goes back to the product brand when the image cannot be displayed', async () => {
      service.apply({ ...DARK, logoVersion: 3 });
      http.expectOne(`${URL_BASE}/logo?v=3`).flush(png());
      await settle();

      service.logoFailed();

      expect(service.logoUrl()).toBeNull();
      expect(service.logoStatus()).toBe('error');
      expect(revoked).toEqual(['blob:test/1']);
    });

    it('reads a new version and frees the previous temporary address', async () => {
      service.apply({ ...DARK, logoVersion: 3 });
      http.expectOne(`${URL_BASE}/logo?v=3`).flush(png());
      await settle();

      service.apply({ ...DARK, logoVersion: 4 });
      // L'ancien logo reste affiché pendant la lecture du nouveau
      expect(service.logoUrl()).toBe('blob:test/1');
      http.expectOne(`${URL_BASE}/logo?v=4`).flush(png());
      await settle();

      expect(service.logoUrl()).toBe('blob:test/2');
      expect(revoked).toEqual(['blob:test/1']);
    });

    it('does not read the logo again for the same version', async () => {
      service.apply({ ...DARK, logoVersion: 3 });
      http.expectOne(`${URL_BASE}/logo?v=3`).flush(png());
      await settle();

      service.apply({ ...DARK, primary: '#ED1C24', logoVersion: 3 });
      await settle();

      http.expectNone(`${URL_BASE}/logo?v=3`);
      expect(created).toHaveLength(1);
      expect(revoked).toEqual([]);
    });

    it('frees the temporary address when the logo is removed', async () => {
      service.apply({ ...DARK, logoVersion: 3 });
      http.expectOne(`${URL_BASE}/logo?v=3`).flush(png());
      await settle();

      service.apply({ ...DARK, logoVersion: null });

      expect(service.logoUrl()).toBeNull();
      expect(service.logoStatus()).toBe('none');
      expect(revoked).toEqual(['blob:test/1']);
    });

    it('ignores the answer of an older request', async () => {
      service.apply({ ...DARK, logoVersion: 3 });
      const old = http.expectOne(`${URL_BASE}/logo?v=3`);
      service.apply({ ...DARK, logoVersion: 4 });
      const current = http.expectOne(`${URL_BASE}/logo?v=4`);

      current.flush(png());
      await settle();
      old.flush(png());
      await settle();

      expect(created).toHaveLength(1);
      expect(service.logoUrl()).toBe('blob:test/1');
    });
  });

  describe('sign-out', () => {
    it('goes back to the product theme and frees the temporary address', async () => {
      service.apply({ ...DARK, logoVersion: 3 });
      http.expectOne(`${URL_BASE}/logo?v=3`).flush(png());
      await settle();

      service.clear();

      expect(brandVariables()).toEqual({});
      expect(service.branding()).toBeNull();
      expect(service.logoUrl()).toBeNull();
      expect(service.logoStatus()).toBe('none');
      expect(revoked).toEqual(['blob:test/1']);
    });

    it('ignores an answer that arrives after the sign-out', async () => {
      const loading = service.load();
      const request = http.expectOne(URL_BASE);

      service.clear();
      request.flush({ ...DARK, logoVersion: 3 });
      await loading;
      await settle();

      expect(brandVariables()).toEqual({});
      expect(service.branding()).toBeNull();
      http.expectNone(`${URL_BASE}/logo?v=3`);
    });

    it('ignores a logo that arrives after the sign-out', async () => {
      service.apply({ ...DARK, logoVersion: 3 });
      const logo = http.expectOne(`${URL_BASE}/logo?v=3`);

      service.clear();
      logo.flush(png());
      await settle();

      expect(service.logoUrl()).toBeNull();
      expect(created).toEqual([]);
    });
  });
});
