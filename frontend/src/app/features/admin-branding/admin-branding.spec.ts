import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import ar from '../../../../public/i18n/ar.json';
import en from '../../../../public/i18n/en.json';
import fr from '../../../../public/i18n/fr.json';
import { BrandingResponse, MAX_LOGO_BYTES } from '../../core/api/branding-api';
import { BrandingService } from '../../core/branding/branding.service';
import { LanguageService } from '../../core/i18n/language.service';
import { AdminBranding } from './admin-branding';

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

function problem(code: string, status: number, detail: string, extra: object = {}) {
  return { type: `urn:agencysuite:problem:${code}`, title: 'x', status, detail, ...extra };
}

describe('AdminBranding', () => {
  let http: HttpTestingController;
  let fixture: ComponentFixture<AdminBranding>;
  let el: HTMLElement;
  const original = { create: URL.createObjectURL, revoke: URL.revokeObjectURL };

  beforeEach(() => {
    let counter = 0;
    URL.createObjectURL = () => `blob:test/${++counter}`;
    URL.revokeObjectURL = () => undefined;
    // Jetons du produit, tels que la feuille de style les définit (jsdom n'en charge aucune).
    vi.spyOn(globalThis, 'getComputedStyle').mockReturnValue({
      getPropertyValue: (name: string) =>
        ({ '--brand-primary': ' #ed1c24', '--brand-secondary': ' #14163f' })[name] ?? '',
    } as unknown as CSSStyleDeclaration);
  });

  afterEach(() => {
    http.verify();
    vi.restoreAllMocks();
    URL.createObjectURL = original.create;
    URL.revokeObjectURL = original.revoke;
    document.documentElement.removeAttribute('style');
    document.documentElement.lang = 'fr';
    document.documentElement.dir = 'ltr';
  });

  async function settle(): Promise<void> {
    await new Promise((resolve) => setTimeout(resolve));
    await fixture.whenStable();
    fixture.detectChanges();
  }

  async function render(lang = 'fr', branding: BrandingResponse | 'error' = DARK): Promise<void> {
    TestBed.configureTestingModule({
      imports: [AdminBranding],
      providers: [
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        provideRouter([]),
      ],
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.setTranslation('ar', ar);
    translate.setTranslation('en', en);
    TestBed.inject(LanguageService).use(lang);
    http = TestBed.inject(HttpTestingController);
    fixture = TestBed.createComponent(AdminBranding);
    el = fixture.nativeElement as HTMLElement;
    const request = http.expectOne(URL_BASE);
    if (branding === 'error') {
      request.flush('boom', { status: 500, statusText: 'Server Error' });
    } else {
      request.flush(branding);
    }
    await settle();
    // Un logo déjà enregistré est lu en blob par le service
    if (branding !== 'error' && branding.logoVersion !== null) {
      http
        .expectOne(`${URL_BASE}/logo?v=${branding.logoVersion}`)
        .flush(new Blob([new Uint8Array([1])], { type: 'image/png' }));
      await settle();
    }
  }

  const q = <T extends Element = HTMLElement>(selector: string): T | null =>
    el.querySelector<T>(selector);

  const text = (selector: string): string | undefined => q(selector)?.textContent?.trim();

  const hex = (field: 'primary' | 'secondary') =>
    q<HTMLInputElement>(`#brand-${field}-text`) as HTMLInputElement;

  const swatch = (field: 'primary' | 'secondary') =>
    q<HTMLInputElement>(`[data-field="${field}"] input[type="color"]`) as HTMLInputElement;

  const saveButton = () => q<HTMLButtonElement>('button.save') as HTMLButtonElement;
  const resetButton = () => q<HTMLButtonElement>('button.reset') as HTMLButtonElement;

  async function type(field: 'primary' | 'secondary', value: string): Promise<void> {
    const input = hex(field);
    input.value = value;
    input.dispatchEvent(new Event('input', { bubbles: true }));
    await settle();
  }

  function fileInput(): HTMLInputElement {
    return q<HTMLInputElement>('input.file-input') as HTMLInputElement;
  }

  async function choose(file: File): Promise<void> {
    const input = fileInput();
    Object.defineProperty(input, 'files', {
      configurable: true,
      value: { 0: file, length: 1, item: () => file },
    });
    input.dispatchEvent(new Event('change', { bubbles: true }));
    await settle();
  }

  const png = (size = 10, name = 'logo.png') =>
    new File([new Uint8Array(size)], name, { type: 'image/png' });

  async function confirmDialog(): Promise<void> {
    (q('app-confirm-dialog .confirm') as HTMLButtonElement).click();
    await settle();
  }

  function colorsRequest() {
    return http.expectOne((r) => r.url === `${URL_BASE}/colors` && r.method === 'PUT');
  }

  describe('loading', () => {
    it('reads the identity when it opens, then shows the logo and color panels and the preview', async () => {
      await render();

      expect(text('h1')).toBe(fr.admin.branding.title);
      expect(q('.logo-panel')).not.toBeNull();
      expect(q('.colors-panel')).not.toBeNull();
      expect(q('.preview-panel')).not.toBeNull();
      expect(q('.spinner[role="status"]')).toBeNull();
    });

    it('shows a retry button when the identity cannot be read, then recovers', async () => {
      await render('fr', 'error');

      expect(q('.load-error')?.textContent).toContain(fr.admin.branding.loadError);
      expect(q('.colors-panel')).toBeNull();

      (q('.load-error .retry') as HTMLButtonElement).click();
      http.expectOne(URL_BASE).flush(DARK);
      await settle();

      expect(q('.load-error')).toBeNull();
      expect(q('.colors-panel')).not.toBeNull();
    });
  });

  describe('colors', () => {
    it('fills both fields with the agency colors, as #RRGGBB text and in the pickers', async () => {
      await render();

      expect(hex('primary').value).toBe('#1F5FAD');
      expect(hex('secondary').value).toBe('#10213A');
      expect(swatch('primary').value).toBe('#1f5fad');
      expect(swatch('secondary').value).toBe('#10213a');
    });

    it('starts from the product colors, read on <html>, when the agency has none', async () => {
      await render('fr', PRODUCT);

      expect(hex('primary').value).toBe('#ED1C24');
      expect(hex('secondary').value).toBe('#14163F');
    });

    it('writes the hex text left-to-right, in an Arabic page as in a French one', async () => {
      await render();

      expect(hex('primary').getAttribute('dir')).toBe('ltr');
      expect(hex('secondary').getAttribute('dir')).toBe('ltr');
    });

    it('keeps Save disabled until something changes', async () => {
      await render();

      expect(saveButton().disabled).toBe(true);

      await type('primary', '#2E7D32');

      expect(saveButton().disabled).toBe(false);
    });

    it('syncs the picker and the text field, both ways', async () => {
      await render();

      await type('secondary', '#f5e663');
      expect(swatch('secondary').value).toBe('#f5e663');

      swatch('primary').value = '#2e7d32';
      swatch('primary').dispatchEvent(new Event('input', { bubbles: true }));
      await settle();
      expect(hex('primary').value).toBe('#2E7D32');
    });

    it('updates the preview live, with the same variables as the interface', async () => {
      await render();
      const preview = q('.preview') as HTMLElement;
      expect(preview.style.getPropertyValue('--brand-secondary')).toBe('#10213A');

      await type('secondary', '#F5E663');

      expect(preview.style.getPropertyValue('--brand-secondary')).toBe('#F5E663');
      // Secondaire claire : texte noir calculé, comme sur le serveur
      expect(preview.style.getPropertyValue('--on-secondary')).toBe('#000000');
      await type('primary', '#949494');
      expect(preview.style.getPropertyValue('--brand-primary-strong')).toBe('#949494');
      expect(preview.style.getPropertyValue('--on-primary')).toBe('#000000');
    });

    it('keeps the last valid colors in the preview while a value is being typed', async () => {
      await render();
      const preview = q('.preview') as HTMLElement;

      await type('secondary', '#F5E6');

      expect(preview.style.getPropertyValue('--brand-secondary')).toBe('#10213A');
    });

    it('shows a sample of the primary button and of the menu, not working controls', async () => {
      await render();
      const preview = q('.preview') as HTMLElement;

      expect(preview.getAttribute('aria-hidden')).toBe('true');
      expect(preview.querySelector('.sample-button')?.textContent?.trim()).toBe(
        fr.common.actions.save,
      );
      expect(preview.querySelector('.sample-link.active')?.textContent?.trim()).toBe(
        fr.nav.requests,
      );
      expect(preview.querySelector('button, a, input, [tabindex]')).toBeNull();
    });

    it('changes nothing in the interface before saving', async () => {
      await render();

      await type('primary', '#2E7D32');

      expect(document.documentElement.style.getPropertyValue('--brand-primary')).toBe('#1F5FAD');
    });

    describe('checks before sending', () => {
      it('refuses a primary color that is too light, before saving, with the server calculation', async () => {
        await render();

        await type('primary', '#959595');

        expect(text('[data-error="primary"]')).toBe(
          fr.admin.branding.colors.errors.primaryTooLight,
        );
        expect(saveButton().disabled).toBe(true);
        expect(hex('primary').getAttribute('aria-invalid')).toBe('true');
      });

      it('accepts the lightest primary color the server accepts', async () => {
        await render();

        await type('primary', '#949494');

        expect(q('[data-error="primary"]')).toBeNull();
        expect(saveButton().disabled).toBe(false);
      });

      it('does not refuse a light secondary color', async () => {
        await render();

        await type('secondary', '#FFFFFF');

        expect(q('[data-error="secondary"]')).toBeNull();
        expect(saveButton().disabled).toBe(false);
      });

      it.each(['red', '#FFF', '1F5FAD', '#GGGGGG', '#1F5FA'])(
        'refuses the format %s with a message',
        async (value) => {
          await render();

          await type('secondary', value);

          expect(text('[data-error="secondary"]')).toBe(fr.admin.branding.colors.errors.invalid);
          expect(saveButton().disabled).toBe(true);
        },
      );

      it('asks for a value when a field is emptied and left', async () => {
        await render();

        await type('secondary', '');
        hex('secondary').dispatchEvent(new Event('blur'));
        await settle();

        expect(text('[data-error="secondary"]')).toBe(fr.common.validation.REQUIRED);
        expect(saveButton().disabled).toBe(true);
      });
    });

    describe('saving', () => {
      it('sends both colors in upper case, applies them to the interface at once, and says so', async () => {
        await render();
        await type('primary', '#2e7d32');
        await type('secondary', '#f5e663');

        saveButton().click();
        await settle();
        const request = colorsRequest();
        expect(request.request.body).toEqual({ primary: '#2E7D32', secondary: '#F5E663' });
        request.flush({
          primary: '#2E7D32',
          primaryText: '#FFFFFF',
          secondary: '#F5E663',
          secondaryText: '#000000',
          logoVersion: null,
        });
        await settle();

        const root = document.documentElement.style;
        expect(root.getPropertyValue('--brand-primary')).toBe('#2E7D32');
        expect(root.getPropertyValue('--brand-secondary')).toBe('#F5E663');
        expect(root.getPropertyValue('--on-secondary')).toBe('#000000');
        expect(text('.notice-success')).toContain(fr.admin.branding.colors.saved);
        expect(saveButton().disabled).toBe(true);
      });

      it('submits with the Enter key, like the button', async () => {
        await render();
        await type('primary', '#2E7D32');

        (q('form.colors-panel') as HTMLFormElement).dispatchEvent(
          new Event('submit', { bubbles: true, cancelable: true }),
        );
        await settle();

        colorsRequest().flush({ ...DARK, primary: '#2E7D32' });
        await settle();
      });

      it('sends nothing when the form is invalid', async () => {
        await render();
        await type('primary', '#FFFFFF');

        saveButton().click();
        (q('form.colors-panel') as HTMLFormElement).dispatchEvent(
          new Event('submit', { bubbles: true, cancelable: true }),
        );
        await settle();

        http.expectNone(`${URL_BASE}/colors`);
      });

      it('shows the server refusal of a too light primary color on its field, then lets it be corrected', async () => {
        await render();
        // Le contrôle d'ici laisse passer ; le serveur reste la référence.
        await type('primary', '#949494');
        saveButton().click();
        await settle();

        colorsRequest().flush(
          problem('brand-color-too-light', 422, 'Trop claire', { field: 'primary' }),
          { status: 422, statusText: 'Unprocessable' },
        );
        await settle();

        expect(text('[data-error="primary"]')).toBe(
          fr.admin.branding.colors.errors.primaryTooLight,
        );
        expect(saveButton().disabled).toBe(true);
        expect(document.documentElement.style.getPropertyValue('--brand-primary')).toBe('#1F5FAD');

        await type('primary', '#2E7D32');
        expect(q('[data-error="primary"]')).toBeNull();
        expect(saveButton().disabled).toBe(false);
      });

      it('shows a field error of the server on the field it names, without echoing the value', async () => {
        await render();
        await type('secondary', '#ABCDEF');
        saveButton().click();
        await settle();

        colorsRequest().flush(
          {
            ...problem('validation-failed', 400, 'Invalid'),
            errors: [{ field: 'secondary', code: 'INVALID_FORMAT' }],
          },
          { status: 400, statusText: 'Bad Request' },
        );
        await settle();

        expect(text('[data-error="secondary"]')).toBe(fr.common.validation.INVALID_FORMAT);
        expect(el.textContent).not.toContain('Invalid');
      });

      it('shows the translated detail of any other refusal, and keeps the form', async () => {
        await render();
        await type('primary', '#2E7D32');
        saveButton().click();
        await settle();

        colorsRequest().flush(problem('permission-denied', 403, 'Action non autorisée.'), {
          status: 403,
          statusText: 'Forbidden',
        });
        await settle();

        expect(text('.colors-error')).toBe('Action non autorisée.');
        expect(hex('primary').value).toBe('#2E7D32');
      });

      it('shows a generic message when the server cannot be reached', async () => {
        await render();
        await type('primary', '#2E7D32');
        saveButton().click();
        await settle();

        colorsRequest().error(new ProgressEvent('error'));
        await settle();

        expect(text('.colors-error')).toBe(fr.common.genericError);
      });
    });

    describe('back to the default colors', () => {
      it('is not offered when the agency has no colors of its own', async () => {
        await render('fr', PRODUCT);

        expect(resetButton().disabled).toBe(true);
      });

      it('asks for confirmation, and does nothing when the manager cancels', async () => {
        await render();

        resetButton().click();
        await settle();
        expect(text('app-confirm-dialog .title')).toBe(fr.admin.branding.colors.confirmReset.title);
        (q('app-confirm-dialog .cancel') as HTMLButtonElement).click();
        await settle();

        http.expectNone(`${URL_BASE}/colors`);
        expect(q('app-confirm-dialog')).toBeNull();
        // Les couleurs de l'agence restent appliquées
        expect(document.documentElement.style.getPropertyValue('--brand-primary')).toBe('#1F5FAD');
      });

      it('sends two null colors, removes the agency colors from the interface, and shows the product colors', async () => {
        await render();
        // Couleurs de l'agence appliquées à l'interface, comme après le chargement réel
        TestBed.inject(BrandingService).apply(DARK);

        resetButton().click();
        await settle();
        await confirmDialog();
        const request = colorsRequest();
        expect(request.request.body).toEqual({ primary: null, secondary: null });
        request.flush(PRODUCT);
        await settle();

        expect(document.documentElement.style.getPropertyValue('--brand-primary')).toBe('');
        expect(document.documentElement.style.getPropertyValue('--brand-secondary')).toBe('');
        expect(hex('primary').value).toBe('#ED1C24');
        expect(hex('secondary').value).toBe('#14163F');
        expect(text('.notice-success')).toContain(fr.admin.branding.colors.resetDone);
        expect(resetButton().disabled).toBe(true);
      });
    });
  });

  describe('logo', () => {
    it('says there is no logo, and offers to upload one but not to remove one', async () => {
      await render();

      expect(text('.logo-none')).toBe(fr.admin.branding.logo.none);
      expect(text('button.upload')).toBe(fr.admin.branding.logo.upload);
      expect(q('button.remove')).toBeNull();
      expect(q('.logo-image')).toBeNull();
    });

    it('previews the current logo, and offers to replace or remove it', async () => {
      await render('fr', { ...DARK, logoVersion: 2 });

      expect(q('.logo-image')?.getAttribute('src')).toBe('blob:test/1');
      expect(q('.logo-image')?.getAttribute('alt')).toBe(fr.admin.branding.logo.current);
      expect(text('button.upload')).toBe(fr.admin.branding.logo.replace);
      expect(text('button.remove')).toBe(fr.admin.branding.logo.remove);
    });

    it('accepts only PNG and JPEG in the file picker', async () => {
      await render();

      const accept = fileInput().getAttribute('accept') ?? '';
      expect(accept).toContain('image/png');
      expect(accept).toContain('image/jpeg');
      expect(accept).not.toContain('svg');
      expect(accept).not.toContain('gif');
    });

    it('opens the file picker from the button', async () => {
      await render();
      const click = vi.spyOn(fileInput(), 'click');

      (q('button.upload') as HTMLButtonElement).click();

      expect(click).toHaveBeenCalledTimes(1);
    });

    describe('checks before sending', () => {
      it.each(['logo.svg', 'logo.gif', 'logo.webp', 'logo.txt', 'logo'])(
        'refuses %s without sending anything',
        async (name) => {
          await render();

          await choose(new File([new Uint8Array(10)], name, { type: '' }));

          expect(text('.logo-error')).toBe(fr.admin.branding.logo.errors.type);
          http.expectNone(`${URL_BASE}/logo`);
        },
      );

      it('refuses a file announced as an SVG even when its name says PNG', async () => {
        await render();

        await choose(new File([new Uint8Array(10)], 'logo.png', { type: 'image/svg+xml' }));

        expect(text('.logo-error')).toBe(fr.admin.branding.logo.errors.type);
        http.expectNone(`${URL_BASE}/logo`);
      });

      it('refuses a logo above 1 Mio, and accepts exactly 1 Mio', async () => {
        await render();

        await choose(png(MAX_LOGO_BYTES + 1));
        expect(text('.logo-error')).toBe(fr.admin.branding.logo.errors.tooLarge);
        http.expectNone(`${URL_BASE}/logo`);

        await choose(png(MAX_LOGO_BYTES));
        const request = http.expectOne(`${URL_BASE}/logo`);
        request.flush({ ...DARK, logoVersion: 1 });
        await settle();
        http.expectOne(`${URL_BASE}/logo?v=1`).flush(new Blob([new Uint8Array([1])]));
        await settle();
      });

      it('refuses an empty file', async () => {
        await render();

        await choose(png(0));

        expect(text('.logo-error')).toBe(fr.admin.branding.logo.errors.empty);
        http.expectNone(`${URL_BASE}/logo`);
      });
    });

    describe('uploading', () => {
      it('sends the file as a raw body, shows the new logo in the interface, and says so', async () => {
        await render();
        const file = png(2000);

        await choose(file);
        const request = http.expectOne(`${URL_BASE}/logo`);
        expect(request.request.method).toBe('PUT');
        expect(request.request.headers.get('Content-Type')).toBe('application/octet-stream');
        expect(request.request.body).toBe(file);
        request.flush({ ...DARK, logoVersion: 1 });
        await settle();
        http
          .expectOne(`${URL_BASE}/logo?v=1`)
          .flush(new Blob([new Uint8Array([1])], { type: 'image/png' }));
        await settle();

        expect(q('.logo-image')?.getAttribute('src')).toBe('blob:test/1');
        expect(TestBed.inject(BrandingService).logoUrl()).toBe('blob:test/1');
        expect(text('.notice-success')).toContain(fr.admin.branding.logo.saved);
        expect(text('button.upload')).toBe(fr.admin.branding.logo.replace);
        expect(q('.logo-error')).toBeNull();
      });

      it('lets the same file be chosen again after a refusal', async () => {
        await render();
        const input = fileInput();
        Object.defineProperty(input, 'value', { configurable: true, writable: true, value: 'x' });

        await choose(png(MAX_LOGO_BYTES + 1));

        expect(input.value).toBe('');
      });

      it.each([
        ['logo-type-rejected', 415, 'Format du logo refusé.'],
        ['logo-dimensions-rejected', 422, 'Dimensions refusées.'],
        ['logo-unreadable', 422, 'Image illisible.'],
        ['logo-too-large', 413, 'Logo trop grand.'],
      ])('shows the translated message of the server for %s', async (code, status, detail) => {
        await render();

        await choose(png(100));
        http
          .expectOne(`${URL_BASE}/logo`)
          .flush(problem(code, status, detail), { status, statusText: 'Refused' });
        await settle();

        expect(text('.logo-error')).toBe(detail);
        expect(q('.logo-image')).toBeNull();
        expect(document.documentElement.style.getPropertyValue('--brand-primary')).toBe('#1F5FAD');
      });

      it('shows a generic message when the server cannot be reached', async () => {
        await render();

        await choose(png(100));
        http.expectOne(`${URL_BASE}/logo`).error(new ProgressEvent('error'));
        await settle();

        expect(text('.logo-error')).toBe(fr.common.genericError);
      });

      it('disables the buttons while the logo is being sent', async () => {
        await render('fr', { ...DARK, logoVersion: 1 });

        await choose(png(100));

        expect((q('button.upload') as HTMLButtonElement).disabled).toBe(true);
        expect((q('button.remove') as HTMLButtonElement).disabled).toBe(true);
        http.expectOne(`${URL_BASE}/logo`).flush({ ...DARK, logoVersion: 1 });
        await settle();
      });
    });

    describe('removing', () => {
      it('asks for confirmation with the dialog of the application, and does nothing when cancelled', async () => {
        await render('fr', { ...DARK, logoVersion: 1 });

        (q('button.remove') as HTMLButtonElement).click();
        await settle();
        expect(text('app-confirm-dialog .title')).toBe(fr.admin.branding.logo.confirmRemove.title);
        (q('app-confirm-dialog .cancel') as HTMLButtonElement).click();
        await settle();

        http.expectNone(`${URL_BASE}/logo`);
        expect(q('.logo-image')).not.toBeNull();
      });

      it('removes the logo, goes back to the product brand, and says so', async () => {
        await render('fr', { ...DARK, logoVersion: 1 });

        (q('button.remove') as HTMLButtonElement).click();
        await settle();
        await confirmDialog();
        const request = http.expectOne(`${URL_BASE}/logo`);
        expect(request.request.method).toBe('DELETE');
        request.flush(null, { status: 204, statusText: 'No Content' });
        await settle();

        expect(TestBed.inject(BrandingService).logoUrl()).toBeNull();
        expect(q('.logo-image')).toBeNull();
        expect(text('.logo-none')).toBe(fr.admin.branding.logo.none);
        expect(q('button.remove')).toBeNull();
        expect(text('.notice-success')).toContain(fr.admin.branding.logo.removed);
        // Les couleurs ne changent pas
        expect(document.documentElement.style.getPropertyValue('--brand-primary')).toBe('#1F5FAD');
      });

      it('shows the message of the server when the removal fails', async () => {
        await render('fr', { ...DARK, logoVersion: 1 });

        (q('button.remove') as HTMLButtonElement).click();
        await settle();
        await confirmDialog();
        http
          .expectOne(`${URL_BASE}/logo`)
          .flush(problem('permission-denied', 403, 'Action non autorisée.'), {
            status: 403,
            statusText: 'Forbidden',
          });
        await settle();

        expect(text('.logo-error')).toBe('Action non autorisée.');
        expect(q('.logo-image')).not.toBeNull();
      });
    });
  });

  describe('Arabic (right-to-left)', () => {
    it('shows the screen in Arabic, with the hex codes and the format isolated left-to-right', async () => {
      await render('ar');

      expect(document.documentElement.dir).toBe('rtl');
      expect(text('h1')).toBe(ar.admin.branding.title);
      expect(text('.logo-panel h2')).toBe(ar.admin.branding.logo.title);
      expect(text('.logo-none')).toBe(ar.admin.branding.logo.none);
      expect(text('button.upload')).toBe(ar.admin.branding.logo.upload);
      expect(text('[data-field="primary"] .field-label')).toBe(ar.admin.branding.colors.primary);
      expect(hex('primary').getAttribute('dir')).toBe('ltr');
      expect(q('[data-field="primary"] .field-help bdi')?.textContent).toBe('#RRGGBB');
      expect(text('.preview-panel h2')).toBe(ar.admin.branding.preview.title);
    });

    it('shows the checks before sending in Arabic', async () => {
      await render('ar');

      await type('primary', '#959595');
      expect(text('[data-error="primary"]')).toBe(ar.admin.branding.colors.errors.primaryTooLight);
      await choose(png(MAX_LOGO_BYTES + 1));
      expect(text('.logo-error')).toBe(ar.admin.branding.logo.errors.tooLarge);
    });

    it('shows the confirmation dialogs and notices in Arabic', async () => {
      await render('ar', { ...DARK, logoVersion: 1 });

      (q('button.remove') as HTMLButtonElement).click();
      await settle();

      expect(text('app-confirm-dialog .title')).toBe(ar.admin.branding.logo.confirmRemove.title);
    });
  });
});
