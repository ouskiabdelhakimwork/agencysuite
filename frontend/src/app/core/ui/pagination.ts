import { Component, input, output } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';

/**
 * Pagination d'une liste : total, boutons Precedent et Suivant, numero de page. `page` part de
 * 0 ; le numero affiche part de 1. Les boutons sont masques s'il n'y a qu'une page.
 */
@Component({
  selector: 'app-pagination',
  imports: [TranslatePipe],
  template: `
    <nav class="pagination" [attr.aria-label]="'common.pagination.label' | translate">
      <span class="total"
        >{{ 'common.pagination.total' | translate }} <bdi>{{ total() }}</bdi></span
      >
      @if (totalPages() > 1) {
        <button
          type="button"
          class="previous"
          [disabled]="disabled() || page() === 0"
          (click)="pageChange.emit(page() - 1)"
        >
          {{ 'common.pagination.previous' | translate }}
        </button>
        <span class="page-number"
          >{{ 'common.pagination.page' | translate }}
          <bdi>{{ page() + 1 }} / {{ totalPages() }}</bdi></span
        >
        <button
          type="button"
          class="next"
          [disabled]="disabled() || page() + 1 >= totalPages()"
          (click)="pageChange.emit(page() + 1)"
        >
          {{ 'common.pagination.next' | translate }}
        </button>
      }
    </nav>
  `,
  styles: `
    .pagination {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.75rem;
      margin-block-start: 1rem;
    }
    .total {
      margin-inline-end: auto;
      color: var(--color-muted);
    }
    button {
      padding-block: 0.25rem;
      padding-inline: 0.75rem;
      border: 1px solid var(--color-border);
      border-radius: 0.25rem;
      background: var(--color-surface);
      color: inherit;
      font: inherit;
      cursor: pointer;
    }
    button:disabled {
      opacity: 0.6;
      cursor: default;
    }
  `,
})
export class Pagination {
  readonly page = input.required<number>();
  readonly totalPages = input.required<number>();
  readonly total = input.required<number>();
  readonly disabled = input(false);
  /** Page demandee (a partir de 0). */
  readonly pageChange = output<number>();
}
