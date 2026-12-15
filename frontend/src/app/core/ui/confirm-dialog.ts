import { Component, ElementRef, afterNextRender, inject, input, output } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { FileName } from './file-name';

/** Style du bouton de confirmation : danger (archiver, supprimer...) ou primaire (action positive). */
export type ConfirmTone = 'danger' | 'primary';

/**
 * Petit dialogue de confirmation (jamais window.confirm). Le parent l'affiche avec @if et
 * reagit a `confirmed` ou `cancelled`. Les textes sont des cles de traduction ; `subject`
 * (nom, e-mail) est affiche isole dans un <bdi>, jamais en HTML. `tone` : 'danger' par defaut.
 */
@Component({
  selector: 'app-confirm-dialog',
  imports: [TranslatePipe, FileName],
  template: `
    <div class="backdrop" (click)="cancelled.emit()"></div>
    <div
      class="dialog"
      role="alertdialog"
      aria-modal="true"
      [attr.aria-labelledby]="'confirm-title'"
      (keydown.escape)="cancelled.emit()"
    >
      <h2 id="confirm-title" class="title">{{ titleKey() | translate }}</h2>
      @if (subject(); as s) {
        <p class="subject">
          @if (subjectIsFile()) {
            <app-file-name [name]="s" />
          } @else {
            <bdi>{{ s }}</bdi>
          }
        </p>
      }
      <p class="message">{{ messageKey() | translate }}</p>
      <div class="buttons">
        <button type="button" class="cancel" (click)="cancelled.emit()">
          {{ cancelKey() | translate }}
        </button>
        <button
          type="button"
          class="confirm"
          [class.danger]="tone() === 'danger'"
          [class.primary]="tone() === 'primary'"
          (click)="confirmed.emit()"
        >
          {{ confirmKey() | translate }}
        </button>
      </div>
    </div>
  `,
  styles: `
    .dialog {
      inset-block-start: 20%;
      inline-size: min(28rem, calc(100% - 2rem));
    }
    .subject {
      margin-block: 0 0.5rem;
      font-weight: 600;
    }
    .message {
      margin-block: 0 1.25rem;
    }
    // Action positive (tone « primary ») : vert de confirmation, pas le rouge de marque, que l'on
    // confondrait avec le bouton danger.
    // Texte blanc : sur ce vert, jamais la couleur de texte de la couleur principale de l'agence.
    .confirm.primary {
      border-color: var(--success);
      background: var(--success);
      color: var(--on-color);
    }
  `,
})
export class ConfirmDialog {
  readonly titleKey = input.required<string>();
  readonly messageKey = input.required<string>();
  readonly confirmKey = input.required<string>();
  /** Libelle du bouton qui ferme sans agir : « Annuler » par defaut, plus precis quand « Annuler » preterait a confusion. */
  readonly cancelKey = input('common.cancel');
  readonly subject = input<string | null>(null);
  /** Le sujet est un nom de fichier : nom et extension affiches a part (voir FileName). */
  readonly subjectIsFile = input(false);
  readonly tone = input<ConfirmTone>('danger');

  readonly confirmed = output<void>();
  readonly cancelled = output<void>();

  constructor() {
    const host = inject<ElementRef<HTMLElement>>(ElementRef);
    // Focus sur « Annuler » : une action sensible n'est jamais confirmee par un Entree reflexe.
    afterNextRender(() => host.nativeElement.querySelector<HTMLButtonElement>('.cancel')?.focus());
  }
}
