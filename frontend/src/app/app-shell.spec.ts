import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { Component, WritableSignal, signal } from '@angular/core';
import { ComponentFixture, TestBed } from '@angular/core/testing';
import { Router, Routes, provideRouter } from '@angular/router';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import fr from '../../public/i18n/fr.json';
import { App } from './app';
import { AuthService, AuthState } from './core/auth/auth.service';
import { ACCESS_DENIED, CurrentUserService } from './core/auth/current-user.service';
import { BrandingService } from './core/branding/branding.service';
import { BUILT_MODULES } from './core/modules/built-modules';
import { ModuleAccessService } from './core/modules/module-access.service';
import { ModuleCode } from './core/modules/module-code';

const ME_URL = '/api/v1/me';
const MODULES_URL = '/api/v1/me/modules';
const PROFILE = {
  id: '0190a1b2-0000-7000-8000-000000000001',
  email: 'test.user@example.test',
  fullName: 'Test User',
  agency: { id: '0190a1b2-0000-7000-8000-000000000002', name: 'Agence Test' },
  roles: ['MANAGER'],
  permissions: [] as string[],
};

@Component({ template: '' })
class Stub {}

const ROUTES: Routes = [
  { path: 'requests', component: Stub },
  { path: 'customers', component: Stub, data: { crumbs: ['nav.customers'] } },
  { path: 'travel', component: Stub, data: { module: 'TRAVEL', crumbs: ['module.TRAVEL.name'] } },
  {
    path: 'administration/journal',
    component: Stub,
    data: { crumbs: ['nav.admin', 'nav.adminAudit'] },
  },
  { path: 'acces-refuse', component: Stub },
];

/** Coquille de l'application : en-tete, menu par sections, menu du compte, fil d'Ariane, panneau mobile. */
describe('App shell', () => {
  let http: HttpTestingController;
  let authState: WritableSignal<AuthState>;
  let logout: ReturnType<typeof vi.fn<() => void>>;

  function setup(built: readonly ModuleCode[] = []): void {
    authState = signal<AuthState>('authenticated');
    logout = vi.fn<() => void>();
    TestBed.configureTestingModule({
      imports: [App],
      providers: [
        provideRouter(ROUTES),
        provideHttpClient(),
        provideHttpClientTesting(),
        provideTranslateService({ fallbackLang: 'fr' }),
        { provide: AuthService, useValue: { state: authState, logout } },
        { provide: BUILT_MODULES, useValue: built },
      ],
    });
    const translate = TestBed.inject(TranslateService);
    translate.setTranslation('fr', fr);
    translate.use('fr');
    http = TestBed.inject(HttpTestingController);
  }

  afterEach(() => http.verify());

  async function settle(fixture: ComponentFixture<App>): Promise<HTMLElement> {
    await fixture.whenStable();
    fixture.detectChanges();
    return fixture.nativeElement as HTMLElement;
  }

  async function signIn(
    fixture: ComponentFixture<App>,
    profile: object = PROFILE,
    modules: string[] = [],
  ): Promise<HTMLElement> {
    const user = TestBed.inject(CurrentUserService).load();
    http.expectOne(ME_URL).flush(profile);
    await user;
    const access = TestBed.inject(ModuleAccessService).load();
    http.expectOne(MODULES_URL).flush({ modules });
    await access;
    return settle(fixture);
  }

  const text = (el: Element | null | undefined) => el?.textContent?.trim();

  describe('header', () => {
    it('shows the product name from one translation key, next to a decorative logo mark', async () => {
      setup();
      const el = await settle(TestBed.createComponent(App));

      expect(text(el.querySelector('.brand-name'))).toBe(fr.app.productName);
      expect(el.querySelector('.brand-tagline')).toBeNull();
      const mark = el.querySelector('.brand-mark');
      expect(text(mark)).toBe(fr.app.logoMark);
      expect(mark?.getAttribute('aria-hidden')).toBe('true');
      expect(el.querySelector('a.brand')?.getAttribute('href')).toBe('/');
    });

    it('shows the main role as a pill and the initials, name and agency of the user', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      const el = await signIn(fixture, { ...PROFILE, roles: ['ACCOUNTANT', 'MANAGER'] });

      // Le premier role connu dans l'ordre du catalogue : Gerant avant Comptable.
      expect(text(el.querySelector('.role-pill'))).toBe(fr.role.MANAGER.name);
      expect(text(el.querySelector('.avatar'))).toBe('TU');
      expect(el.querySelector('.avatar')?.getAttribute('aria-hidden')).toBe('true');
      expect(text(el.querySelector('.account bdi.user-name'))).toBe('Test User');
      expect(text(el.querySelector('.account bdi.agency-name'))).toBe('Agence Test');
    });

    it('shows no role pill for a role it does not know', async () => {
      setup();
      const el = await signIn(TestBed.createComponent(App), { ...PROFILE, roles: ['SOMETHING'] });

      expect(el.querySelector('.role-pill')).toBeNull();
    });

    it('offers the language switcher in the header, without menu, when nobody is signed in', async () => {
      setup();
      authState.set('unauthenticated');
      const el = await settle(TestBed.createComponent(App));

      expect(el.querySelectorAll('.shell-header app-language-switcher button')).toHaveLength(3);
      expect(el.querySelector('app-user-menu')).toBeNull();
      expect(el.querySelector('nav.shell-nav')).toBeNull();
      expect(el.querySelector('.menu-toggle')).toBeNull();
    });

    it('has no menu for an account the agency refuses', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      const user = TestBed.inject(CurrentUserService).load();
      http
        .expectOne(ME_URL)
        .flush({ type: ACCESS_DENIED }, { status: 403, statusText: 'Forbidden' });
      await user;
      const el = await settle(fixture);

      expect(el.querySelector('nav.shell-nav')).toBeNull();
      expect(el.querySelector('.menu-toggle')).toBeNull();
    });
  });

  describe('agency branding', () => {
    const BRANDING = {
      primary: '#1F5FAD',
      primaryText: '#FFFFFF',
      secondary: '#10213A',
      secondaryText: '#FFFFFF',
      logoVersion: 2,
    };
    const original = { create: URL.createObjectURL, revoke: URL.revokeObjectURL };

    beforeEach(() => {
      let counter = 0;
      URL.createObjectURL = () => `blob:test/${++counter}`;
      URL.revokeObjectURL = () => undefined;
    });

    afterEach(() => {
      URL.createObjectURL = original.create;
      URL.revokeObjectURL = original.revoke;
      document.documentElement.removeAttribute('style');
    });

    async function showLogo(fixture: ComponentFixture<App>): Promise<HTMLElement> {
      TestBed.inject(BrandingService).apply(BRANDING);
      http
        .expectOne('/api/v1/me/branding/logo?v=2')
        .flush(new Blob([new Uint8Array([1])], { type: 'image/png' }));
      await new Promise((resolve) => setTimeout(resolve));
      return settle(fixture);
    }

    it('shows the product brand when the agency has no logo', async () => {
      setup();
      const el = await signIn(TestBed.createComponent(App));

      expect(el.querySelector('.brand-mark')).not.toBeNull();
      expect(text(el.querySelector('.brand-name'))).toBe(fr.app.productName);
      expect(el.querySelector('img.brand-logo')).toBeNull();
      expect(el.querySelector('.shell-header')?.classList).not.toContain('with-logo');
    });

    it('replaces the mark and the product name with the logo of the agency, named after it', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      await signIn(fixture);

      const el = await showLogo(fixture);

      const logo = el.querySelector('a.brand img.brand-logo');
      expect(logo?.getAttribute('src')).toBe('blob:test/1');
      expect(logo?.getAttribute('alt')).toBe('Agence Test');
      expect(el.querySelector('.brand-mark')).toBeNull();
      expect(el.querySelector('.brand-name')).toBeNull();
      expect(el.querySelector('a.brand')?.getAttribute('href')).toBe('/');
      expect(el.querySelector('.shell-header')?.classList).toContain('with-logo');
    });

    it('goes back to the product brand when the image cannot be displayed', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      await signIn(fixture);
      const withLogo = await showLogo(fixture);

      withLogo.querySelector('img.brand-logo')?.dispatchEvent(new Event('error'));
      const el = await settle(fixture);

      expect(el.querySelector('img.brand-logo')).toBeNull();
      expect(text(el.querySelector('.brand-name'))).toBe(fr.app.productName);
      expect(el.querySelector('.shell-header')?.classList).not.toContain('with-logo');
    });

    it('keeps the product brand, without any message, when the logo cannot be read', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      await signIn(fixture);

      TestBed.inject(BrandingService).apply(BRANDING);
      http
        .expectOne('/api/v1/me/branding/logo?v=2')
        .flush(new Blob(['missing']), { status: 404, statusText: 'Not Found' });
      await new Promise((resolve) => setTimeout(resolve));
      const el = await settle(fixture);

      expect(el.querySelector('img.brand-logo')).toBeNull();
      expect(text(el.querySelector('.brand-name'))).toBe(fr.app.productName);
      expect(el.querySelector('[role="alert"]')).toBeNull();
    });

    it('shows no agency logo to somebody who is not signed in', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      await signIn(fixture);
      await showLogo(fixture);

      authState.set('unauthenticated');
      const el = await settle(fixture);

      expect(el.querySelector('img.brand-logo')).toBeNull();
      expect(text(el.querySelector('.brand-name'))).toBe(fr.app.productName);
    });

    it('keeps a discreet mention of the product at the bottom of the menu, with or without logo', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      const plain = await signIn(fixture);
      const mention = plain.querySelector('nav.shell-nav .nav-powered');
      expect(mention?.textContent?.replace(/\s+/g, ' ').trim()).toBe(
        `${fr.nav.poweredBy} ${fr.app.productName}`,
      );
      expect(mention?.querySelector('bdi')?.textContent).toBe(fr.app.productName);

      const el = await showLogo(fixture);

      expect(el.querySelector('nav.shell-nav .nav-powered')).not.toBeNull();
    });

    it('lists Visual identity in the Administration section only with settings.manage', async () => {
      setup();
      const manager = await signIn(TestBed.createComponent(App), {
        ...PROFILE,
        permissions: ['settings.manage'],
      });

      const link = manager.querySelector('nav.shell-nav a[data-admin="branding"]');
      expect(link?.getAttribute('href')).toBe('/administration/identite-visuelle');
      expect(text(link)).toBe(fr.nav.adminBranding);
      TestBed.resetTestingModule();

      setup();
      const accountant = await signIn(TestBed.createComponent(App), {
        ...PROFILE,
        roles: ['ACCOUNTANT'],
        permissions: ['identity.read'],
      });

      expect(accountant.querySelector('nav.shell-nav a[data-admin="branding"]')).toBeNull();
      expect(accountant.querySelector('nav.shell-nav .admin-section')).toBeNull();
    });
  });

  describe('account menu', () => {
    const panel = (el: HTMLElement) => el.querySelector<HTMLElement>('#user-menu-panel')!;
    const trigger = (el: HTMLElement) => el.querySelector<HTMLButtonElement>('button.trigger')!;

    it('is closed at first, with the language switcher and the logout button inside', async () => {
      setup();
      const el = await signIn(TestBed.createComponent(App));

      expect(panel(el).hidden).toBe(true);
      expect(trigger(el).getAttribute('aria-expanded')).toBe('false');
      expect(trigger(el).getAttribute('aria-controls')).toBe('user-menu-panel');
      expect(panel(el).querySelectorAll('app-language-switcher button')).toHaveLength(3);
      expect(text(panel(el).querySelector('button.logout'))).toBe(fr.auth.logout);
    });

    it('opens on click and closes with Escape, giving the focus back to its button', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      const el = await signIn(fixture);

      trigger(el).click();
      await settle(fixture);
      expect(panel(el).hidden).toBe(false);
      expect(trigger(el).getAttribute('aria-expanded')).toBe('true');

      document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
      await settle(fixture);
      expect(panel(el).hidden).toBe(true);
      expect(document.activeElement).toBe(trigger(el));
    });

    it('closes on a click outside, and stays open on a click inside it', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      const el = await signIn(fixture);
      trigger(el).click();
      await settle(fixture);

      el.querySelector<HTMLElement>('.brand-name')!.click();
      await settle(fixture);
      expect(panel(el).hidden).toBe(true);

      trigger(el).click();
      await settle(fixture);
      trigger(el).click();
      await settle(fixture);
      expect(panel(el).hidden).toBe(true);
    });

    it('logs out and closes when « Se déconnecter » is clicked', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      const el = await signIn(fixture);
      trigger(el).click();
      await settle(fixture);

      el.querySelector<HTMLButtonElement>('button.logout')!.click();
      await settle(fixture);

      expect(logout).toHaveBeenCalledTimes(1);
      expect(panel(el).hidden).toBe(true);
    });
  });

  describe('menu', () => {
    const sectionLabels = (el: HTMLElement) =>
      Array.from(el.querySelectorAll('nav.shell-nav .nav-section-label')).map((s) => text(s));

    it('groups the screens: CRM without title, then MODULES, then ADMINISTRATION', async () => {
      setup();
      const el = await signIn(
        TestBed.createComponent(App),
        { ...PROFILE, permissions: ['audit.read'] },
        ['MICE'],
      );

      expect(sectionLabels(el)).toEqual([fr.nav.modules, fr.nav.admin]);
      const order = Array.from(
        el.querySelectorAll('nav.shell-nav .nav-link, nav.shell-nav .nav-section-label'),
      ).map((e) => e.getAttribute('data-crm') ?? e.getAttribute('data-module') ?? text(e));
      expect(order).toEqual([
        'requests',
        'customers',
        'travelers',
        'suppliers',
        'documents',
        fr.nav.modules,
        'MICE',
        fr.nav.admin,
        text(el.querySelector('a.admin-link')),
      ]);
    });

    it('shows no MODULES title without a subscribed module', async () => {
      setup();
      const el = await signIn(TestBed.createComponent(App));

      expect(sectionLabels(el)).toEqual([]);
      expect(el.querySelector('.modules-section')).toBeNull();
    });

    it('lists a subscribed module that is not built as a non-interactive item with a « Bientôt » pill', async () => {
      setup();
      const el = await signIn(TestBed.createComponent(App), PROFILE, ['TRAVEL', 'MICE']);

      const items = Array.from(el.querySelectorAll('nav.shell-nav .nav-link[data-module]'));
      expect(items.map((i) => i.getAttribute('data-module'))).toEqual(['TRAVEL', 'MICE']);
      for (const item of items) {
        expect(item.tagName).toBe('SPAN');
        expect(item.getAttribute('aria-disabled')).toBe('true');
        expect(item.hasAttribute('href')).toBe(false);
        expect(item.hasAttribute('tabindex')).toBe(false);
        expect(text(item.querySelector('.soon-pill'))).toBe(fr.nav.soon);
      }
      expect(text(items[0].querySelector('bdi'))).toBe(fr.module.TRAVEL.name);
    });

    it('makes a built module a link to its route, and keeps the others as « Bientôt »', async () => {
      setup(['TRAVEL']);
      const el = await signIn(TestBed.createComponent(App), PROFILE, ['TRAVEL', 'MICE']);

      const travel = el.querySelector('nav.shell-nav [data-module="TRAVEL"]');
      expect(travel?.tagName).toBe('A');
      expect(travel?.getAttribute('href')).toBe('/travel');
      expect(travel?.querySelector('.soon-pill')).toBeNull();
      const mice = el.querySelector('nav.shell-nav [data-module="MICE"]');
      expect(mice?.tagName).toBe('SPAN');
      expect(text(mice?.querySelector('.soon-pill'))).toBe(fr.nav.soon);
    });

    it('marks only the current screen with aria-current="page"', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      await signIn(fixture);

      await TestBed.inject(Router).navigateByUrl('/requests');
      const el = await settle(fixture);

      const current = Array.from(el.querySelectorAll('nav.shell-nav a[aria-current="page"]'));
      expect(current.map((a) => a.getAttribute('data-crm'))).toEqual(['requests']);
      expect(el.querySelector('a[data-crm="requests"]')?.classList).toContain('active');
      expect(el.querySelector('a[data-crm="customers"]')?.classList).not.toContain('active');
    });
  });

  describe('small screens', () => {
    const toggle = (el: HTMLElement) => el.querySelector<HTMLButtonElement>('.menu-toggle')!;
    const nav = (el: HTMLElement) => el.querySelector<HTMLElement>('nav.shell-nav')!;

    it('has a menu button, closed at first, that opens and closes the panel', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      const el = await signIn(fixture);

      expect(toggle(el).getAttribute('aria-expanded')).toBe('false');
      expect(toggle(el).getAttribute('aria-controls')).toBe('shell-nav');
      expect(toggle(el).getAttribute('aria-label')).toBe(fr.nav.menu);
      expect(nav(el).id).toBe('shell-nav');
      expect(nav(el).classList).not.toContain('open');

      toggle(el).click();
      await settle(fixture);
      expect(toggle(el).getAttribute('aria-expanded')).toBe('true');
      expect(nav(el).classList).toContain('open');
      expect(el.querySelector('.scrim')?.classList).toContain('open');

      toggle(el).click();
      await settle(fixture);
      expect(nav(el).classList).not.toContain('open');
    });

    it('puts the focus on the first menu link when it opens', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      const el = await signIn(fixture);

      toggle(el).click();
      await settle(fixture);
      await settle(fixture);

      expect(document.activeElement).toBe(nav(el).querySelector('a[href]'));
    });

    it('closes with Escape and gives the focus back to the menu button', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      const el = await signIn(fixture);
      toggle(el).click();
      await settle(fixture);
      await settle(fixture);
      expect(document.activeElement).toBe(nav(el).querySelector('a[href]'));
      // Le bouton est masque hors petit ecran (CSS) et jsdom ne focalise pas un element masque :
      // on verifie l'appel a focus().
      const focus = vi.spyOn(toggle(el), 'focus');

      document.dispatchEvent(new KeyboardEvent('keydown', { key: 'Escape' }));
      await settle(fixture);

      expect(nav(el).classList).not.toContain('open');
      expect(focus).toHaveBeenCalledTimes(1);
    });

    it('closes on a click outside (the scrim)', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      const el = await signIn(fixture);
      toggle(el).click();
      await settle(fixture);

      el.querySelector<HTMLElement>('.scrim')!.click();
      await settle(fixture);

      expect(nav(el).classList).not.toContain('open');
    });

    it('closes when the page changes', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      const el = await signIn(fixture);
      toggle(el).click();
      await settle(fixture);
      expect(nav(el).classList).toContain('open');

      await TestBed.inject(Router).navigateByUrl('/customers');
      await settle(fixture);

      expect(nav(el).classList).not.toContain('open');
    });
  });

  describe('breadcrumb', () => {
    const crumbs = (el: HTMLElement) =>
      Array.from(el.querySelectorAll('nav.breadcrumb li')).map((li) => text(li));

    it('shows Home then the section on a screen that declares it, the last one being current', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      await signIn(fixture);

      await TestBed.inject(Router).navigateByUrl('/customers');
      const el = await settle(fixture);

      expect(el.querySelector('nav.breadcrumb')?.getAttribute('aria-label')).toBe(
        fr.nav.breadcrumb,
      );
      expect(crumbs(el)).toEqual([fr.nav.home, fr.nav.customers]);
      expect(el.querySelector('nav.breadcrumb li a')?.getAttribute('href')).toBe('/');
      expect(text(el.querySelector('nav.breadcrumb [aria-current="page"]'))).toBe(fr.nav.customers);
    });

    it('shows the section then the screen in Administration', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      await signIn(fixture);

      await TestBed.inject(Router).navigateByUrl('/administration/journal');
      const el = await settle(fixture);

      expect(crumbs(el)).toEqual([fr.nav.home, fr.nav.admin, fr.nav.adminAudit]);
    });

    it('names a module screen by its translated module name', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      await signIn(fixture, PROFILE, ['TRAVEL']);

      await TestBed.inject(Router).navigateByUrl('/travel');
      const el = await settle(fixture);

      expect(crumbs(el)).toEqual([fr.nav.home, fr.module.TRAVEL.name]);
    });

    it('shows no breadcrumb on a screen without one (home, a detail page)', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      await signIn(fixture);
      expect(fixture.nativeElement.querySelector('nav.breadcrumb')).toBeNull();

      await TestBed.inject(Router).navigateByUrl('/requests');
      expect((await settle(fixture)).querySelector('nav.breadcrumb')).toBeNull();
    });
  });

  describe('skip link', () => {
    it('comes first, and moves the focus to the main area without changing the URL', async () => {
      setup();
      const fixture = TestBed.createComponent(App);
      const el = await signIn(fixture);

      const skip = el.firstElementChild as HTMLAnchorElement;
      expect(skip.classList).toContain('skip-link');
      expect(skip.getAttribute('href')).toBe('#main-content');
      expect(text(skip)).toBe(fr.nav.skipToContent);

      skip.click();

      const main = el.querySelector('main#main-content');
      expect(main?.getAttribute('tabindex')).toBe('-1');
      expect(document.activeElement).toBe(main);
      expect(TestBed.inject(Router).url).toBe('/');
    });
  });
});
