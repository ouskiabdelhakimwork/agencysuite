import { Component, ElementRef, computed, inject, input, output, signal } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { MeResponse } from '../api/me-api';
import { SYSTEM_ROLES } from '../api/users-api';
import { LanguageSwitcher } from '../i18n/language-switcher';
import { initials } from '../ui/initials';

/**
 * Compte de l'utilisateur dans l'en-tête : pastille du rôle principal, avatar (initiales), nom et
 * agence. Le bouton ouvre un petit panneau avec le sélecteur de langue et la déconnexion.
 *
 * Panneau de type « disclosure » : `aria-expanded` sur le bouton, panneau masqué (`hidden`) tant qu'il
 * est fermé, fermé par Échap (le focus revient au bouton), un clic à l'extérieur ou la sortie du focus.
 * Les noms viennent du serveur : isolés dans des <bdi>, affichés en texte, jamais en HTML.
 */
@Component({
  selector: 'app-user-menu',
  imports: [TranslatePipe, LanguageSwitcher],
  host: {
    '(document:click)': 'onDocumentClick($event)',
    '(document:keydown.escape)': 'onEscape()',
    '(focusout)': 'onFocusOut($event)',
  },
  template: `
    <div class="user-menu">
      @if (primaryRole(); as role) {
        <span class="role-pill">{{ 'role.' + role + '.name' | translate }}</span>
      }
      <button
        type="button"
        class="trigger"
        aria-controls="user-menu-panel"
        [attr.aria-expanded]="open()"
        (click)="toggle()"
      >
        <span class="avatar" aria-hidden="true">{{ avatarText() }}</span>
        @if (profile(); as p) {
          <!-- Noms latins dans une interface arabe : isolés pour garder leur sens de lecture. -->
          <span class="account">
            <bdi class="user-name">{{ p.fullName }}</bdi>
            <bdi class="agency-name">{{ p.agency.name }}</bdi>
          </span>
        }
        <span class="sr-only">{{ 'shell.account' | translate }}</span>
        <svg class="chevron" viewBox="0 0 10 6" aria-hidden="true" focusable="false">
          <path
            d="M1 1l4 4 4-4"
            fill="none"
            stroke="currentColor"
            stroke-width="1.5"
            stroke-linecap="round"
            stroke-linejoin="round"
          />
        </svg>
      </button>
      <div class="panel" id="user-menu-panel" [hidden]="!open()" (click)="close()">
        <app-language-switcher />
        <button type="button" class="logout" (click)="loggedOut.emit()">
          {{ 'auth.logout' | translate }}
        </button>
      </div>
    </div>
  `,
  styles: `
    :host {
      display: block;
      position: relative;
    }
    .user-menu {
      display: flex;
      align-items: center;
      gap: 0.75rem;
    }
    .role-pill {
      padding-block: 0.25rem;
      padding-inline: 0.75rem;
      border-radius: var(--radius-pill);
      background: var(--danger-bg);
      color: var(--danger);
      font-size: 0.8125rem;
      font-weight: 600;
      white-space: nowrap;
    }
    .trigger {
      min-block-size: 0;
      gap: 0.75rem;
      padding-block: 0.25rem;
      padding-inline: 0.5rem;
      border: none;
      border-radius: var(--radius-control);
      background: transparent;
      color: var(--header-fg, var(--text));
      font-weight: 400;
      text-align: start;
    }
    .avatar {
      display: grid;
      place-items: center;
      flex: none;
      inline-size: 2.5rem;
      block-size: 2.5rem;
      border-radius: 50%;
      background: var(--accent-soft);
      color: var(--on-color);
      font-size: 0.875rem;
      font-weight: 700;
    }
    .account {
      display: flex;
      flex-direction: column;
      line-height: 1.25;
    }
    .user-name {
      font-weight: 700;
    }
    .agency-name {
      color: var(--header-muted, var(--text-muted));
      font-size: 0.875rem;
    }
    .chevron {
      flex: none;
      inline-size: 0.75rem;
      block-size: 0.5rem;
    }
    .panel {
      position: absolute;
      inset-block-start: calc(100% + 0.5rem);
      inset-inline-end: 0;
      z-index: 50;
      display: flex;
      flex-direction: column;
      gap: 0.75rem;
      inline-size: max-content;
      min-inline-size: 14rem;
      max-inline-size: calc(100vw - 2rem);
      padding: 1rem;
      border: 1px solid var(--border);
      border-radius: var(--radius-card);
      background: var(--surface-card);
      color: var(--text);
      box-shadow: var(--shadow-popover);
    }
    .panel[hidden] {
      display: none;
    }
    .sr-only {
      position: absolute;
      inline-size: 1px;
      block-size: 1px;
      overflow: hidden;
      clip-path: inset(50%);
      white-space: nowrap;
    }
    @media (min-width: 64rem) {
      .trigger:hover {
        background: var(--surface-subtle);
      }
    }
    @media (max-width: 47.9375rem) {
      .role-pill,
      .account,
      .chevron {
        display: none;
      }
    }
  `,
})
export class UserMenu {
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);

  /** Profil de l'utilisateur ; absent tant qu'il n'est pas chargé (le bouton reste utilisable). */
  readonly profile = input<MeResponse | null>(null);
  /** Demande de déconnexion. */
  readonly loggedOut = output<void>();

  protected readonly open = signal(false);

  /** Premier rôle connu dans l'ordre du catalogue (affichage seulement) ; aucun pour un rôle inconnu. */
  protected readonly primaryRole = computed(
    () => SYSTEM_ROLES.find((role) => this.profile()?.roles.includes(role)) ?? null,
  );
  protected readonly avatarText = computed(() => initials(this.profile()?.fullName));

  protected toggle(): void {
    this.open.update((value) => !value);
  }

  protected close(): void {
    this.open.set(false);
  }

  protected onEscape(): void {
    if (this.open()) {
      this.open.set(false);
      this.host.nativeElement.querySelector<HTMLButtonElement>('button.trigger')?.focus();
    }
  }

  protected onDocumentClick(event: Event): void {
    if (this.open() && !this.host.nativeElement.contains(event.target as Node | null)) {
      this.open.set(false);
    }
  }

  protected onFocusOut(event: FocusEvent): void {
    const next = event.relatedTarget as Node | null;
    if (this.open() && next && !this.host.nativeElement.contains(next)) {
      this.open.set(false);
    }
  }
}
