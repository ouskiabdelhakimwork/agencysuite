import { Component, inject, input, output, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subject, catchError, firstValueFrom, map, of, switchMap } from 'rxjs';
import { CUSTOMER_TYPES, CustomerItem, CustomersApi } from '../../core/api/customers-api';
import { TravelerCustomer, TravelerResponse, TravelersApi } from '../../core/api/travelers-api';
import { Notice, NoticeBanner } from '../../core/ui/notice';
import { SearchBox } from '../../core/ui/search-box';
import { enumKey, errorNotice, successNotice } from '../crm-shared';

/** Nombre de clients proposes par la recherche de rattachement. */
export const CUSTOMER_SEARCH_SIZE = 10;

/**
 * Section « Clients rattaches » d'un voyageur : liste avec lien vers chaque fiche, rattachement
 * (recherche dans les clients actifs) et detachement. Un 409 customer-archived affiche le
 * message du serveur. La fiche mise a jour est transmise au parent (`updated`).
 */
@Component({
  selector: 'app-traveler-customers',
  imports: [RouterLink, TranslatePipe, SearchBox, NoticeBanner],
  host: { class: 'embedded' },
  templateUrl: './traveler-customers.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss'],
})
export class TravelerCustomers {
  private readonly api = inject(TravelersApi);
  private readonly customersApi = inject(CustomersApi);

  readonly traveler = input.required<TravelerResponse>();
  readonly canWrite = input(false);
  readonly updated = output<TravelerResponse>();

  protected readonly busy = signal(false);
  protected readonly notice = signal<Notice | null>(null);
  protected readonly linking = signal(false);
  protected readonly candidates = signal<readonly CustomerItem[] | null>(null);
  private readonly searches = new Subject<string>();

  constructor() {
    this.searches
      .pipe(
        switchMap((q) =>
          q.trim() === ''
            ? of(null)
            : this.customersApi.list({ q, size: CUSTOMER_SEARCH_SIZE }).pipe(
                map((page) => page.items),
                catchError(() => of([])),
              ),
        ),
        takeUntilDestroyed(),
      )
      .subscribe((items) => this.candidates.set(items));
  }

  protected typeKey(type: string): string {
    return enumKey('crm.customerType', CUSTOMER_TYPES, type);
  }

  protected openLink(): void {
    this.candidates.set(null);
    this.notice.set(null);
    this.linking.set(true);
  }

  protected closeLink(): void {
    this.linking.set(false);
  }

  protected search(q: string): void {
    this.searches.next(q);
  }

  protected async link(customer: CustomerItem): Promise<void> {
    this.busy.set(true);
    try {
      const fresh = await firstValueFrom(this.api.link(this.traveler().id, customer.id));
      this.linking.set(false);
      this.notice.set(successNotice('crm.travelers.customers.linked'));
      this.updated.emit(fresh);
    } catch (error) {
      // 409 customer-archived : message du serveur.
      this.notice.set(errorNotice(error));
    } finally {
      this.busy.set(false);
    }
  }

  protected async unlink(customer: TravelerCustomer): Promise<void> {
    const traveler = this.traveler();
    this.busy.set(true);
    try {
      await firstValueFrom(this.api.unlink(traveler.id, customer.id));
      this.notice.set(successNotice('crm.travelers.customers.unlinked'));
      // 204 sans corps : le lien est retire de la fiche affichee.
      this.updated.emit({
        ...traveler,
        customers: traveler.customers.filter((c) => c.id !== customer.id),
      });
    } catch (error) {
      this.notice.set(errorNotice(error));
    } finally {
      this.busy.set(false);
    }
  }

  protected dismissNotice(): void {
    this.notice.set(null);
  }
}
