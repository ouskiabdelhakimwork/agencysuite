import { Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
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
  listStateParams,
  readListState,
} from '../../core/api/crm';
import { TravelerItem, TravelersApi } from '../../core/api/travelers-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { countryName } from '../../core/i18n/countries';
import { LanguageService } from '../../core/i18n/language.service';
import { Pagination } from '../../core/ui/pagination';
import { SearchBox } from '../../core/ui/search-box';
import { CRM_WRITE, LoadState, SORT_KEYS, fieldValue } from '../crm-shared';

/**
 * Liste des voyageurs : recherche (pause de saisie, appel precedent annule), onglets Actifs /
 * Archives, tri, pagination de 25 lignes. L'etat vit dans l'URL (`?q=&archived=&page=&sort=`).
 * Jamais de date ni de lieu de naissance (le serveur ne les renvoie pas dans la liste).
 */
@Component({
  selector: 'app-traveler-list',
  imports: [RouterLink, TranslatePipe, SearchBox, Pagination],
  templateUrl: './traveler-list.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss'],
})
export class TravelerList {
  private readonly api = inject(TravelersApi);
  private readonly currentUser = inject(CurrentUserService);
  private readonly language = inject(LanguageService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  protected readonly sorts = CRM_SORTS;
  protected readonly sortKeys = SORT_KEYS;
  protected readonly fieldValue = fieldValue;
  protected readonly lang = computed(() => this.language.current().code);

  protected readonly state = signal<LoadState>('loading');
  protected readonly loading = signal(false);
  protected readonly result = signal<PageResponse<TravelerItem> | null>(null);
  private readonly retries = new Subject<void>();

  private readonly params$ = this.route.queryParamMap.pipe(map(readListState));
  protected readonly params = toSignal(this.params$, { requireSync: true });
  protected readonly canWrite = computed(() => this.currentUser.has(CRM_WRITE));

  constructor() {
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

  protected countryLabel(code: string | null): string | null {
    return countryName(code, this.lang());
  }

  protected search(q: string): void {
    if (q.trim() !== this.params().q) {
      this.navigate({ q: q.trim() }, true);
    }
  }

  protected setArchived(archived: boolean): void {
    if (archived !== this.params().archived) {
      this.navigate({ archived });
    }
  }

  protected setSort(value: string): void {
    this.navigate({ sort: isCrmSort(value) ? value : DEFAULT_SORT });
  }

  protected goTo(page: number): void {
    this.navigate({ page });
  }

  protected open(id: string, event: Event): void {
    if (!(event.target as Element | null)?.closest('a')) {
      void this.router.navigate(['/travelers', id]);
    }
  }

  protected retry(): void {
    this.retries.next();
  }

  private fetch(params: ListState): Observable<PageResponse<TravelerItem> | null> {
    return this.api
      .list({ q: params.q, archived: params.archived, page: params.page, sort: params.sort })
      .pipe(catchError(() => of(null)));
  }

  private navigate(changes: Partial<ListState>, replaceUrl = false): void {
    const next: ListState = { ...this.params(), page: 0, ...changes };
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: listStateParams(next),
      replaceUrl,
    });
  }
}
