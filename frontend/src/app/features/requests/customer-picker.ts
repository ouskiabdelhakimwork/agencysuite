import { Component, inject, input, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { TranslatePipe } from '@ngx-translate/core';
import { Subject, catchError, map, of, switchMap } from 'rxjs';
import { CustomerItem, CustomerResponse, CustomersApi } from '../../core/api/customers-api';
import { RequestCustomer } from '../../core/api/requests-api';
import { SearchBox } from '../../core/ui/search-box';
import { QuickCustomerDialog } from './quick-customer-dialog';

/** Nombre de clients proposes par la recherche. */
export const CUSTOMER_SEARCH_SIZE = 10;

/**
 * Choix du client d'une demande : recherche dans les clients **actifs** (pause de saisie, appel
 * precedent annule), ou creation rapide (« Nouveau client ») ; le client choisi ou cree est emis.
 * Un client deja choisi s'affiche avec un bouton « Changer ».
 */
@Component({
  selector: 'app-customer-picker',
  imports: [TranslatePipe, SearchBox, QuickCustomerDialog],
  template: `
    @if (customer() && !changing()) {
      <div class="picked">
        <bdi class="picked-name">{{ customer()?.name }}</bdi>
        @if (!disabled()) {
          <button type="button" class="change-customer" (click)="change()">
            {{ 'crm.requests.customerPicker.change' | translate }}
          </button>
        }
      </div>
    } @else {
      <div class="picker">
        <app-search-box
          class="customer-search"
          labelKey="crm.requests.customerPicker.search"
          (search)="search($event)"
        />
        <button
          type="button"
          class="new-customer"
          [disabled]="disabled()"
          (click)="creating.set(true)"
        >
          {{ 'crm.requests.customerPicker.new' | translate }}
        </button>
        @if (customer()) {
          <button type="button" class="keep-customer" (click)="changing.set(false)">
            {{ 'common.cancel' | translate }}
          </button>
        }
      </div>
      @if (results(); as found) {
        @if (found.length === 0) {
          <p class="empty">{{ 'crm.list.empty' | translate }}</p>
        } @else {
          <ul class="results">
            @for (c of found; track c.id) {
              <li [attr.data-id]="c.id">
                <button type="button" class="pick" [disabled]="disabled()" (click)="pick(c)">
                  <bdi>{{ c.name }}</bdi>
                </button>
                @if (c.city) {
                  <bdi class="city">{{ c.city }}</bdi>
                }
              </li>
            }
          </ul>
        }
      }
    }
    @if (creating()) {
      <app-quick-customer-dialog
        (created)="createdCustomer($event)"
        (cancelled)="creating.set(false)"
      />
    }
  `,
  styles: `
    :host {
      display: block;
    }
    .picked,
    .picker {
      display: flex;
      flex-wrap: wrap;
      align-items: center;
      gap: 0.5rem;
    }
    .picked-name {
      font-weight: 600;
    }
    .customer-search {
      flex: 1 1 14rem;
    }
    .results {
      margin-block: 0.5rem 0;
      padding: 0;
      list-style: none;
    }
    .results li {
      display: flex;
      align-items: center;
      gap: 0.75rem;
      border-block-end: 1px solid var(--color-border);
    }
    .pick {
      flex: 1;
      border: none;
      background: transparent;
      text-align: start;
    }
    .city,
    .empty {
      color: var(--color-muted);
      font-size: 0.875rem;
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
  `,
})
export class CustomerPicker {
  private readonly api = inject(CustomersApi);

  readonly customer = input<RequestCustomer | null>(null);
  readonly disabled = input(false);
  readonly picked = output<RequestCustomer>();

  protected readonly changing = signal(false);
  protected readonly creating = signal(false);
  /** Resultats de la recherche ; null tant que rien n'est cherche. */
  protected readonly results = signal<readonly CustomerItem[] | null>(null);
  private readonly searches = new Subject<string>();

  constructor() {
    this.searches
      .pipe(
        switchMap((q) =>
          q.trim() === ''
            ? of(null)
            : this.api.list({ q, archived: false, size: CUSTOMER_SEARCH_SIZE }).pipe(
                map((page) => page.items),
                catchError(() => of([])),
              ),
        ),
        takeUntilDestroyed(),
      )
      .subscribe((items) => this.results.set(items));
  }

  protected search(q: string): void {
    this.searches.next(q);
  }

  protected change(): void {
    this.results.set(null);
    this.changing.set(true);
  }

  protected pick(c: CustomerItem): void {
    this.select({ id: c.id, name: c.name, type: c.type });
  }

  protected createdCustomer(c: CustomerResponse): void {
    this.creating.set(false);
    this.select({ id: c.id, name: c.name, type: c.type });
  }

  private select(customer: RequestCustomer): void {
    this.changing.set(false);
    this.results.set(null);
    this.picked.emit(customer);
  }
}
