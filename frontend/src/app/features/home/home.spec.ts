import { provideHttpClient } from '@angular/common/http';
import { HttpTestingController, provideHttpClientTesting } from '@angular/common/http/testing';
import { TestBed } from '@angular/core/testing';
import { provideRouter } from '@angular/router';
import { TranslateService, provideTranslateService } from '@ngx-translate/core';
import fr from '../../../../public/i18n/fr.json';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { Home } from './home';

const PROFILE = {
  id: '0190a1b2-0000-7000-8000-000000000001',
  email: 'test.user@example.test',
  fullName: 'Test User',
  agency: { id: '0190a1b2-0000-7000-8000-000000000002', name: 'Agence Test' },
  roles: ['MANAGER'],
  permissions: [] as string[],
};

describe('Home', () => {
  describe('welcome and shortcuts', () => {
    let http: HttpTestingController;

    beforeEach(() => {
      TestBed.configureTestingModule({
        imports: [Home],
        providers: [
          provideRouter([]),
          provideHttpClient(),
          provideHttpClientTesting(),
          provideTranslateService({ fallbackLang: 'fr' }),
        ],
      });
      const translate = TestBed.inject(TranslateService);
      translate.setTranslation('fr', fr);
      translate.use('fr');
      http = TestBed.inject(HttpTestingController);
    });

    async function render(profile?: object): Promise<HTMLElement> {
      const fixture = TestBed.createComponent(Home);
      fixture.detectChanges();
      if (profile) {
        const done = TestBed.inject(CurrentUserService).load();
        http.expectOne('/api/v1/me').flush(profile);
        await done;
      }
      await fixture.whenStable();
      fixture.detectChanges();
      return fixture.nativeElement as HTMLElement;
    }

    const shortcuts = (el: HTMLElement) =>
      Array.from(el.querySelectorAll('a.shortcut')).map((a) => ({
        id: a.getAttribute('data-shortcut'),
        href: a.getAttribute('href'),
        title: a.querySelector('.shortcut-title')?.textContent?.trim(),
      }));

    it('greets the user and names the agency, each isolated in a <bdi>', async () => {
      const el = await render(PROFILE);

      expect(el.querySelector('h1')?.textContent?.replace(/\s+/g, ' ').trim()).toBe(
        `${fr.home.greeting} Test User`,
      );
      expect(el.querySelector('h1 bdi.user-name')?.textContent?.trim()).toBe('Test User');
      expect(el.querySelector('p.agency bdi.agency-name')?.textContent?.trim()).toBe('Agence Test');
    });

    it('links to the five screens every agency user can see, without any permission', async () => {
      const el = await render(PROFILE);

      expect(shortcuts(el)).toEqual([
        { id: 'requests', href: '/requests', title: fr.nav.requests },
        { id: 'customers', href: '/customers', title: fr.nav.customers },
        { id: 'travelers', href: '/travelers', title: fr.nav.travelers },
        { id: 'suppliers', href: '/suppliers', title: fr.nav.suppliers },
        { id: 'documents', href: '/documents', title: fr.nav.documents },
      ]);
    });

    it('adds the Administration shortcuts the permissions allow, in the menu order', async () => {
      const el = await render({ ...PROFILE, permissions: ['audit.read', 'user.manage'] });

      expect(shortcuts(el).map((s) => s.href)).toEqual([
        '/requests',
        '/customers',
        '/travelers',
        '/suppliers',
        '/documents',
        '/administration/utilisateurs',
        '/administration/journal',
      ]);
    });

    it('adds the Visual identity shortcut with settings.manage, last in the Administration group', async () => {
      const el = await render({
        ...PROFILE,
        permissions: ['audit.read', 'user.manage', 'settings.manage'],
      });

      expect(shortcuts(el).slice(-3)).toEqual([
        {
          id: 'users',
          href: '/administration/utilisateurs',
          title: fr.nav.adminUsers,
        },
        { id: 'audit', href: '/administration/journal', title: fr.nav.adminAudit },
        {
          id: 'branding',
          href: '/administration/identite-visuelle',
          title: fr.nav.adminBranding,
        },
      ]);
    });

    it('adds only the one Administration shortcut the permission allows', async () => {
      const el = await render({ ...PROFILE, permissions: ['audit.read'] });

      expect(shortcuts(el).map((s) => s.id)).toEqual([
        'requests',
        'customers',
        'travelers',
        'suppliers',
        'documents',
        'audit',
      ]);
    });

    it('shows neither greeting nor shortcut until the profile is loaded', async () => {
      const el = await render();

      expect(el.querySelector('h1')).toBeNull();
      expect(el.querySelector('a.shortcut')).toBeNull();
    });

    it('shows no figure: a fake dashboard is out of scope, only real shortcuts', async () => {
      const el = await render(PROFILE);

      expect(el.querySelectorAll('.shortcut-text').length).toBe(5);
      expect(el.querySelector('button')).toBeNull();
    });
  });
});
