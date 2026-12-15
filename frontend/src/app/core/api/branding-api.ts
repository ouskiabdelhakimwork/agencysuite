import { HttpClient, HttpHeaders } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

/**
 * API de l'identité visuelle de l'agence courante (US-108, module `platform` du backend,
 * `/api/v1/me/branding...`). Types écrits à la main d'après `BrandingResponse` et
 * `BrandColorsRequest` ; le serveur reste la référence pour chaque règle.
 */

/**
 * Identité visuelle (record BrandingResponse). Couleurs en `#RRGGBB` majuscules, `null` : thème du
 * produit ; les deux couleurs vont ensemble. Les couleurs de texte sont `#FFFFFF` ou `#000000`.
 * `logoVersion` est nul sans logo.
 */
export interface BrandingResponse {
  readonly primary: string | null;
  readonly primaryText: string | null;
  readonly secondary: string | null;
  readonly secondaryText: string | null;
  readonly logoVersion: number | null;
}

/** Taille maximale d'un logo déposé (1 Mio), comme le serveur (413 `logo-too-large` au-delà). */
export const MAX_LOGO_BYTES = 1024 * 1024;

const BASE = '/api/v1/me/branding';

@Injectable({ providedIn: 'root' })
export class BrandingApi {
  private readonly http = inject(HttpClient);

  /** Identité visuelle de l'agence courante : lisible par tout utilisateur de l'agence. */
  get(): Observable<BrandingResponse> {
    return this.http.get<BrandingResponse>(BASE);
  }

  /**
   * Fixe les couleurs (`settings.manage`) : les deux ensemble, ou les deux nulles pour revenir au
   * thème du produit. 400 `validation-failed` (champ `primary` ou `secondary`), 422
   * `brand-color-too-light`.
   */
  putColors(primary: string | null, secondary: string | null): Observable<BrandingResponse> {
    return this.http.put<BrandingResponse>(`${BASE}/colors`, { primary, secondary });
  }

  /**
   * Dépose le logo (`settings.manage`) : le corps de la requête est l'image elle-même
   * (`application/octet-stream`, jamais de FormData), sa taille part dans Content-Length, ajouté par
   * le navigateur. Réponse : l'identité visuelle, avec la nouvelle version du logo. Refus : 411, 413
   * `logo-too-large`, 415 `logo-type-rejected`, 422 `logo-dimensions-rejected` ou `logo-unreadable`.
   */
  putLogo(file: Blob): Observable<BrandingResponse> {
    return this.http.put<BrandingResponse>(`${BASE}/logo`, file, {
      headers: new HttpHeaders({ 'Content-Type': 'application/octet-stream' }),
    });
  }

  /** Supprime le logo (`settings.manage`, idempotent, 204) : retour à la marque du produit. */
  deleteLogo(): Observable<void> {
    return this.http.delete<void>(`${BASE}/logo`);
  }

  /**
   * Le logo (PNG). Le jeton est dans un en-tête : une balise <img> ne peut pas le porter, le logo
   * est donc lu en blob. `?v=<version>` : le serveur autorise alors un cache d'un an (l'adresse change
   * avec la version). 404 sans logo.
   */
  logo(version: number): Observable<Blob> {
    return this.http.get(`${BASE}/logo`, { params: { v: version }, responseType: 'blob' });
  }
}
