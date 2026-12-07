import { DatePipe } from '@angular/common';
import { Component, computed, inject, input, output, signal } from '@angular/core';
import { takeUntilDestroyed, toObservable } from '@angular/core/rxjs-interop';
import { Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import {
  Observable,
  Subject,
  catchError,
  combineLatest,
  distinctUntilChanged,
  map,
  of,
  startWith,
  switchMap,
  tap,
} from 'rxjs';
import { PageResponse } from '../../core/api/crm';
import {
  REQUEST_SORTS,
  REQUEST_STATUSES,
  RequestItem,
  RequestQuery,
  RequestSort,
  RequestStatus,
  RequestsApi,
  isRequestSort,
} from '../../core/api/requests-api';
import { LanguageService } from '../../core/i18n/language.service';
import { OwnerName } from '../../core/ui/owner-name';
import { Pagination } from '../../core/ui/pagination';
import { LoadState, fieldValue } from '../crm-shared';
import {
  NEED_DATE_FORMAT,
  RequestsState,
  channelKey,
  needDates,
  peopleText,
  statusKey,
} from './requests-shared';

/** Libelles des tris. */
export const REQUEST_SORT_KEYS: Readonly<Record<RequestSort, string>> = {
  '-createdAt': 'crm.requests.list.sort.newest',
  '-statusChangedAt': 'crm.requests.list.sort.statusChanged',
  departureDate: 'crm.requests.list.sort.departure',
};

/**
 * Vue liste des demandes : filtres communs (recus de l'ecran) plus statuts (plusieurs valeurs :
 * `status` repete), tri, pagination de 25. L'etat vient de l'URL ; chaque changement est emis
 * vers l'ecran, qui le recrit dans l'URL. Un nouveau critere annule l'appel precedent.
 */
@Component({
  selector: 'app-request-list',
  imports: [RouterLink, TranslatePipe, DatePipe, Pagination, OwnerName],
  templateUrl: './request-list.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss', './request-status.scss'],
  styles: `
    .status-filter {
      display: flex;
      flex-wrap: wrap;
      gap: 0.25rem 0.75rem;
      margin: 0;
      padding: 0;
      border: none;
    }
    legend {
      margin-block-end: 0.25rem;
      color: var(--text-muted);
    }
    // Dates sur une seule ligne : « 30 nov. 2026 » ne se coupe pas en deux.
    td.dates,
    td.created {
      white-space: nowrap;
    }
  `,
  host: { class: 'embedded' },
})
export class RequestList {
  private readonly api = inject(RequestsApi);
  private readonly language = inject(LanguageService);
  private readonly router = inject(Router);

  readonly state = input.required<RequestsState>();
  readonly changed = output<Partial<RequestsState>>();

  protected readonly statuses = REQUEST_STATUSES;
  protected readonly sorts = REQUEST_SORTS;
  protected readonly sortKeys = REQUEST_SORT_KEYS;
  protected readonly statusKey = statusKey;
  protected readonly channelKey = channelKey;
  protected readonly peopleText = peopleText;
  protected readonly fieldValue = fieldValue;
  protected readonly createdFormat = NEED_DATE_FORMAT;
  protected readonly lang = computed(() => this.language.current().code);

  protected readonly loadState = signal<LoadState>('loading');
  protected readonly loading = signal(false);
  protected readonly result = signal<PageResponse<RequestItem> | null>(null);
  private readonly retries = new Subject<void>();

  constructor() {
    const query$ = toObservable(this.state).pipe(
      map((s): RequestQuery => ({
        q: s.q,
        ownerUserId: s.ownerUserId,
        channel: s.channel,
        statuses: s.statuses,
        sort: s.sort,
        page: s.page,
      })),
      distinctUntilChanged((a, b) => JSON.stringify(a) === JSON.stringify(b)),
    );
    combineLatest([query$, this.retries.pipe(startWith(undefined))])
      .pipe(
        tap(() => this.loading.set(true)),
        switchMap(([query]) => this.fetch(query)),
        takeUntilDestroyed(),
      )
      .subscribe((page) => {
        this.loading.set(false);
        if (page) {
          this.result.set(page);
          this.loadState.set('ready');
        } else {
          this.loadState.set('error');
        }
      });
  }

  protected dates(item: RequestItem): string | null {
    return needDates(item, this.lang());
  }

  protected toggleStatus(status: RequestStatus, event: Event): void {
    const checked = (event.target as HTMLInputElement).checked;
    const current = new Set(this.state().statuses);
    if (checked) {
      current.add(status);
    } else {
      current.delete(status);
    }
    this.changed.emit({ statuses: REQUEST_STATUSES.filter((s) => current.has(s)), page: 0 });
  }

  protected setSort(value: string): void {
    if (isRequestSort(value)) {
      this.changed.emit({ sort: value, page: 0 });
    }
  }

  protected goTo(page: number): void {
    this.changed.emit({ page });
  }

  /** Clic sur une ligne : fiche (le lien du client reste utilisable au clavier). */
  protected open(id: string, event: Event): void {
    if (!(event.target as Element | null)?.closest('a')) {
      void this.router.navigate(['/requests', id]);
    }
  }

  protected retry(): void {
    this.retries.next();
  }

  private fetch(query: RequestQuery): Observable<PageResponse<RequestItem> | null> {
    return this.api.list(query).pipe(catchError(() => of(null)));
  }
}
