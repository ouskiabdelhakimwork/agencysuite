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
  listStateParams,
  readListState,
} from '../../core/api/crm';
import {
  SUPPLIER_TYPES,
  SupplierItem,
  SupplierType,
  SuppliersApi,
  isSupplierType,
} from '../../core/api/suppliers-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { countryName } from '../../core/i18n/countries';
import { LanguageService } from '../../core/i18n/language.service';
import { Pagination } from '../../core/ui/pagination';
import { SearchBox } from '../../core/ui/search-box';
import { LoadState, SORT_KEYS, fieldValue } from '../crm-shared';
import { SUPPLIER_WRITE, supplierTypeKey } from './supplier-shared';

/** Longueur maximale du filtre ville (parametre `city` du controleur). */
const CITY_MAX_LENGTH = 100;

/** Etat de la liste, dans l'URL : `?q=&type=&city=&archived=&page=&sort=`. */
export interface SupplierListState extends ListState {
  readonly type: SupplierType | null;
  readonly city: string | null;
}

export function readSupplierListState(params: ParamMap): SupplierListState {
  const type = params.get('type');
  const city = params.get('city')?.trim() ?? '';
  return {
    ...readListState(params),
    type: isSupplierType(type) ? type : null,
    city: city !== '' && city.length <= CITY_MAX_LENGTH ? city : null,
  };
}

/**
 * Liste des fournisseurs : recherche (pause de saisie, appel precedent annule), filtres type et
 * ville, onglets Actifs / Archives, tri, pagination de 25 lignes, etat dans l'URL (memes regles
 * que les listes de clients et de voyageurs).
 */
@Component({
  selector: 'app-supplier-list',
  imports: [RouterLink, TranslatePipe, SearchBox, Pagination],
  templateUrl: './supplier-list.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss'],
})
export class SupplierList {
  private readonly api = inject(SuppliersApi);
  private readonly currentUser = inject(CurrentUserService);
  private readonly language = inject(LanguageService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);

  protected readonly types = SUPPLIER_TYPES;
  protected readonly sorts = CRM_SORTS;
  protected readonly sortKeys = SORT_KEYS;
  protected readonly fieldValue = fieldValue;
  protected readonly typeKey = supplierTypeKey;
  protected readonly lang = computed(() => this.language.current().code);

  protected readonly state = signal<LoadState>('loading');
  protected readonly loading = signal(false);
  protected readonly result = signal<PageResponse<SupplierItem> | null>(null);
  private readonly retries = new Subject<void>();

  private readonly params$ = this.route.queryParamMap.pipe(map(readSupplierListState));
  protected readonly params = toSignal(this.params$, { requireSync: true });
  protected readonly canWrite = computed(() => this.currentUser.has(SUPPLIER_WRITE));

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
      // La saisie remplace l'entree d'historique : un retour arriere quitte la recherche.
      this.navigate({ q: q.trim() }, true);
    }
  }

  protected setCity(value: string): void {
    const city = value.trim();
    if (city !== (this.params().city ?? '')) {
      this.navigate({ city: city === '' ? null : city.slice(0, CITY_MAX_LENGTH) }, true);
    }
  }

  protected setArchived(archived: boolean): void {
    if (archived !== this.params().archived) {
      this.navigate({ archived });
    }
  }

  protected setType(value: string): void {
    this.navigate({ type: isSupplierType(value) ? value : null });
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
      void this.router.navigate(['/suppliers', id]);
    }
  }

  protected retry(): void {
    this.retries.next();
  }

  private fetch(params: SupplierListState): Observable<PageResponse<SupplierItem> | null> {
    return this.api
      .list({
        q: params.q,
        type: params.type,
        city: params.city,
        archived: params.archived,
        page: params.page,
        sort: params.sort,
      })
      .pipe(catchError(() => of(null)));
  }

  /** Tout changement de critere revient a la premiere page. */
  private navigate(changes: Partial<SupplierListState>, replaceUrl = false): void {
    const next: SupplierListState = { ...this.params(), page: 0, ...changes };
    const { q, archived, page, sort } = listStateParams(next);
    void this.router.navigate([], {
      relativeTo: this.route,
      // Ordre de l'URL : ?q=&type=&city=&archived=&page=&sort=
      queryParams: { q, type: next.type, city: next.city, archived, page, sort },
      replaceUrl,
    });
  }
}
