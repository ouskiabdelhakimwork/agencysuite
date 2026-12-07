import { Component, ElementRef, afterNextRender, inject, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { DuplicateCandidate, isDuplicateCriterion } from '../api/crm';

/** Cles des criteres communs, sans doublon ; un critere inconnu a un libelle neutre. */
export function criterionKeys(candidate: DuplicateCandidate): string[] {
  const keys = candidate.criteria.map((c) =>
    isDuplicateCriterion(c)
      ? `common.duplicate.criterion.${c}`
      : 'common.duplicate.criterion.unknown',
  );
  return [...new Set(keys)];
}

/**
 * Fenetre « Doublon probable » (409 possible-duplicate) : fiches semblables avec leurs criteres
 * communs traduits et un lien « Ouvrir cette fiche » (nouvel onglet : la saisie en cours est
 * gardee). « Enregistrer quand meme » laisse l'appelant renvoyer la meme requete avec
 * `confirmDuplicate: true`. Jamais de date de naissance (le serveur ne la renvoie pas).
 */
@Component({
  selector: 'app-duplicate-dialog',
  imports: [RouterLink, TranslatePipe],
  template: `
    <div class="backdrop" (click)="cancelled.emit()"></div>
    <div
      class="dialog"
      role="dialog"
      aria-modal="true"
      aria-labelledby="duplicate-title"
      (keydown.escape)="cancelled.emit()"
    >
      <h2 id="duplicate-title" class="title">{{ 'common.duplicate.title' | translate }}</h2>
      <p class="message">{{ 'common.duplicate.message' | translate }}</p>
      <ul class="candidates">
        @for (c of candidates(); track c.id) {
          <li class="candidate">
            <bdi class="candidate-name">{{ c.name }}</bdi>
            <span class="criteria"
              >{{ 'common.duplicate.criteria' | translate }}
              @for (key of keys(c); track key; let last = $last) {
                <span class="criterion">{{ key | translate }}</span>{{ last ? '' : ', ' }}
              }
            </span>
            <a class="open" [routerLink]="[basePath(), c.id]" target="_blank" rel="noopener">{{
              'common.duplicate.open' | translate
            }}</a>
          </li>
        }
      </ul>
      <div class="buttons">
        <button type="button" class="cancel" (click)="cancelled.emit()">
          {{ 'common.cancel' | translate }}
        </button>
        <button
          type="button"
          class="confirm primary"
          [disabled]="busy()"
          (click)="confirmed.emit()"
        >
          {{ 'common.duplicate.confirm' | translate }}
        </button>
      </div>
    </div>
  `,
  styles: `
    .dialog {
      inset-block-start: 15%;
      inline-size: min(34rem, calc(100% - 2rem));
      max-block-size: 70vh;
    }
    .message {
      margin-block: 0 1rem;
    }
    .candidates {
      margin-block: 0 1.25rem;
      padding: 0;
      list-style: none;
    }
    .candidate {
      display: flex;
      flex-wrap: wrap;
      align-items: baseline;
      gap: 0.25rem 0.75rem;
      padding-block: 0.5rem;
      border-block-end: 1px solid var(--divider);
    }
    .candidate-name {
      font-weight: 600;
    }
    .criteria {
      color: var(--text-muted);
      font-size: 0.875rem;
    }
    .open {
      margin-inline-start: auto;
    }
  `,
})
export class DuplicateDialog {
  readonly candidates = input.required<readonly DuplicateCandidate[]>();
  /** Route des fiches : `/customers` ou `/travelers`. */
  readonly basePath = input.required<string>();
  readonly busy = input(false);

  readonly confirmed = output<void>();
  readonly cancelled = output<void>();

  protected readonly keys = criterionKeys;

  constructor() {
    const host = inject<ElementRef<HTMLElement>>(ElementRef);
    // Focus sur « Annuler » : enregistrer un doublon n'est jamais le choix par defaut.
    afterNextRender(() => host.nativeElement.querySelector<HTMLButtonElement>('.cancel')?.focus());
  }
}
