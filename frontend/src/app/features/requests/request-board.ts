import { Dir } from '@angular/cdk/bidi';
import {
  CdkDrag,
  CdkDragDrop,
  CdkDropList,
  CdkDropListGroup,
  DragStartDelay,
} from '@angular/cdk/drag-drop';
import {
  Component,
  ElementRef,
  computed,
  effect,
  inject,
  input,
  signal,
  untracked,
} from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { allowedTargets, canMoveTo } from '../../core/api/request-transitions';
import {
  REQUEST_STATUSES,
  RequestItem,
  RequestStatus,
  RequestsApi,
  isRequestStatus,
  statusTransition,
} from '../../core/api/requests-api';
import { problemCode } from '../../core/http/problem';
import { formatDateValue } from '../../core/i18n/date-time';
import { LanguageService } from '../../core/i18n/language.service';
import { Money, formatMoney } from '../../core/money/money';
import { TeamDirectory } from '../../core/team/team-directory.service';
import { ConfirmDialog } from '../../core/ui/confirm-dialog';
import { Notice, NoticeBanner } from '../../core/ui/notice';
import { LoadState, messageNotice } from '../crm-shared';
import { LostChoice, LostReasonDialog } from './lost-reason-dialog';
import {
  RequestFilters,
  channelKey,
  columnKey,
  initials,
  moveKey,
  needDateParts,
  needDates,
  peopleText,
  relativeAge,
  statusChangeError,
  statusKey,
  toItem,
} from './requests-shared';

/** Cartes chargees par colonne (puis « Voir plus »), les plus recemment changees d'abord. */
export const BOARD_PAGE_SIZE = 25;

/** Sur un ecran tactile, un appui long demarre le glisser (le defilement reste possible). */
const DRAG_START_DELAY: DragStartDelay = { touch: 250, mouse: 0 };

/** Delai apres un depot pendant lequel un clic n'ouvre pas la fiche. */
const CLICK_AFTER_DRAG_MS = 300;

/** Une colonne : un statut, ses cartes chargees et le total du serveur. */
export interface BoardColumn {
  readonly status: RequestStatus;
  readonly items: readonly RequestItem[];
  readonly total: number;
  /** Derniere page chargee (a partir de 0). */
  readonly page: number;
  readonly state: LoadState;
  readonly loading: boolean;
}

/** Deplacement deja affiche (mise a jour optimiste), en attente de confirmation ou du serveur. */
interface PendingMove {
  readonly original: RequestItem;
  readonly moved: RequestItem;
  readonly from: RequestStatus;
  /** Place de la carte dans sa colonne d'origine, pour l'y remettre. */
  readonly index: number;
  readonly target: RequestStatus;
}

function emptyColumn(status: RequestStatus): BoardColumn {
  return { status, items: [], total: 0, page: 0, state: 'loading', loading: true };
}

/**
 * Vue en colonnes des demandes : une colonne par statut (ordre des transitions), chargee page
 * par page (`?status=&size=25&sort=-statusChangedAt`), total dans l'en-tete. Les cartes se
 * deplacent par glisser-deposer (@angular/cdk) vers les seules colonnes autorisees, ou au clavier
 * par le menu « Changer le statut ». Perdue : raison obligatoire ; gagnee : confirmation (etat
 * final). Le deplacement est affiche tout de suite ; un refus du serveur remet la carte a sa place
 * avec le message traduit et, pour un conflit, recharge les colonnes concernees. Sans crm.write,
 * rien n'est deplacable (confort : le serveur controle chaque appel).
 */
@Component({
  selector: 'app-request-board',
  imports: [
    RouterLink,
    TranslatePipe,
    Dir,
    CdkDropListGroup,
    CdkDropList,
    CdkDrag,
    ConfirmDialog,
    LostReasonDialog,
    NoticeBanner,
  ],
  templateUrl: './request-board.html',
  styleUrls: ['./request-board.scss', './request-status.scss'],
  host: { '(document:click)': 'closeMenuOutside($event)' },
})
export class RequestBoard {
  private readonly api = inject(RequestsApi);
  private readonly language = inject(LanguageService);
  private readonly translate = inject(TranslateService);
  private readonly router = inject(Router);
  private readonly host = inject<ElementRef<HTMLElement>>(ElementRef);
  private readonly team = inject(TeamDirectory);

  readonly filters = input.required<RequestFilters>();
  readonly canWrite = input(false);

  protected readonly dragDelay = DRAG_START_DELAY;
  protected readonly columnKey = columnKey;
  protected readonly channelKey = channelKey;
  protected readonly moveKey = moveKey;
  protected readonly peopleText = peopleText;
  protected readonly targets = allowedTargets;
  protected readonly lang = computed(() => this.language.current().code);
  protected readonly direction = computed(() => this.language.current().dir);

  readonly columns = signal<readonly BoardColumn[]>(REQUEST_STATUSES.map(emptyColumn));
  /** Carte en cours de glisser : colonnes autorisees mises en evidence. */
  protected readonly dragging = signal<RequestItem | null>(null);
  protected readonly busyIds = signal<ReadonlySet<string>>(new Set());
  /** Carte dont le menu « Changer le statut » est ouvert. */
  protected readonly menuFor = signal<string | null>(null);
  protected readonly lostMove = signal<PendingMove | null>(null);
  protected readonly lostError = signal<unknown>(null);
  protected readonly wonMove = signal<PendingMove | null>(null);
  protected readonly notice = signal<Notice | null>(null);
  /** Message lu par les lecteurs d'ecran apres un deplacement. */
  protected readonly announcement = signal('');

  private readonly loads: Record<RequestStatus, number> = {
    NEW: 0,
    QUOTING: 0,
    QUOTE_SENT: 0,
    WON: 0,
    LOST: 0,
  };
  private lastDragEnd = 0;

  /** Une colonne n'accepte une carte que si la transition est autorisee. */
  readonly enterPredicate = (drag: CdkDrag<RequestItem>, drop: CdkDropList<RequestStatus>) =>
    canMoveTo(drag.data.status, drop.data);

  constructor() {
    // Les filtres arrivent de l'URL : toutes les colonnes repartent de la premiere page.
    effect(() => {
      const filters = this.filters();
      untracked(() => {
        for (const status of REQUEST_STATUSES) {
          void this.loadColumn(status, 0, filters);
        }
      });
    });
  }

  // --- Affichage -----------------------------------------------------------------------------

  protected dropState(status: RequestStatus): 'allowed' | 'refused' | null {
    const dragged = this.dragging();
    if (!dragged || dragged.status === status) {
      return null;
    }
    return canMoveTo(dragged.status, status) ? 'allowed' : 'refused';
  }

  protected isBusy(id: string): boolean {
    return this.busyIds().has(id);
  }

  protected dates(item: RequestItem): string | null {
    return needDates(item, this.lang());
  }

  /** Les dates une par une (depart, retour) : chacune reste entiere a la ligne. */
  protected dateParts(item: RequestItem): readonly string[] {
    return needDateParts(item, this.lang());
  }

  protected money(value: Money): string {
    return formatMoney(value, this.lang());
  }

  protected age(item: RequestItem): string {
    return relativeAge(item.statusChangedAt, Date.now(), this.lang());
  }

  /** Date et heure exactes du changement de statut, pour l'infobulle (un attribut ne prend qu'une chaine). */
  protected statusChangedTitle(item: RequestItem): string {
    return formatDateValue(item.statusChangedAt, this.lang(), 'dateTime');
  }

  /** Initiales et nom du responsable ; null sans responsable (ou annuaire indisponible). */
  protected owner(item: RequestItem): { readonly initials: string; readonly name: string } | null {
    const label = this.team.label(item.ownerUserId);
    if (label.kind === 'name') {
      return { initials: initials(label.name), name: label.name };
    }
    if (label.kind === 'unknown') {
      return { initials: '?', name: this.translate.instant('common.owner.unknown') };
    }
    return null;
  }

  // --- Chargement ----------------------------------------------------------------------------

  protected more(status: RequestStatus): void {
    const column = this.column(status);
    void this.loadColumn(status, column.page + 1, this.filters());
  }

  protected retry(status: RequestStatus): void {
    void this.loadColumn(status, 0, this.filters());
  }

  /** Seule la reponse du dernier appel d'une colonne est affichee. */
  private async loadColumn(
    status: RequestStatus,
    page: number,
    filters: RequestFilters,
  ): Promise<void> {
    const call = ++this.loads[status];
    this.patch(status, (c) => ({ ...c, loading: true }));
    try {
      const result = await firstValueFrom(
        this.api.list({
          ...filters,
          statuses: [status],
          page,
          size: BOARD_PAGE_SIZE,
          sort: '-statusChangedAt',
        }),
      );
      if (call !== this.loads[status]) {
        return;
      }
      this.patch(status, (c) => {
        // Une carte deja affichee (deplacee entre-temps) n'est pas dupliquee.
        const known = new Set(result.items.map((i) => i.id));
        const items =
          page === 0 ? result.items : [...c.items.filter((i) => !known.has(i.id)), ...result.items];
        return {
          status,
          items,
          total: result.totalElements,
          page: result.page,
          state: 'ready',
          loading: false,
        };
      });
    } catch {
      if (call !== this.loads[status]) {
        return;
      }
      if (page === 0) {
        this.patch(status, () => ({ ...emptyColumn(status), state: 'error', loading: false }));
      } else {
        this.patch(status, (c) => ({ ...c, loading: false }));
        this.notice.set({ kind: 'error', key: 'crm.requests.board.moreError' });
      }
    }
  }

  // --- Deplacement ---------------------------------------------------------------------------

  protected dragStarted(item: RequestItem): void {
    this.menuFor.set(null);
    this.dragging.set(item);
  }

  protected dragEnded(): void {
    this.dragging.set(null);
    this.lastDragEnd = Date.now();
  }

  /** Depot d'une carte (appele par cdkDropListDropped ; les tests l'appellent directement). */
  dropped(event: CdkDragDrop<RequestStatus, RequestStatus, RequestItem>): void {
    const target = event.container.data;
    if (event.previousContainer.data === target) {
      return;
    }
    this.move(event.item.data, target);
  }

  /**
   * Deplace la carte vers `target` si la transition est autorisee : affichage immediat, puis
   * fenetre de raison (perdue), confirmation (gagnee) ou envoi direct.
   */
  move(item: RequestItem, target: RequestStatus): void {
    if (
      !this.canWrite() ||
      !isRequestStatus(item.status) ||
      !canMoveTo(item.status, target) ||
      this.isBusy(item.id) ||
      this.lostMove() ||
      this.wonMove()
    ) {
      return;
    }
    const from = item.status;
    const index = this.column(from).items.findIndex((i) => i.id === item.id);
    if (index < 0) {
      return;
    }
    const moved: RequestItem = {
      ...item,
      status: target,
      statusChangedAt: new Date().toISOString(),
    };
    const pending: PendingMove = { original: item, moved, from, index, target };
    this.notice.set(null);
    this.place(pending);
    if (target === 'LOST') {
      this.lostError.set(null);
      this.lostMove.set(pending);
    } else if (target === 'WON') {
      this.wonMove.set(pending);
    } else {
      void this.send(pending);
    }
  }

  protected cancelLost(): void {
    const pending = this.lostMove();
    this.lostMove.set(null);
    if (pending) {
      this.revert(pending);
    }
  }

  protected confirmLost(choice: LostChoice): void {
    const pending = this.lostMove();
    if (pending) {
      void this.send(pending, choice);
    }
  }

  protected cancelWon(): void {
    const pending = this.wonMove();
    this.wonMove.set(null);
    if (pending) {
      this.revert(pending);
    }
  }

  protected confirmWon(): void {
    const pending = this.wonMove();
    this.wonMove.set(null);
    if (pending) {
      void this.send(pending);
    }
  }

  private async send(move: PendingMove, choice?: LostChoice): Promise<void> {
    const id = move.original.id;
    this.setBusy(id, true);
    try {
      const fresh = await firstValueFrom(
        this.api.changeStatus(id, {
          version: move.original.version,
          status: move.target,
          ...(choice ?? {}),
        }),
      );
      this.patch(move.target, (c) => ({
        ...c,
        items: c.items.map((i) => (i.id === id ? toItem(fresh) : i)),
      }));
      this.lostMove.set(null);
      this.announcement.set(
        this.translate.instant('crm.requests.board.moved', {
          customer: move.original.customer.name,
          status: this.translate.instant(statusKey(move.target)),
        }),
      );
    } catch (error) {
      if (choice && this.lostMove() === move && problemCode(error) === 'validation-failed') {
        // Raison refusee : la fenetre reste ouverte (carte toujours dans « Perdues »).
        this.lostError.set(error);
        return;
      }
      this.lostMove.set(null);
      this.revert(move);
      const message = statusChangeError(error, this.translate);
      this.notice.set(messageNotice(message));
      if (message.stale) {
        // Conflit : colonnes de depart et d'arrivee, et statut reel donne par le serveur.
        const actual = statusTransition(error)?.from;
        const filters = this.filters();
        for (const status of new Set([move.from, move.target, ...(actual ? [actual] : [])])) {
          void this.loadColumn(status, 0, filters);
        }
      }
    } finally {
      this.setBusy(id, false);
    }
  }

  /** Carte retiree de sa colonne et placee en tete de la colonne d'arrivee. */
  private place(move: PendingMove): void {
    this.patchItems(move.from, (items) => items.filter((i) => i.id !== move.original.id));
    this.patchItems(move.target, (items) => [
      move.moved,
      ...items.filter((i) => i.id !== move.original.id),
    ]);
  }

  /** Carte remise a sa place d'origine. */
  private revert(move: PendingMove): void {
    this.patchItems(move.target, (items) => items.filter((i) => i.id !== move.original.id));
    this.patchItems(move.from, (items) => {
      const rest = items.filter((i) => i.id !== move.original.id);
      return [...rest.slice(0, move.index), move.original, ...rest.slice(move.index)];
    });
  }

  // --- Menu clavier ---------------------------------------------------------------------------

  /**
   * Pendant l'envoi, le bouton reste focalisable (`aria-disabled` et non `disabled`) : apres un
   * deplacement au clavier, le focus suit la carte sans retomber sur la page.
   */
  protected toggleMenu(item: RequestItem, event: Event): void {
    event.stopPropagation();
    if (this.isBusy(item.id)) {
      return;
    }
    const open = this.menuFor() !== item.id;
    this.menuFor.set(open ? item.id : null);
    if (open) {
      this.focusLater(`[data-id="${item.id}"] .status-menu button`);
    }
  }

  protected choose(item: RequestItem, target: RequestStatus, event: Event): void {
    event.stopPropagation();
    this.menuFor.set(null);
    this.move(item, target);
    // La carte a change de colonne : le focus suit son bouton de menu.
    this.focusLater(`[data-id="${item.id}"] .menu-toggle`);
  }

  /** Fleches haut et bas dans le menu, Echap le ferme et rend le focus a son bouton. */
  protected menuKeydown(item: RequestItem, event: KeyboardEvent): void {
    const buttons = Array.from(
      this.host.nativeElement.querySelectorAll<HTMLButtonElement>(
        `[data-id="${item.id}"] .status-menu button`,
      ),
    );
    const index = buttons.indexOf(document.activeElement as HTMLButtonElement);
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      const step = event.key === 'ArrowDown' ? 1 : -1;
      buttons[(index + step + buttons.length) % buttons.length]?.focus();
    } else if (event.key === 'Escape') {
      event.preventDefault();
      this.menuFor.set(null);
      this.focusLater(`[data-id="${item.id}"] .menu-toggle`);
    } else if (event.key === 'Tab') {
      this.menuFor.set(null);
    }
  }

  protected closeMenuOutside(event: Event): void {
    if (
      this.menuFor() &&
      !(event.target as Element | null)?.closest('.status-menu, .menu-toggle')
    ) {
      this.menuFor.set(null);
    }
  }

  /** Clic sur une carte : fiche (liens et boutons gardent leur role ; jamais juste apres un depot). */
  protected open(item: RequestItem, event: Event): void {
    if (Date.now() - this.lastDragEnd < CLICK_AFTER_DRAG_MS) {
      return;
    }
    if ((event.target as Element | null)?.closest('a, button')) {
      return;
    }
    void this.router.navigate(['/requests', item.id]);
  }

  protected dismissNotice(): void {
    this.notice.set(null);
  }

  // --- Etat ----------------------------------------------------------------------------------

  private column(status: RequestStatus): BoardColumn {
    return this.columns().find((c) => c.status === status) ?? emptyColumn(status);
  }

  private patch(status: RequestStatus, change: (column: BoardColumn) => BoardColumn): void {
    this.columns.update((columns) => columns.map((c) => (c.status === status ? change(c) : c)));
  }

  /** Remplace les cartes d'une colonne ; le total suit le nombre de cartes ajoutees ou retirees. */
  private patchItems(
    status: RequestStatus,
    change: (items: readonly RequestItem[]) => readonly RequestItem[],
  ): void {
    this.patch(status, (c) => {
      const items = change(c.items);
      return { ...c, items, total: Math.max(0, c.total + items.length - c.items.length) };
    });
  }

  private setBusy(id: string, busy: boolean): void {
    this.busyIds.update((ids) => {
      const next = new Set(ids);
      if (busy) {
        next.add(id);
      } else {
        next.delete(id);
      }
      return next;
    });
  }

  private focusLater(selector: string): void {
    setTimeout(() => this.host.nativeElement.querySelector<HTMLElement>(selector)?.focus());
  }
}
