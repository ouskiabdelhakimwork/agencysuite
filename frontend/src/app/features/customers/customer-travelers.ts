import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Subject, catchError, firstValueFrom, map, of, switchMap } from 'rxjs';
import { PageResponse } from '../../core/api/crm';
import { CustomerResponse } from '../../core/api/customers-api';
import { TravelerItem, TravelersApi } from '../../core/api/travelers-api';
import { countryName } from '../../core/i18n/countries';
import { LanguageService } from '../../core/i18n/language.service';
import { Notice, NoticeBanner } from '../../core/ui/notice';
import { Pagination } from '../../core/ui/pagination';
import { SearchBox } from '../../core/ui/search-box';
import { LoadState, errorNotice, successNotice } from '../crm-shared';

/** Nombre de voyageurs proposes par la recherche de rattachement. */
export const LINK_SEARCH_SIZE = 10;

/**
 * Onglet « Voyageurs » d'un client : voyageurs rattaches (`GET /api/v1/travelers?customerId=`),
 * rattachement d'un voyageur existant (recherche puis `PUT /travelers/{id}/customers/{customerId}`),
 * detachement, et creation d'un voyageur a partir du client (`/travelers/new?customerId=`).
 */
@Component({
  selector: 'app-customer-travelers',
  imports: [RouterLink, TranslatePipe, SearchBox, Pagination, NoticeBanner],
  host: { class: 'embedded' },
  templateUrl: './customer-travelers.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss'],
})
export class CustomerTravelers {
  private readonly api = inject(TravelersApi);
  private readonly router = inject(Router);
  private readonly language = inject(LanguageService);

  readonly customer = input.required<CustomerResponse>();
  readonly canWrite = input(false);

  private readonly customerId = computed(() => this.customer().id);
  protected readonly lang = computed(() => this.language.current().code);

  protected readonly state = signal<LoadState>('loading');
  protected readonly result = signal<PageResponse<TravelerItem> | null>(null);
  protected readonly busy = signal(false);
  protected readonly notice = signal<Notice | null>(null);
  protected readonly linking = signal(false);
  /** Resultats de la recherche de rattachement ; null tant que rien n'est cherche. */
  protected readonly candidates = signal<readonly TravelerItem[] | null>(null);
  private readonly searches = new Subject<string>();

  constructor() {
    // Le parent remplace la fiche apres chaque changement : on ne recharge que si le client change.
    effect(() => {
      const id = this.customerId();
      untracked(() => void this.load(id, 0));
    });
    this.searches
      .pipe(
        switchMap((q) =>
          q.trim() === ''
            ? of(null)
            : this.api.list({ q, size: LINK_SEARCH_SIZE }).pipe(
                map((page) => page.items),
                catchError(() => of([])),
              ),
        ),
        takeUntilDestroyed(),
      )
      .subscribe((items) => this.candidates.set(items));
  }

  protected countryLabel(code: string | null): string | null {
    return countryName(code, this.lang());
  }

  protected goTo(page: number): void {
    void this.load(this.customerId(), page);
  }

  protected retry(): void {
    void this.load(this.customerId(), this.result()?.page ?? 0);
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

  protected async link(traveler: TravelerItem): Promise<void> {
    this.busy.set(true);
    try {
      await firstValueFrom(this.api.link(traveler.id, this.customerId()));
      this.linking.set(false);
      this.notice.set(successNotice('crm.customers.travelers.linked'));
      await this.load(this.customerId(), 0);
    } catch (error) {
      // 409 customer-archived : message du serveur.
      this.notice.set(errorNotice(error));
    } finally {
      this.busy.set(false);
    }
  }

  protected async unlink(traveler: TravelerItem): Promise<void> {
    this.busy.set(true);
    try {
      await firstValueFrom(this.api.unlink(traveler.id, this.customerId()));
      this.notice.set(successNotice('crm.customers.travelers.unlinked'));
      await this.load(this.customerId(), this.result()?.page ?? 0);
    } catch (error) {
      this.notice.set(errorNotice(error));
    } finally {
      this.busy.set(false);
    }
  }

  /** Formulaire voyageur prerempli a partir du client et rattache automatiquement. */
  protected createFromCustomer(): void {
    void this.router.navigate(['/travelers/new'], {
      queryParams: { customerId: this.customerId() },
    });
  }

  protected dismissNotice(): void {
    this.notice.set(null);
  }

  private async load(customerId: string, page: number): Promise<void> {
    try {
      this.result.set(await firstValueFrom(this.api.list({ customerId, page })));
      this.state.set('ready');
    } catch {
      this.state.set('error');
    }
  }
}
