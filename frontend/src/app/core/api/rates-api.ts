import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { problemCode, problemProperty } from '../http/problem';
import { Money } from '../money/money';

/**
 * Tarifs d'achat d'une prestation (`/api/v1/products/{id}/rates`, lot 5.3) : periode (dates
 * incluses), base, prix d'achat en chaine dans une devise. Pas de chevauchement pour une meme
 * base (409 rate-overlap). Types ecrits a la main d'apres RateResponse, CreateRateRequest et
 * UpdateRateRequest.
 */

/** Enum RateBasis, dans l'ordre du backend (ordre des groupes du tableau). */
export const RATE_BASES = [
  'SINGLE',
  'DOUBLE',
  'TRIPLE',
  'QUADRUPLE',
  'PER_PERSON',
  'PER_UNIT',
] as const;
export type RateBasis = (typeof RATE_BASES)[number];

export function isRateBasis(value: unknown): value is RateBasis {
  return typeof value === 'string' && (RATE_BASES as readonly string[]).includes(value);
}

export interface RateResponse {
  readonly id: string;
  readonly productId: string;
  readonly basis: string;
  /** AAAA-MM-JJ, inclus. */
  readonly validFrom: string;
  /** AAAA-MM-JJ, inclus. */
  readonly validTo: string;
  /** `amount` a l'echelle de la devise (1250.00, 1250, 1250.000). */
  readonly purchase: Money;
  readonly label: string | null;
  readonly archived: boolean;
  readonly archivedAt: string | null;
  readonly version: number;
  readonly createdAt: string;
  readonly updatedAt: string;
}

/** Prix saisi : `amount` en chaine (un nombre JSON est refuse), devise facultative. */
export interface MoneyInput {
  readonly amount: string;
  readonly currency?: string | null;
}

export interface RateFields {
  readonly basis: RateBasis;
  readonly validFrom: string;
  readonly validTo: string;
  readonly purchase: MoneyInput;
  readonly label: string | null;
}

export interface UpdateRateRequest extends RateFields {
  readonly version: number;
}

export interface RateQuery {
  readonly archived?: boolean;
  readonly basis?: RateBasis | null;
  /** AAAA-MM-JJ : seulement les tarifs valables ce jour-la. */
  readonly on?: string | null;
}

/** 409 : la periode chevauche un tarif non archive de la meme base. */
export const RATE_OVERLAP = 'rate-overlap';

export interface RateOverlap {
  readonly conflictingRateId: string;
  readonly validFrom: string;
  readonly validTo: string;
}

/** Tarif en conflit d'un 409 rate-overlap, ou null pour toute autre erreur. */
export function rateOverlap(error: unknown): RateOverlap | null {
  if (problemCode(error) !== RATE_OVERLAP) {
    return null;
  }
  const id = problemProperty(error, 'conflictingRateId');
  const from = problemProperty(error, 'validFrom');
  const to = problemProperty(error, 'validTo');
  return typeof id === 'string' && typeof from === 'string' && typeof to === 'string'
    ? { conflictingRateId: id, validFrom: from, validTo: to }
    : null;
}

/** Raisons d'un montant refuse (propriete `reason` d'un 400 validation-failed). */
export const AMOUNT_REASONS = [
  'UNKNOWN_CURRENCY',
  'MALFORMED_AMOUNT',
  'TOO_MANY_DECIMALS',
  'TOO_LARGE',
  'NOT_POSITIVE',
] as const;
export type AmountReason = (typeof AMOUNT_REASONS)[number];

/** Raison d'un montant refuse par le serveur, ou null. */
export function amountRejection(error: unknown): AmountReason | null {
  if (problemCode(error) !== 'validation-failed') {
    return null;
  }
  const reason = problemProperty(error, 'reason');
  return typeof reason === 'string' && (AMOUNT_REASONS as readonly string[]).includes(reason)
    ? (reason as AmountReason)
    : null;
}

function base(productId: string): string {
  return `/api/v1/products/${encodeURIComponent(productId)}/rates`;
}

@Injectable({ providedIn: 'root' })
export class RatesApi {
  private readonly http = inject(HttpClient);

  /** Par base puis debut de validite. */
  list(productId: string, query: RateQuery = {}): Observable<readonly RateResponse[]> {
    let params = new HttpParams().set('archived', query.archived ?? false);
    if (query.basis) {
      params = params.set('basis', query.basis);
    }
    if (query.on) {
      params = params.set('on', query.on);
    }
    return this.http.get<readonly RateResponse[]>(base(productId), { params });
  }

  create(productId: string, request: RateFields): Observable<RateResponse> {
    return this.http.post<RateResponse>(base(productId), request);
  }

  update(productId: string, rateId: string, request: UpdateRateRequest): Observable<RateResponse> {
    return this.http.put<RateResponse>(`${base(productId)}/${encodeURIComponent(rateId)}`, request);
  }

  archive(productId: string, rateId: string): Observable<RateResponse> {
    return this.http.post<RateResponse>(
      `${base(productId)}/${encodeURIComponent(rateId)}/archive`,
      null,
    );
  }

  /** 409 rate-overlap si sa periode chevauche un tarif actif de la meme base. */
  restore(productId: string, rateId: string): Observable<RateResponse> {
    return this.http.post<RateResponse>(
      `${base(productId)}/${encodeURIComponent(rateId)}/restore`,
      null,
    );
  }
}
