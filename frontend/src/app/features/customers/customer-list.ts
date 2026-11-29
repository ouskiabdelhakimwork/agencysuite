import { Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, ParamMap, Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import {
  Observable,
  Subject,
  catchError,
  combineLatest,
  map,
  of,
  startWith,
  switchMap,
  tap,
} from 'rxjs';
import {
  CRM_SORTS,
  DEFAULT_SORT,
  ListState,
  PageResponse,
  isCrmSort,
  isUuid,
  listStateParams,
  readListState,
} from '../../core/api/crm';
import {
  CUSTOMER_TYPES,
  CustomerItem,
  CustomerType,
  CustomersApi,
  isCustomerType,
} from '../../core/api/customers-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { TeamDirectory } from '../../core/team/team-directory.service';
import { OwnerName } from '../../core/ui/owner-name';
import { Pagination } from '../../core/ui/pagination';
import { SearchBox } from '../../core/ui/search-box';
import { CRM_WRITE, LoadState, SORT_KEYS, enumKey, fieldValue } from '../crm-shared';

/** Etat de la liste, dans l'URL : `?q=&type=&ownerUserId=&archived=&page=&sort=`. */
export interface CustomerListState extends ListState {
  readonly type: CustomerType | null;
  readonly ownerUserId: string | null;
}

export function readCustomerListState(params: ParamMap): CustomerListState {
  const type = params.get('type');
  const owner = params.get('ownerUserId');
  return {
    ...readListState(params),
    type: isCustomerType(type) ? type : null,
    ownerUserId: isUuid(owner) ? owner : null,
  };
}

/**
 * Liste des clients : recherche (pause de saisie, appel precedent annule), filtres type et
 * responsable, onglets Actifs / Archives, tri, pagination de 25 lignes. L'etat vit dans l'URL :
 * un retour arriere ou un lien partage retrouve la meme liste.
 */
@Component({
  selector: 'app-customer-list',
  imports: [RouterLink, TranslatePipe, SearchBox, Pagination, OwnerName],
  templateUrl: './customer-list.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss'],
})
export class CustomerList {
  private readonly api = inject(CustomersApi);
  private readonly currentUser = inject(CurrentUserService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  protected readonly team = inject(TeamDirectory);

  protected readonly types = CUSTOMER_TYPES;
  protected readonly sorts = CRM_SORTS;
  protected readonly sortKeys = SORT_KEYS;
  protected readonly fieldValue = fieldValue;

  protected readonly state = signal<LoadState>('loading');
  protected readonly loading = signal(false);
  protected readonly result = signal<PageResponse<CustomerItem> | null>(null);
  private readonly retries = new Subject<void>();

  private readonly params$ = this.route.queryParamMap.pipe(map(readCustomerListState));
  protected readonly params = toSignal(this.params$, { requireSync: true });
  protected readonly canWrite = computed(() => this.currentUser.has(CRM_WRITE));
  /** Responsable filtre absent de l'annuaire (utilisateur desactive) : garde une option. */
  protected readonly unknownOwner = computed(() => {
    const owner = this.params().ownerUserId;
    return owner !== null && this.team.state() === 'ready' && !this.team.has(owner);
  });

  constructor() {
    void this.team.load();
    combineLatest([this.params$, this.retries.pipe(startWith(undefined))])
      .pipe(
        tap(() => this.loading.set(true)),
        // Un nouveau critere annule l'appel precedent.
        switchMap(([params]) => this.fetch(params)),
        takeUntilDestroyed(),
      )
      .subscribe((page) => {
        this.loading.set(false);
        if (page) {
          this.result.set(page);
          this.state.set('ready');
        } else {
          this.state.set('error');
        }
      });
  }

  protected typeKey(type: string): string {
    return enumKey('crm.customerType', CUSTOMER_TYPES, type);
  }

  protected search(q: string): void {
    if (q.trim() !== this.params().q) {
      // La saisie remplace l'entree d'historique : un retour arriere quitte la recherche.
      this.navigate({ q: q.trim() }, true);
    }
  }

  protected setArchived(archived: boolean): void {
    if (archived !== this.params().archived) {
      this.navigate({ archived });
    }
  }

  protected setType(value: string): void {
    this.navigate({ type: isCustomerType(value) ? value : null });
  }

  protected setOwner(value: string): void {
    this.navigate({ ownerUserId: isUuid(value) ? value : null });
  }

  protected setSort(value: string): void {
    this.navigate({ sort: isCrmSort(value) ? value : DEFAULT_SORT });
  }

  protected goTo(page: number): void {
    this.navigate({ page });
  }

  /** Clic sur une ligne : fiche (le lien du nom reste utilisable au clavier). */
  protected open(id: string, event: Event): void {
    if (!(event.target as Element | null)?.closest('a')) {
      void this.router.navigate(['/customers', id]);
    }
  }

  protected retry(): void {
    this.retries.next();
  }

  private fetch(params: CustomerListState): Observable<PageResponse<CustomerItem> | null> {
    return this.api
      .list({
        q: params.q,
        type: params.type,
        ownerUserId: params.ownerUserId,
        archived: params.archived,
        page: params.page,
        sort: params.sort,
      })
      .pipe(catchError(() => of(null)));
  }

  /** Tout changement de critere revient a la premiere page. */
  private navigate(changes: Partial<CustomerListState>, replaceUrl = false): void {
    const next: CustomerListState = { ...this.params(), page: 0, ...changes };
    const { q, archived, page, sort } = listStateParams(next);
    void this.router.navigate([], {
      relativeTo: this.route,
      // Ordre de l'URL : ?q=&type=&ownerUserId=&archived=&page=&sort=
      queryParams: { q, type: next.type, ownerUserId: next.ownerUserId, archived, page, sort },
      replaceUrl,
    });
  }
}
