import { Component, ElementRef, afterNextRender, inject, input, output } from '@angular/core';
import { RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { DuplicateCandidate, isDuplicateCriterion } from '../api/crm';

/** Cles des criteres communs, sans doublon ; un critere inconnu a un libelle neutre. */
export function criterionKeys(candidate: DuplicateCandidate): string[] {
  const keys = candidate.criteria.map((c) =>
    isDuplicateCriterion(c) ? `crm.duplicate.criterion.${c}` : 'crm.duplicate.criterion.unknown',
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
      <h2 id="duplicate-title" class="title">{{ 'crm.duplicate.title' | translate }}</h2>
      <p class="message">{{ 'crm.duplicate.message' | translate }}</p>
      <ul class="candidates">
        @for (c of candidates(); track c.id) {
          <li class="candidate">
            <bdi class="candidate-name">{{ c.name }}</bdi>
            <span class="criteria"
              >{{ 'crm.duplicate.criteria' | translate }}
              @for (key of keys(c); track key; let last = $last) {
                <span class="criterion">{{ key | translate }}</span>{{ last ? '' : ', ' }}
              }
            </span>
            <a class="open" [routerLink]="[basePath(), c.id]" target="_blank" rel="noopener">{{
              'crm.duplicate.open' | translate
            }}</a>
          </li>
        }
      </ul>
      <div class="buttons">
        <button type="button" class="cancel" (click)="cancelled.emit()">
          {{ 'common.cancel' | translate }}
        </button>
        <button type="button" class="confirm" [disabled]="busy()" (click)="confirmed.emit()">
          {{ 'crm.duplicate.confirm' | translate }}
        </button>
      </div>
    </div>
  `,
  styles: `
    .backdrop {
      position: fixed;
      inset: 0;
      background: rgb(0 0 0 / 35%);
      z-index: 10;
    }
    .dialog {
      position: fixed;
      inset-block-start: 15%;
      inset-inline: 0;
      margin-inline: auto;
      inline-size: min(34rem, calc(100% - 2rem));
      max-block-size: 70vh;
      overflow-y: auto;
      padding-block: 1.25rem;
      padding-inline: 1.5rem;
      border-radius: 0.5rem;
      background: var(--color-surface);
      box-shadow: 0 0.5rem 2rem rgb(0 0 0 / 20%);
      z-index: 11;
    }
    .title {
      margin-block: 0 0.75rem;
      font-size: 1.125rem;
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
      border-block-end: 1px solid var(--color-border);
    }
    .candidate-name {
      font-weight: 600;
    }
    .criteria {
      color: var(--color-muted);
      font-size: 0.875rem;
    }
    .open {
      margin-inline-start: auto;
      color: var(--color-primary);
    }
    .buttons {
      display: flex;
      justify-content: flex-end;
      gap: 0.5rem;
    }
    button {
      padding-block: 0.375rem;
      padding-inline: 1rem;
      border: 1px solid var(--color-border);
      border-radius: 0.25rem;
      background: transparent;
      color: inherit;
      font: inherit;
      cursor: pointer;
    }
    .confirm {
      border-color: var(--color-primary);
      background: var(--color-primary);
      color: #fff;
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
