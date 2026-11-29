import { Component, input, output } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';

/**
 * Message d'un ecran : cle de traduction (et ses parametres), ou `detail` deja traduit par le
 * serveur.
 */
export interface Notice {
  readonly kind: 'success' | 'error';
  readonly key?: string;
  readonly params?: Readonly<Record<string, unknown>>;
  readonly detail?: string;
}

/**
 * Bandeau de message (succes ou erreur) avec un bouton Fermer. Le texte est une cle de
 * traduction ou le `detail` du serveur, affiche en texte, jamais en HTML.
 */
@Component({
  selector: 'app-notice',
  imports: [TranslatePipe],
  template: `
    <div
      [class]="'notice notice-' + notice().kind"
      [attr.role]="notice().kind === 'error' ? 'alert' : 'status'"
    >
      <span class="notice-text">
        @if (notice().detail; as detail) {
          {{ detail }}
        } @else {
          {{ notice().key ?? '' | translate: notice().params }}
        }
      </span>
      <button
        type="button"
        class="notice-close"
        [attr.aria-label]="'common.close' | translate"
        (click)="closed.emit()"
      >
        ×
      </button>
    </div>
  `,
  styles: `
    .notice {
      display: flex;
      align-items: center;
      gap: 0.75rem;
      margin-block-end: 1rem;
      padding-block: 0.5rem;
      padding-inline: 1rem;
      border: 1px solid currentColor;
      border-radius: 0.25rem;
    }
    .notice-success {
      background: #ecf7ef;
      color: #1e6b34;
    }
    .notice-error {
      background: var(--color-danger-surface);
      color: var(--color-danger);
    }
    .notice-text {
      flex: 1;
    }
    .notice-close {
      border: none;
      background: transparent;
      color: inherit;
      font-size: 1.25rem;
      line-height: 1;
      cursor: pointer;
    }
  `,
})
export class NoticeBanner {
  readonly notice = input.required<Notice>();
  readonly closed = output<void>();
}
