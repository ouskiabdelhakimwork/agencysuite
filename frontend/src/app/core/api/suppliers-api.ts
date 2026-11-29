import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { CRM_PAGE_SIZE, CrmSort, DEFAULT_SORT, PageResponse } from './crm';

/**
 * Fournisseurs de l'agence (`/api/v1/suppliers`, lot 5.3). Types ecrits a la main d'apres les
 * records SupplierItem, SupplierResponse, CreateSupplierRequest et UpdateSupplierRequest.
 * Lecture : tout utilisateur de l'agence ; ecriture : supplier.write.
 */

/** Enum SupplierType, dans l'ordre du backend. */
export const SUPPLIER_TYPES = [
  'HOTEL',
  'RIAD',
  'TRANSPORT',
  'AIRLINE',
  'DMC',
  'RESTAURANT',
  'VENUE',
  'GUIDE',
  'ACTIVITY',
  'TECHNICAL',
  'INSURER',
  'OTHER',
] as const;
export type SupplierType = (typeof SUPPLIER_TYPES)[number];

export function isSupplierType(value: unknown): value is SupplierType {
  return typeof value === 'string' && (SUPPLIER_TYPES as readonly string[]).includes(value);
}

/** Ligne de la liste ; `productCount` : prestations non archivees. */
export interface SupplierItem {
  readonly id: string;
  readonly type: string;
  readonly name: string;
  readonly city: string | null;
  readonly country: string | null;
  readonly defaultCurrency: string;
  readonly phone: string | null;
  readonly email: string | null;
  readonly archived: boolean;
  readonly productCount: number;
}

export interface SupplierResponse {
  readonly id: string;
  readonly type: string;
  readonly name: string;
  readonly ice: string | null;
  readonly email: string | null;
  readonly phone: string | null;
  readonly contactName: string | null;
  readonly addressLine: string | null;
  readonly city: string | null;
  readonly country: string | null;
  /** Devise par defaut des nouveaux tarifs (ISO 4217). */
  readonly defaultCurrency: string;
  readonly paymentTerms: string | null;
  readonly notes: string | null;
  readonly archived: boolean;
  readonly archivedAt: string | null;
  readonly version: number;
  readonly createdAt: string;
  readonly updatedAt: string;
}

/** Champs modifiables (corps de creation et de modification). */
export interface SupplierFields {
  readonly type: SupplierType;
  readonly name: string;
  readonly ice: string | null;
  readonly email: string | null;
  readonly phone: string | null;
  readonly contactName: string | null;
  readonly addressLine: string | null;
  readonly city: string | null;
  readonly country: string | null;
  readonly defaultCurrency: string | null;
  readonly paymentTerms: string | null;
  readonly notes: string | null;
}

export interface CreateSupplierRequest extends SupplierFields {
  /** Vrai pour creer malgre un 409 possible-duplicate. */
  readonly confirmDuplicate?: boolean;
}

export interface UpdateSupplierRequest extends SupplierFields {
  readonly version: number;
  readonly confirmDuplicate?: boolean;
}

export interface SupplierQuery {
  readonly q?: string;
  readonly type?: SupplierType | null;
  /** Ville : egalite sans tenir compte de la casse. */
  readonly city?: string | null;
  readonly archived?: boolean;
  readonly page?: number;
  readonly size?: number;
  readonly sort?: CrmSort;
}

const BASE = '/api/v1/suppliers';

@Injectable({ providedIn: 'root' })
export class SuppliersApi {
  private readonly http = inject(HttpClient);

  /** Recherche et ville vides : non envoyees. */
  list(query: SupplierQuery = {}): Observable<PageResponse<SupplierItem>> {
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
    const city = query.city?.trim();
    if (city) {
      params = params.set('city', city);
    }
    return this.http.get<PageResponse<SupplierItem>>(BASE, { params });
  }

  get(id: string): Observable<SupplierResponse> {
    return this.http.get<SupplierResponse>(`${BASE}/${encodeURIComponent(id)}`);
  }

  create(request: CreateSupplierRequest): Observable<SupplierResponse> {
    return this.http.post<SupplierResponse>(BASE, request);
  }

  update(id: string, request: UpdateSupplierRequest): Observable<SupplierResponse> {
    return this.http.put<SupplierResponse>(`${BASE}/${encodeURIComponent(id)}`, request);
  }

  archive(id: string): Observable<SupplierResponse> {
    return this.http.post<SupplierResponse>(`${BASE}/${encodeURIComponent(id)}/archive`, null);
  }

  restore(id: string): Observable<SupplierResponse> {
    return this.http.post<SupplierResponse>(`${BASE}/${encodeURIComponent(id)}/restore`, null);
  }
}
