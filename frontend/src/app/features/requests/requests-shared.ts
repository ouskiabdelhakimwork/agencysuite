import { ParamMap } from '@angular/router';
import { TranslateService } from '@ngx-translate/core';
import { STALE_VERSION, isUuid } from '../../core/api/crm';
import {
  DEFAULT_REQUEST_SORT,
  LOST_REASONS,
  REQUEST_CHANNELS,
  REQUEST_STATUSES,
  RequestChannel,
  RequestItem,
  RequestResponse,
  RequestSort,
  RequestStatus,
  isRequestChannel,
  isRequestSort,
  statusTransition,
} from '../../core/api/requests-api';
import { problemCode } from '../../core/http/problem';
import { formatDateValue } from '../../core/i18n/date-time';
import { LangCode } from '../../core/i18n/language.service';
import { CrmMessage, crmError, enumKey } from '../crm-shared';

export function statusKey(status: string | null | undefined): string {
  return enumKey('crm.requests.status', REQUEST_STATUSES, status);
}

/** Titre d'une colonne de la vue en colonnes (pluriel : « Nouvelles », « Gagnées »...). */
export function columnKey(status: string | null | undefined): string {
  return enumKey('crm.requests.board.columns', REQUEST_STATUSES, status);
}

export function channelKey(channel: string | null | undefined): string {
  return enumKey('crm.requests.channel', REQUEST_CHANNELS, channel);
}

export function lostReasonKey(reason: string | null | undefined): string {
  return enumKey('crm.requests.lostReason', LOST_REASONS, reason);
}

/** Libelle de l'action qui mene au statut (« Passer en chiffrage », « Rouvrir »...). */
export function moveKey(target: RequestStatus): string {
  return `crm.requests.moveTo.${target}`;
}

/** Ligne de liste tiree de la fiche renvoyee par un changement de statut. */
export function toItem(r: RequestResponse): RequestItem {
  return {
    id: r.id,
    status: r.status,
    statusChangedAt: r.statusChangedAt,
    customer: r.customer,
    ownerUserId: r.ownerUserId,
    channel: r.channel,
    destination: r.destination,
    departureDate: r.departureDate,
    returnDate: r.returnDate,
    datesNote: r.datesNote,
    adults: r.adults,
    children: r.children,
    budget: r.budget,
    version: r.version,
    createdAt: r.createdAt,
  };
}

/**
 * Dates du besoin en morceaux : [depart, retour], [depart] seul, ou [] sans date de depart (la note
 * de dates n'est pas une date). Sert aux affichages qui gardent chaque date entiere a la ligne.
 * Des chaines, pas `<app-date-time>` : elles sont jointes (« depart – retour ») ou melangees a la
 * note de dates, texte libre, dans un seul `<bdi>`.
 */
export function needDateParts(
  item: Pick<RequestItem, 'departureDate' | 'returnDate'>,
  lang: LangCode,
): readonly string[] {
  const format = (date: string) => formatDateValue(date, lang, 'date');
  if (!item.departureDate) {
    return [];
  }
  return item.returnDate
    ? [format(item.departureDate), format(item.returnDate)]
    : [format(item.departureDate)];
}

/**
 * Dates du besoin : « depart – retour », le depart seul, sinon la note de dates (texte libre),
 * sinon null.
 */
export function needDates(
  item: Pick<RequestItem, 'departureDate' | 'returnDate' | 'datesNote'>,
  lang: LangCode,
): string | null {
  const parts = needDateParts(item, lang);
  return parts.length > 0 ? parts.join(' – ') : item.datesNote?.trim() || null;
}

/** Personnes affichees : « 2 », ou « 2 + 1 » avec des enfants. */
export function peopleText(item: Pick<RequestItem, 'adults' | 'children'>): string {
  return item.children > 0 ? `${item.adults} + ${item.children}` : String(item.adults);
}

const MINUTE = 60_000;
const HOUR = 60 * MINUTE;
const DAY = 24 * HOUR;

const relativeFormats = new Map<string, Intl.RelativeTimeFormat>();

function relativeFormat(lang: string): Intl.RelativeTimeFormat {
  let format = relativeFormats.get(lang);
  if (!format) {
    format = new Intl.RelativeTimeFormat(lang, {
      numeric: 'auto',
      style: 'short',
      numberingSystem: 'latn',
    } as Intl.RelativeTimeFormatOptions);
    relativeFormats.set(lang, format);
  }
  return format;
}

/**
 * Anciennete d'un instant passe, dans la langue de l'interface (`Intl.RelativeTimeFormat`,
 * chiffres latins) : minutes, heures, jours, puis mois et annees (30 et 365 jours). Un instant
 * illisible ou futur (horloges decalees) compte pour « maintenant ».
 */
export function relativeAge(instant: string, now: number, lang: string): string {
  const elapsed = Math.max(0, now - Date.parse(instant)) || 0;
  const format = relativeFormat(lang);
  if (elapsed < MINUTE) {
    // 0 seconde : « maintenant » (0 minute donnerait « cette minute-ci »).
    return format.format(0, 'second');
  }
  if (elapsed < HOUR) {
    return format.format(-Math.floor(elapsed / MINUTE), 'minute');
  }
  if (elapsed < DAY) {
    return format.format(-Math.floor(elapsed / HOUR), 'hour');
  }
  const days = Math.floor(elapsed / DAY);
  if (days < 30) {
    return format.format(-days, 'day');
  }
  if (days < 365) {
    return format.format(-Math.floor(days / 30), 'month');
  }
  return format.format(-Math.floor(days / 365), 'year');
}

// Les initiales servent aussi à l'avatar de l'en-tête : la fonction vit dans core/ui.
export { initials } from '../../core/ui/initials';

/**
 * Message d'un changement de statut refuse : transition interdite (libelles traduits des deux
 * statuts), conflit de version, sinon les messages habituels.
 */
export function statusChangeError(error: unknown, translate: TranslateService): CrmMessage {
  const transition = statusTransition(error);
  if (transition) {
    return {
      key: 'crm.requests.errors.invalidTransition',
      params: {
        from: translate.instant(statusKey(transition.from)),
        to: translate.instant(statusKey(transition.to)),
      },
      stale: true,
    };
  }
  if (problemCode(error) === STALE_VERSION) {
    return { key: 'crm.requests.errors.stale', stale: true };
  }
  return crmError(error);
}

// --- Etat de l'ecran Demandes dans l'URL -----------------------------------------------------

export type RequestsView = 'board' | 'list';

/** Filtres communs aux deux vues. */
export interface RequestFilters {
  readonly q: string;
  readonly ownerUserId: string | null;
  readonly channel: RequestChannel | null;
}

/**
 * Etat de l'ecran, dans l'URL : `?view=list&q=&ownerUserId=&channel=&status=&sort=&page=`.
 * Colonnes par defaut (`view` absent). `status`, `sort` et `page` ne servent qu'a la liste ;
 * `page` part de 0 (de 1 dans l'URL). Une valeur inattendue retombe sur le defaut.
 */
export interface RequestsState extends RequestFilters {
  readonly view: RequestsView;
  readonly statuses: readonly RequestStatus[];
  readonly sort: RequestSort;
  readonly page: number;
}

export function readRequestsState(params: ParamMap): RequestsState {
  const owner = params.get('ownerUserId');
  const channel = params.get('channel');
  const sort = params.get('sort');
  const page = Number(params.get('page'));
  const statuses = new Set(params.getAll('status'));
  return {
    view: params.get('view') === 'list' ? 'list' : 'board',
    q: params.get('q') ?? '',
    ownerUserId: isUuid(owner) ? owner : null,
    channel: isRequestChannel(channel) ? channel : null,
    // Ordre des colonnes, sans doublon ni valeur inconnue.
    statuses: REQUEST_STATUSES.filter((s) => statuses.has(s)),
    sort: isRequestSort(sort) ? sort : DEFAULT_REQUEST_SORT,
    page: Number.isInteger(page) && page > 1 ? page - 1 : 0,
  };
}

/**
 * Parametres d'URL ; les valeurs par defaut sont omises (null : retire de l'URL). Les colonnes
 * n'ont ni statut, ni tri, ni page.
 */
export function requestsStateParams(
  state: RequestsState,
): Record<string, string | string[] | null> {
  const list = state.view === 'list';
  return {
    view: list ? 'list' : null,
    q: state.q === '' ? null : state.q,
    ownerUserId: state.ownerUserId,
    channel: state.channel,
    status: list && state.statuses.length > 0 ? [...state.statuses] : null,
    sort: list && state.sort !== DEFAULT_REQUEST_SORT ? state.sort : null,
    page: list && state.page > 0 ? String(state.page + 1) : null,
  };
}
