import { DatePipe } from '@angular/common';
import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PageResponse } from '../../core/api/crm';
import { CustomerResponse } from '../../core/api/customers-api';
import { RequestItem, RequestsApi } from '../../core/api/requests-api';
import { LanguageService } from '../../core/i18n/language.service';
import { Pagination } from '../../core/ui/pagination';
import { LoadState } from '../crm-shared';
import { NEED_DATE_FORMAT, needDates, statusKey } from '../requests/requests-shared';

/**
 * Onglet « Demandes » d'un client : ses demandes (`GET /api/v1/requests?customerId=`), les plus
 * recentes d'abord, avec statut et dates ; « Nouvelle demande » ouvre `/requests/new?customerId=`
 * (masque pour un client archive ou sans crm.write : le serveur refuserait).
 */
@Component({
  selector: 'app-customer-requests',
  imports: [RouterLink, TranslatePipe, DatePipe, Pagination],
  host: { class: 'embedded' },
  templateUrl: './customer-requests.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss', '../requests/request-status.scss'],
})
export class CustomerRequests {
  private readonly api = inject(RequestsApi);
  private readonly router = inject(Router);
  private readonly language = inject(LanguageService);

  readonly customer = input.required<CustomerResponse>();
  readonly canWrite = input(false);

  private readonly customerId = computed(() => this.customer().id);
  protected readonly canCreate = computed(() => this.canWrite() && !this.customer().archived);
  protected readonly lang = computed(() => this.language.current().code);
  protected readonly statusKey = statusKey;
  protected readonly createdFormat = NEED_DATE_FORMAT;

  protected readonly state = signal<LoadState>('loading');
  protected readonly result = signal<PageResponse<RequestItem> | null>(null);

  constructor() {
    // Le parent remplace la fiche apres chaque changement : on ne recharge que si le client change.
    effect(() => {
      const id = this.customerId();
      untracked(() => void this.load(id, 0));
    });
  }

  protected dates(item: RequestItem): string | null {
    return needDates(item, this.lang());
  }

  protected goTo(page: number): void {
    void this.load(this.customerId(), page);
  }

  protected retry(): void {
    void this.load(this.customerId(), this.result()?.page ?? 0);
  }

  protected newRequest(): void {
    void this.router.navigate(['/requests/new'], {
      queryParams: { customerId: this.customerId() },
    });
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
