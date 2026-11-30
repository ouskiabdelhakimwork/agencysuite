import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { Money } from '../money/money';
import { problemCode, problemProperty } from '../http/problem';
import { CRM_PAGE_SIZE, PageResponse } from './crm';
import { CustomerSource } from './customers-api';

/**
 * API des demandes des clients (US-701, RequestsController). Types ecrits a la main d'apres les
 * DTO Java du lot 5.4 (dette notee : les generer depuis l'OpenAPI).
 */

/** Statut d'une demande, aligne sur l'enum backend RequestStatus (meme ordre : colonnes). */
export const REQUEST_STATUSES = ['NEW', 'QUOTING', 'QUOTE_SENT', 'WON', 'LOST'] as const;
export type RequestStatus = (typeof REQUEST_STATUSES)[number];

export function isRequestStatus(value: unknown): value is RequestStatus {
  return typeof value === 'string' && (REQUEST_STATUSES as readonly string[]).includes(value);
}

/** Canal d'arrivee de la demande, aligne sur l'enum backend RequestChannel (meme ordre). */
export const REQUEST_CHANNELS = ['FORM', 'EMAIL', 'WHATSAPP', 'PHONE', 'WALK_IN'] as const;
export type RequestChannel = (typeof REQUEST_CHANNELS)[number];

export function isRequestChannel(value: unknown): value is RequestChannel {
  return typeof value === 'string' && (REQUEST_CHANNELS as readonly string[]).includes(value);
}

/** Raison de la perte, alignee sur l'enum backend LostReason (meme ordre). */
export const LOST_REASONS = [
  'PRICE',
  'COMPETITOR',
  'DATES_UNAVAILABLE',
  'PROJECT_CANCELLED',
  'NO_RESPONSE',
  'OTHER',
] as const;
export type LostReason = (typeof LOST_REASONS)[number];

export function isLostReason(value: unknown): value is LostReason {
  return typeof value === 'string' && (LOST_REASONS as readonly string[]).includes(value);
}

/** Tris de la liste (parametre `sort` du controleur), `-createdAt` par defaut. */
export const REQUEST_SORTS = ['-createdAt', '-statusChangedAt', 'departureDate'] as const;
export type RequestSort = (typeof REQUEST_SORTS)[number];
export const DEFAULT_REQUEST_SORT: RequestSort = '-createdAt';

export function isRequestSort(value: unknown): value is RequestSort {
  return typeof value === 'string' && (REQUEST_SORTS as readonly string[]).includes(value);
}

/** Bornes alignees sur CreateRequestRequest et UpdateRequestRequest. */
export const REQUEST_LIMITS = {
  destination: 200,
  datesNote: 200,
  description: 4000,
  maxPeople: 999,
  lostComment: 500,
} as const;

/** Client de la demande, en resume (record RequestCustomer), archive ou non. */
export interface RequestCustomer {
  readonly id: string;
  readonly name: string;
  readonly type: string;
}

/** Ligne de GET /api/v1/requests (record RequestItem). */
export interface RequestItem {
  readonly id: string;
  readonly status: string;
  /** Instant ISO-8601. */
  readonly statusChangedAt: string;
  readonly customer: RequestCustomer;
  readonly ownerUserId: string | null;
  readonly channel: string;
  readonly destination: string | null;
  /** Date AAAA-MM-JJ. */
  readonly departureDate: string | null;
  readonly returnDate: string | null;
  readonly datesNote: string | null;
  readonly adults: number;
  readonly children: number;
  readonly budget: Money | null;
  /** Version de la demande, renvoyee pour changer son statut. */
  readonly version: number;
  readonly createdAt: string;
}

/** Fiche de GET /api/v1/requests/{id} (record RequestResponse). */
export interface RequestResponse extends RequestItem {
  readonly source: string | null;
  readonly lostReason: string | null;
  readonly lostComment: string | null;
  readonly description: string | null;
  readonly updatedAt: string;
}

/** Budget envoye : devise facultative (MAD par defaut cote serveur). */
export interface BudgetInput {
  readonly amount: string;
  readonly currency: string | null;
}

/** Champs communs a la creation et a la modification. */
export interface RequestFields {
  readonly customerId: string;
  readonly channel: RequestChannel;
  readonly source: CustomerSource | null;
  /** Creation : null pour l'utilisateur courant ; modification : obligatoire. */
  readonly ownerUserId: string | null;
  readonly destination: string | null;
  readonly departureDate: string | null;
  readonly returnDate: string | null;
  readonly datesNote: string | null;
  readonly adults: number;
  readonly children: number;
  readonly budget: BudgetInput | null;
  readonly description: string | null;
}

/** Corps de PUT /api/v1/requests/{id} : `version` de la fiche lue. */
export interface UpdateRequestRequest extends RequestFields {
  readonly version: number;
}

/** Corps de POST /api/v1/requests/{id}/status. Raison obligatoire pour LOST. */
export interface StatusChangeRequest {
  readonly version: number;
  readonly status: RequestStatus;
  readonly lostReason?: LostReason | null;
  readonly lostComment?: string | null;
}

/** Criteres de GET /api/v1/requests ; `page` part de 0. */
export interface RequestQuery {
  readonly statuses?: readonly RequestStatus[];
  readonly ownerUserId?: string | null;
  readonly customerId?: string | null;
  readonly channel?: RequestChannel | null;
  readonly q?: string;
  readonly page?: number;
  readonly size?: number;
  readonly sort?: RequestSort;
}

/** Code RFC 9457 d'une transition refusee (409), avec `from` et `to` en code. */
export const INVALID_STATUS_TRANSITION = 'invalid-status-transition';

/** Statuts d'un 409 invalid-status-transition, ou null pour toute autre erreur. */
export function statusTransition(
  error: unknown,
): { readonly from: RequestStatus; readonly to: RequestStatus } | null {
  if (problemCode(error) !== INVALID_STATUS_TRANSITION) {
    return null;
  }
  const from = problemProperty(error, 'from');
  const to = problemProperty(error, 'to');
  return isRequestStatus(from) && isRequestStatus(to) ? { from, to } : null;
}

const BASE = '/api/v1/requests';

@Injectable({ providedIn: 'root' })
export class RequestsApi {
  private readonly http = inject(HttpClient);

  /** Statuts repetes (`?status=NEW&status=QUOTING`) ; recherche vide : non envoyee. */
  list(query: RequestQuery = {}): Observable<PageResponse<RequestItem>> {
    let params = new HttpParams();
    for (const status of query.statuses ?? []) {
      params = params.append('status', status);
    }
    if (query.ownerUserId) {
      params = params.set('ownerUserId', query.ownerUserId);
    }
    if (query.customerId) {
      params = params.set('customerId', query.customerId);
    }
    if (query.channel) {
      params = params.set('channel', query.channel);
    }
    const q = query.q?.trim();
    if (q) {
      params = params.set('q', q);
    }
    params = params
      .set('page', query.page ?? 0)
      .set('size', query.size ?? CRM_PAGE_SIZE)
      .set('sort', query.sort ?? DEFAULT_REQUEST_SORT);
    return this.http.get<PageResponse<RequestItem>>(BASE, { params });
  }

  get(id: string): Observable<RequestResponse> {
    return this.http.get<RequestResponse>(`${BASE}/${encodeURIComponent(id)}`);
  }

  create(request: RequestFields): Observable<RequestResponse> {
    return this.http.post<RequestResponse>(BASE, request);
  }

  update(id: string, request: UpdateRequestRequest): Observable<RequestResponse> {
    return this.http.put<RequestResponse>(`${BASE}/${encodeURIComponent(id)}`, request);
  }

  /** 409 invalid-status-transition ou stale-version ; 400 pour LOST sans raison. */
  changeStatus(id: string, request: StatusChangeRequest): Observable<RequestResponse> {
    return this.http.post<RequestResponse>(`${BASE}/${encodeURIComponent(id)}/status`, request);
  }
}
