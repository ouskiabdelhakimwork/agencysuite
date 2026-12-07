import { HttpClient, HttpParams } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';
import { LocalizedText } from '../i18n/localized-text';
import { CRM_PAGE_SIZE, PageResponse } from './crm';
import { RateResponse } from './rates-api';

/**
 * Prestations des fournisseurs (lot 5.3) : liste `/api/v1/products`, creation sous
 * `/api/v1/suppliers/{id}/products`, fiche `/api/v1/products/{id}`. Nom et description par
 * langue (LocalizedText). Types ecrits a la main d'apres ProductItem, ProductResponse,
 * CreateProductRequest et UpdateProductRequest.
 */

/** Enum ProductType, dans l'ordre du backend. */
export const PRODUCT_TYPES = [
  'ACCOMMODATION',
  'TRANSFER',
  'EXCURSION',
  'ROOM_HIRE',
  'CATERING',
  'FLIGHT',
  'OTHER',
] as const;
export type ProductType = (typeof PRODUCT_TYPES)[number];

export function isProductType(value: unknown): value is ProductType {
  return typeof value === 'string' && (PRODUCT_TYPES as readonly string[]).includes(value);
}

/** Tris de la liste des prestations (le serveur n'accepte pas -createdAt ici). */
export const PRODUCT_SORTS = ['name', '-updatedAt'] as const;
export type ProductSort = (typeof PRODUCT_SORTS)[number];

/** Fournisseur d'une prestation, en abrege (record SupplierRef). */
export interface SupplierRef {
  readonly id: string;
  readonly name: string;
  readonly archived: boolean;
  /** Devise proposee pour un nouveau tarif de ses prestations (code ISO 4217). */
  readonly defaultCurrency: string;
}

export interface ProductItem {
  readonly id: string;
  readonly type: string;
  readonly name: LocalizedText;
  readonly supplier: SupplierRef;
  readonly archived: boolean;
}

export interface ProductResponse {
  readonly id: string;
  readonly supplier: SupplierRef;
  readonly type: string;
  readonly name: LocalizedText;
  /** null si aucune langue n'est renseignee. */
  readonly description: LocalizedText | null;
  readonly cancellationPolicy: string | null;
  readonly archived: boolean;
  readonly archivedAt: string | null;
  /** Tarifs non archives, par base puis debut de validite. */
  readonly rates: readonly RateResponse[];
  readonly version: number;
  readonly createdAt: string;
  readonly updatedAt: string;
}

/** Champs modifiables ; `name` : au moins une langue (fr, ar, en). */
export interface ProductFields {
  readonly type: ProductType;
  readonly name: LocalizedText;
  readonly description: LocalizedText;
  readonly cancellationPolicy: string | null;
}

export interface UpdateProductRequest extends ProductFields {
  readonly version: number;
}

export interface ProductQuery {
  readonly q?: string;
  readonly supplierId?: string | null;
  readonly type?: ProductType | null;
  readonly archived?: boolean;
  /** Faux (defaut) : prestations des fournisseurs non archives ; vrai : des fournisseurs archives. */
  readonly supplierArchived?: boolean;
  readonly page?: number;
  readonly size?: number;
  readonly sort?: ProductSort;
}

const PRODUCTS = '/api/v1/products';
const SUPPLIERS = '/api/v1/suppliers';

@Injectable({ providedIn: 'root' })
export class ProductsApi {
  private readonly http = inject(HttpClient);

  list(query: ProductQuery = {}): Observable<PageResponse<ProductItem>> {
    let params = new HttpParams()
      .set('archived', query.archived ?? false)
      .set('supplierArchived', query.supplierArchived ?? false)
      .set('page', query.page ?? 0)
      .set('size', query.size ?? CRM_PAGE_SIZE)
      .set('sort', query.sort ?? 'name');
    const q = query.q?.trim();
    if (q) {
      params = params.set('q', q);
    }
    if (query.supplierId) {
      params = params.set('supplierId', query.supplierId);
    }
    if (query.type) {
      params = params.set('type', query.type);
    }
    return this.http.get<PageResponse<ProductItem>>(PRODUCTS, { params });
  }

  get(id: string): Observable<ProductResponse> {
    return this.http.get<ProductResponse>(`${PRODUCTS}/${encodeURIComponent(id)}`);
  }

  /** 409 supplier-archived si le fournisseur est archive. */
  create(supplierId: string, request: ProductFields): Observable<ProductResponse> {
    return this.http.post<ProductResponse>(
      `${SUPPLIERS}/${encodeURIComponent(supplierId)}/products`,
      request,
    );
  }

  update(id: string, request: UpdateProductRequest): Observable<ProductResponse> {
    return this.http.put<ProductResponse>(`${PRODUCTS}/${encodeURIComponent(id)}`, request);
  }

  archive(id: string): Observable<ProductResponse> {
    return this.http.post<ProductResponse>(`${PRODUCTS}/${encodeURIComponent(id)}/archive`, null);
  }

  restore(id: string): Observable<ProductResponse> {
    return this.http.post<ProductResponse>(`${PRODUCTS}/${encodeURIComponent(id)}/restore`, null);
  }
}
