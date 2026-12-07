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
})
export class NoticeBanner {
  readonly notice = input.required<Notice>();
  readonly closed = output<void>();
}
