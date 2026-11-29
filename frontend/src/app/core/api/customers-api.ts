import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { CRM_PAGE_SIZE, CrmSort, DEFAULT_SORT, PageResponse } from './crm';

/** Nature du client, alignee sur l'enum backend CustomerType. */
export const CUSTOMER_TYPES = ['INDIVIDUAL', 'COMPANY'] as const;
export type CustomerType = (typeof CUSTOMER_TYPES)[number];

export function isCustomerType(value: unknown): value is CustomerType {
  return typeof value === 'string' && (CUSTOMER_TYPES as readonly string[]).includes(value);
}

/** Canal d'arrivee du client, aligne sur l'enum backend CustomerSource (meme ordre). */
export const CUSTOMER_SOURCES = [
  'WEBSITE',
  'WHATSAPP',
  'PHONE',
  'EMAIL',
  'WALK_IN',
  'REFERRAL',
  'SOCIAL_MEDIA',
  'TRADE_SHOW',
  'OTHER',
] as const;
export type CustomerSource = (typeof CUSTOMER_SOURCES)[number];

export function isCustomerSource(value: unknown): value is CustomerSource {
  return typeof value === 'string' && (CUSTOMER_SOURCES as readonly string[]).includes(value);
}

/** Langues preferees acceptees (CustomerRequests.LOCALE_PATTERN). */
export const PREFERRED_LOCALES = ['fr', 'ar', 'en'] as const;

/** Ligne de GET /api/v1/customers (record CustomerItem). */
export interface CustomerItem {
  readonly id: string;
  readonly type: string;
  readonly name: string;
  readonly email: string | null;
  /** E.164. */
  readonly phone: string | null;
  readonly city: string | null;
  readonly ownerUserId: string | null;
  readonly archived: boolean;
}

/** Contact d'une entreprise (record ContactResponse). */
export interface ContactResponse {
  readonly id: string;
  readonly fullName: string;
  readonly jobTitle: string | null;
  readonly email: string | null;
  readonly phone: string | null;
  readonly isPrimary: boolean;
  readonly version: number;
}

/** Fiche de GET /api/v1/customers/{id} (record CustomerResponse), contacts principal d'abord. */
export interface CustomerResponse {
  readonly id: string;
  readonly type: string;
  readonly name: string;
  readonly ice: string | null;
  readonly ifNumber: string | null;
  readonly rc: string | null;
  readonly email: string | null;
  readonly phone: string | null;
  readonly addressLine: string | null;
  readonly city: string | null;
  readonly country: string | null;
  readonly preferredLocale: string | null;
  readonly sector: string | null;
  readonly source: string | null;
  readonly ownerUserId: string | null;
  readonly notes: string | null;
  readonly archived: boolean;
  /** Instant ISO-8601. */
  readonly archivedAt: string | null;
  readonly contacts: readonly ContactResponse[];
  readonly version: number;
  readonly createdAt: string;
  readonly updatedAt: string;
}

/** Champs modifiables d'un client (CreateCustomerRequest et UpdateCustomerRequest). */
export interface CustomerFields {
  readonly type: CustomerType;
  readonly name: string;
  /** Entreprise seulement (sinon null) : 15 chiffres. */
  readonly ice: string | null;
  readonly ifNumber: string | null;
  readonly rc: string | null;
  readonly email: string | null;
  readonly phone: string | null;
  readonly addressLine: string | null;
  readonly city: string | null;
  readonly country: string | null;
  readonly preferredLocale: string | null;
  readonly sector: string | null;
  readonly source: CustomerSource | null;
  readonly ownerUserId: string | null;
  readonly notes: string | null;
}

/** Corps de POST /api/v1/customers. */
export interface CreateCustomerRequest extends CustomerFields {
  /** Vrai pour creer malgre un doublon probable (409 possible-duplicate). */
  readonly confirmDuplicate?: boolean;
}

/** Corps de PUT /api/v1/customers/{id} : `version` de la fiche lue. */
export interface UpdateCustomerRequest extends CustomerFields {
  readonly version: number;
  readonly confirmDuplicate?: boolean;
}

/** Corps de POST /api/v1/customers/{id}/contacts (record ContactRequest). */
export interface ContactFields {
  readonly fullName: string;
  readonly jobTitle: string | null;
  readonly email: string | null;
  readonly phone: string | null;
  readonly isPrimary: boolean;
}

/** Corps de PUT /api/v1/customers/{id}/contacts/{contactId} : `version` du contact lu. */
export interface UpdateContactRequest extends ContactFields {
  readonly version: number;
}

/** Criteres de GET /api/v1/customers ; `page` part de 0. */
export interface CustomerQuery {
  readonly q?: string;
  readonly type?: CustomerType | null;
  readonly ownerUserId?: string | null;
  readonly archived?: boolean;
  readonly page?: number;
  readonly size?: number;
  readonly sort?: CrmSort;
}

const BASE = '/api/v1/customers';

@Injectable({ providedIn: 'root' })
export class CustomersApi {
  private readonly http = inject(HttpClient);

  /** Recherche vide ou espaces seuls : liste complete (q non envoye). */
  list(query: CustomerQuery = {}): Observable<PageResponse<CustomerItem>> {
    let params = new HttpParams()
      .set('archived', query.archived ?? false)
      .set('page', query.page ?? 0)
      .set('size', query.size ?? CRM_PAGE_SIZE)
      .set('sort', query.sort ?? DEFAULT_SORT);
    const q = query.q?.trim();
    if (q) {
      params = params.set('q', q);
    }
    if (query.type) {
      params = params.set('type', query.type);
    }
    if (query.ownerUserId) {
      params = params.set('ownerUserId', query.ownerUserId);
    }
    return this.http.get<PageResponse<CustomerItem>>(BASE, { params });
  }

  get(id: string): Observable<CustomerResponse> {
    return this.http.get<CustomerResponse>(`${BASE}/${encodeURIComponent(id)}`);
  }

  create(request: CreateCustomerRequest): Observable<CustomerResponse> {
    return this.http.post<CustomerResponse>(BASE, request);
  }

  update(id: string, request: UpdateCustomerRequest): Observable<CustomerResponse> {
    return this.http.put<CustomerResponse>(`${BASE}/${encodeURIComponent(id)}`, request);
  }

  archive(id: string): Observable<CustomerResponse> {
    return this.http.post<CustomerResponse>(`${BASE}/${encodeURIComponent(id)}/archive`, null);
  }

  restore(id: string): Observable<CustomerResponse> {
    return this.http.post<CustomerResponse>(`${BASE}/${encodeURIComponent(id)}/restore`, null);
  }

  addContact(customerId: string, request: ContactFields): Observable<ContactResponse> {
    return this.http.post<ContactResponse>(
      `${BASE}/${encodeURIComponent(customerId)}/contacts`,
      request,
    );
  }

  updateContact(
    customerId: string,
    contactId: string,
    request: UpdateContactRequest,
  ): Observable<ContactResponse> {
    return this.http.put<ContactResponse>(
      `${BASE}/${encodeURIComponent(customerId)}/contacts/${encodeURIComponent(contactId)}`,
      request,
    );
  }

  /** 204 sans corps (suppression reelle). */
  deleteContact(customerId: string, contactId: string): Observable<void> {
    return this.http.delete<void>(
      `${BASE}/${encodeURIComponent(customerId)}/contacts/${encodeURIComponent(contactId)}`,
    );
  }
}
