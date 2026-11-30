import { Component, computed, inject } from '@angular/core';
import { toSignal } from '@angular/core/rxjs-interop';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { map } from 'rxjs';
import { isUuid } from '../../core/api/crm';
import {
  DEFAULT_REQUEST_SORT,
  REQUEST_CHANNELS,
  isRequestChannel,
} from '../../core/api/requests-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { TeamDirectory } from '../../core/team/team-directory.service';
import { SearchBox } from '../../core/ui/search-box';
import { CRM_WRITE, fieldValue } from '../crm-shared';
import { RequestBoard } from './request-board';
import { RequestList } from './request-list';
import {
  RequestFilters,
  RequestsState,
  RequestsView,
  channelKey,
  readRequestsState,
  requestsStateParams,
} from './requests-shared';

/**
 * Ecran Demandes (`/requests`) : vue en colonnes par defaut, liste avec `?view=list`. Filtres
 * communs aux deux vues (recherche, « Mes demandes », responsable, canal), dans l'URL : un retour
 * arriere ou un lien partage retrouve la meme vue.
 */
@Component({
  selector: 'app-requests-page',
  imports: [RouterLink, TranslatePipe, SearchBox, RequestBoard, RequestList],
  templateUrl: './requests-page.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss', './requests-page.scss'],
})
export class RequestsPage {
  private readonly currentUser = inject(CurrentUserService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  protected readonly team = inject(TeamDirectory);

  protected readonly channels = REQUEST_CHANNELS;
  protected readonly channelKey = channelKey;
  protected readonly fieldValue = fieldValue;

  protected readonly params = toSignal(this.route.queryParamMap.pipe(map(readRequestsState)), {
    requireSync: true,
  });
  /** Filtres des colonnes : un nouvel objet seulement quand l'un d'eux change. */
  protected readonly filters = computed<RequestFilters>(
    () => {
      const { q, ownerUserId, channel } = this.params();
      return { q, ownerUserId, channel };
    },
    {
      equal: (a, b) => a.q === b.q && a.ownerUserId === b.ownerUserId && a.channel === b.channel,
    },
  );
  protected readonly canWrite = computed(() => this.currentUser.has(CRM_WRITE));
  protected readonly myId = computed(() => this.currentUser.profile()?.id ?? null);
  protected readonly mine = computed(() => {
    const me = this.myId();
    return me !== null && this.params().ownerUserId === me;
  });
  /** Responsable filtre absent de l'annuaire (utilisateur desactive) : garde une option. */
  protected readonly unknownOwner = computed(() => {
    const owner = this.params().ownerUserId;
    return owner !== null && this.team.state() === 'ready' && !this.team.has(owner);
  });

  constructor() {
    void this.team.load();
  }

  protected setView(view: RequestsView): void {
    if (view !== this.params().view) {
      // Statuts, tri et page ne concernent que la liste : la bascule les retire.
      this.navigate({ view, statuses: [], sort: DEFAULT_REQUEST_SORT, page: 0 });
    }
  }

  protected search(q: string): void {
    if (q.trim() !== this.params().q) {
      // La saisie remplace l'entree d'historique : un retour arriere quitte la recherche.
      this.navigate({ q: q.trim(), page: 0 }, true);
    }
  }

  /** « Mes demandes » : responsable = utilisateur courant. */
  protected setMine(event: Event): void {
    const checked = (event.target as HTMLInputElement).checked;
    this.navigate({ ownerUserId: checked ? this.myId() : null, page: 0 });
  }

  protected setOwner(value: string): void {
    this.navigate({ ownerUserId: isUuid(value) ? value : null, page: 0 });
  }

  protected setChannel(value: string): void {
    this.navigate({ channel: isRequestChannel(value) ? value : null, page: 0 });
  }

  /** Changement venu de la liste (statuts, tri, page). */
  protected listChanged(changes: Partial<RequestsState>): void {
    this.navigate(changes);
  }

  private navigate(changes: Partial<RequestsState>, replaceUrl = false): void {
    void this.router.navigate([], {
      relativeTo: this.route,
      queryParams: requestsStateParams({ ...this.params(), ...changes }),
      replaceUrl,
    });
  }
}
