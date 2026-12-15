import { CdkTrapFocus } from '@angular/cdk/a11y';
import { BreakpointObserver } from '@angular/cdk/layout';
import {
  Component,
  ElementRef,
  Injector,
  afterNextRender,
  computed,
  effect,
  inject,
  signal,
  viewChild,
} from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import {
  ActivatedRouteSnapshot,
  NavigationEnd,
  Router,
  RouterLink,
  RouterLinkActive,
  RouterOutlet,
} from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { filter, map } from 'rxjs';
import { AuthService } from './core/auth/auth.service';
import { CurrentUserService, isAccessDenied } from './core/auth/current-user.service';
import { BrandingService } from './core/branding/branding.service';
import { LanguageSwitcher } from './core/i18n/language-switcher';
import { BUILT_MODULES } from './core/modules/built-modules';
import { ModuleAccessService } from './core/modules/module-access.service';
import { MODULE_CODES, modulePath } from './core/modules/module-code';
import { ADMIN_LINKS, CRM_LINKS } from './core/shell/nav-links';
import { UserMenu } from './core/shell/user-menu';
import { ShellNotice } from './core/ui/shell-notice.service';

/** A partir de cette largeur, le menu est une colonne fixe ; en dessous, un panneau coulissant. */
const DESKTOP_QUERY = '(min-width: 64rem)';

/** Cles de traduction du fil d'Ariane d'une route (`data.crumbs`), de la plus profonde. */
function routeCrumbs(snapshot: ActivatedRouteSnapshot): readonly string[] {
  let route: ActivatedRouteSnapshot | null = snapshot;
  let crumbs: readonly string[] = [];
  while (route) {
    const declared: unknown = route.data['crumbs'];
    if (Array.isArray(declared)) {
      crumbs = declared.filter((key): key is string => typeof key === 'string');
    }
    route = route.firstChild;
  }
  return crumbs;
}

/**
 * Coquille de l'application : en-tete (marque, compte), menu lateral par sections, fil d'Ariane
 * et zone de contenu. Sous 1024 px le menu devient un panneau coulissant (Echap, clic a
 * l'exterieur ou changement de page le ferment).
 */
@Component({
  selector: 'app-root',
  imports: [
    RouterOutlet,
    RouterLink,
    RouterLinkActive,
    TranslatePipe,
    LanguageSwitcher,
    UserMenu,
    CdkTrapFocus,
  ],
  templateUrl: './app.html',
  styleUrl: './app.scss',
  host: { '(document:keydown.escape)': 'closeMenu(true)' },
})
export class App {
  protected readonly auth = inject(AuthService);
  protected readonly user = inject(CurrentUserService);
  protected readonly access = inject(ModuleAccessService);
  protected readonly notice = inject(ShellNotice);
  protected readonly branding = inject(BrandingService);
  private readonly router = inject(Router);
  private readonly injector = inject(Injector);
  private readonly builtModules = inject(BUILT_MODULES);
  private readonly mainElement = viewChild<ElementRef<HTMLElement>>('main');
  private readonly toggleElement = viewChild<ElementRef<HTMLElement>>('toggle');
  private readonly navElement = viewChild<ElementRef<HTMLElement>>('nav');

  /** Modules actifs, dans l'ordre du catalogue (affichage seulement : le serveur controle l'acces). */
  protected readonly menu = computed(() =>
    MODULE_CODES.filter((code) => this.access.has(code)).map((code) => ({
      code,
      path: '/' + modulePath(code),
      // Souscrit mais pas encore construit : pastille « Bientot », non cliquable.
      built: this.builtModules.includes(code),
    })),
  );

  /** Liens du CRM, des que le profil d'agence est charge (aucune permission de lecture requise). */
  protected readonly crmMenu = computed(() => (this.user.profile() ? CRM_LINKS : []));

  /** Liens d'administration autorises (confort d'affichage : le serveur controle l'acces). */
  protected readonly adminMenu = computed(() =>
    ADMIN_LINKS.filter((link) => this.user.has(link.permission)),
  );

  protected readonly denied = computed(() => isAccessDenied(this.user.state()));

  /** Logo de l'agence (adresse temporaire) : seulement pour une session ouverte dont le compte est accepte. */
  protected readonly logoUrl = computed(() => (this.showNav() ? this.branding.logoUrl() : null));
  /** Texte alternatif du logo : le nom de l'agence. */
  protected readonly agencyName = computed(() => this.user.profile()?.agency.name ?? '');

  protected readonly loading = computed(
    () => this.auth.state() === 'initializing' || this.user.state() === 'loading',
  );

  /** Menu et compte seulement pour une session ouverte ; le compte refuse n'a rien a y voir. */
  protected readonly signedIn = computed(() => this.auth.state() === 'authenticated');
  protected readonly showNav = computed(() => this.signedIn() && !this.denied());

  /** Panneau du menu ouvert (petits ecrans). */
  protected readonly menuOpen = signal(false);

  private readonly url = toSignal(
    this.router.events.pipe(
      filter((event) => event instanceof NavigationEnd),
      map(() => this.router.url),
    ),
    { initialValue: this.router.url },
  );

  /** Fil d'Ariane de l'ecran courant (vide : aucun fil, par exemple l'accueil ou une fiche). */
  protected readonly crumbs = computed(() => {
    this.url();
    return routeCrumbs(this.router.routerState.snapshot.root);
  });

  constructor() {
    // Les modules et le profil sont charges par AuthService apres la connexion.
    effect(() => {
      if (this.denied()) {
        void this.router.navigateByUrl('/acces-refuse');
      }
    });

    // Changement de page : le panneau se ferme.
    this.router.events
      .pipe(
        filter((event) => event instanceof NavigationEnd),
        takeUntilDestroyed(),
      )
      .subscribe(() => this.closeMenu());

    // Le panneau n'existe qu'en petit ecran : un agrandissement le referme.
    inject(BreakpointObserver)
      .observe(DESKTOP_QUERY)
      .pipe(takeUntilDestroyed())
      .subscribe((state) => {
        if (state.matches) {
          this.closeMenu();
        }
      });
  }

  protected toggleMenu(): void {
    if (this.menuOpen()) {
      this.closeMenu(true);
      return;
    }
    this.menuOpen.set(true);
    // Le focus entre dans le panneau (le piege du CDK le garde jusqu'a la fermeture).
    afterNextRender(
      () => {
        // Fermé entre-temps (Echap tres vite) : le focus ne doit pas etre repris.
        if (this.menuOpen()) {
          this.navElement()?.nativeElement.querySelector<HTMLElement>('a[href]')?.focus();
        }
      },
      { injector: this.injector },
    );
  }

  /** Ferme le panneau ; `restoreFocus` rend le focus au bouton quand il etait dans le panneau. */
  protected closeMenu(restoreFocus = false): void {
    if (!this.menuOpen()) {
      return;
    }
    this.menuOpen.set(false);
    if (restoreFocus) {
      this.toggleElement()?.nativeElement.focus();
    }
  }

  /** Lien « Aller au contenu » : le focus passe a la zone principale (sans changer l'URL). */
  protected skipToContent(event: Event): void {
    event.preventDefault();
    this.mainElement()?.nativeElement.focus();
  }

  protected retry(): void {
    void this.access.refresh();
  }

  protected logout(): void {
    this.auth.logout();
  }
}
