import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { CRM_PAGE_SIZE, CrmSort, DEFAULT_SORT, PageResponse } from './crm';

/** Genre declare, aligne sur l'enum backend Gender. */
export const GENDERS = ['FEMALE', 'MALE', 'UNSPECIFIED'] as const;
export type Gender = (typeof GENDERS)[number];

export function isGender(value: unknown): value is Gender {
  return typeof value === 'string' && (GENDERS as readonly string[]).includes(value);
}

/** Ligne de GET /api/v1/travelers (record TravelerItem) : jamais de date ni de lieu de naissance. */
export interface TravelerItem {
  readonly id: string;
  readonly lastName: string;
  readonly firstName: string;
  readonly lastNameAr: string | null;
  readonly firstNameAr: string | null;
  /** ISO 3166-1 alpha-2. */
  readonly nationality: string | null;
  readonly email: string | null;
  /** E.164. */
  readonly phone: string | null;
  readonly archived: boolean;
}

/** Client rattache (record TravelerCustomer). */
export interface TravelerCustomer {
  readonly id: string;
  readonly name: string;
  readonly type: string;
  readonly archived: boolean;
}

/**
 * Fiche de GET /api/v1/travelers/{id} (record TravelerResponse). Sans la permission
 * identity.read, `birthDate` et `birthPlace` sont nuls, et `birthDateHidden` /
 * `birthPlaceHidden` disent si une valeur existe.
 */
export interface TravelerResponse {
  readonly id: string;
  readonly lastName: string;
  readonly firstName: string;
  readonly lastNameAr: string | null;
  readonly firstNameAr: string | null;
  readonly gender: string | null;
  /** AAAA-MM-JJ. */
  readonly birthDate: string | null;
  readonly birthDateHidden: boolean;
  readonly birthPlace: string | null;
  readonly birthPlaceHidden: boolean;
  readonly nationality: string | null;
  readonly email: string | null;
  readonly phone: string | null;
  readonly dietary: string | null;
  readonly emergencyContactName: string | null;
  readonly emergencyContactPhone: string | null;
  readonly notes: string | null;
  readonly archived: boolean;
  readonly archivedAt: string | null;
  readonly customers: readonly TravelerCustomer[];
  readonly version: number;
  readonly createdAt: string;
  readonly updatedAt: string;
}

/**
 * Champs modifiables d'un voyageur. `birthDate` et `birthPlace` ne sont envoyes qu'avec la
 * permission identity.read : sans elle, le serveur refuse une valeur (403) et une cle absente
 * laisse la valeur enregistree intacte.
 */
export interface TravelerFields {
  readonly lastName: string;
  readonly firstName: string;
  readonly lastNameAr: string | null;
  readonly firstNameAr: string | null;
  readonly gender: Gender | null;
  readonly birthDate?: string | null;
  readonly birthPlace?: string | null;
  readonly nationality: string | null;
  readonly email: string | null;
  readonly phone: string | null;
  readonly dietary: string | null;
  readonly emergencyContactName: string | null;
  readonly emergencyContactPhone: string | null;
  readonly notes: string | null;
}

/** Corps de POST /api/v1/travelers. */
export interface CreateTravelerRequest extends TravelerFields {
  /** Clients (non archives) auxquels rattacher le voyageur. */
  readonly customerIds?: readonly string[];
  readonly confirmDuplicate?: boolean;
}

/** Corps de PUT /api/v1/travelers/{id} : `version` de la fiche lue ; les liens ne changent pas. */
export interface UpdateTravelerRequest extends TravelerFields {
  readonly version: number;
  readonly confirmDuplicate?: boolean;
}

/** Criteres de GET /api/v1/travelers ; `page` part de 0. */
export interface TravelerQuery {
  readonly q?: string;
  readonly customerId?: string | null;
  readonly archived?: boolean;
  readonly page?: number;
  readonly size?: number;
  readonly sort?: CrmSort;
}

const BASE = '/api/v1/travelers';

@Injectable({ providedIn: 'root' })
export class TravelersApi {
  private readonly http = inject(HttpClient);

  /** Recherche vide ou espaces seuls : liste complete (q non envoye). */
  list(query: TravelerQuery = {}): Observable<PageResponse<TravelerItem>> {
    let params = new HttpParams()
      .set('archived', query.archived ?? false)
      .set('page', query.page ?? 0)
      .set('size', query.size ?? CRM_PAGE_SIZE)
      .set('sort', query.sort ?? DEFAULT_SORT);
    const q = query.q?.trim();
    if (q) {
      params = params.set('q', q);
    }
    if (query.customerId) {
      params = params.set('customerId', query.customerId);
    }
    return this.http.get<PageResponse<TravelerItem>>(BASE, { params });
  }

  get(id: string): Observable<TravelerResponse> {
    return this.http.get<TravelerResponse>(`${BASE}/${encodeURIComponent(id)}`);
  }

  create(request: CreateTravelerRequest): Observable<TravelerResponse> {
    return this.http.post<TravelerResponse>(BASE, request);
  }

  update(id: string, request: UpdateTravelerRequest): Observable<TravelerResponse> {
    return this.http.put<TravelerResponse>(`${BASE}/${encodeURIComponent(id)}`, request);
  }

  archive(id: string): Observable<TravelerResponse> {
    return this.http.post<TravelerResponse>(`${BASE}/${encodeURIComponent(id)}/archive`, null);
  }

  restore(id: string): Observable<TravelerResponse> {
    return this.http.post<TravelerResponse>(`${BASE}/${encodeURIComponent(id)}/restore`, null);
  }

  /** Rattache le voyageur au client (idempotent) ; 409 customer-archived si le client est archive. */
  link(travelerId: string, customerId: string): Observable<TravelerResponse> {
    return this.http.put<TravelerResponse>(
      `${BASE}/${encodeURIComponent(travelerId)}/customers/${encodeURIComponent(customerId)}`,
      null,
    );
  }

  /** 204 sans corps (idempotent). */
  unlink(travelerId: string, customerId: string): Observable<void> {
    return this.http.delete<void>(
      `${BASE}/${encodeURIComponent(travelerId)}/customers/${encodeURIComponent(customerId)}`,
    );
  }
}
