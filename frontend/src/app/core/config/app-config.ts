import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { firstValueFrom } from 'rxjs';

/** Fournisseur d'identite (realm des agences) et client public du frontend. */
export interface OidcConfig {
  readonly issuer: string;
  readonly clientId: string;
}

/** Configuration lue au demarrage dans /config.json (aucun secret : fichier public). */
export interface AppConfig {
  readonly oidc: OidcConfig;
}

/**
 * Fichier servi avec l'application. La version de public/ porte les valeurs locales ; en recette
 * et en production, il est remplace par un montage en lecture seule (jamais reconstruit dans l'image).
 */
export const CONFIG_URL = '/config.json';

/** Configuration absente, illisible ou invalide. Le message ne reprend jamais une valeur recue. */
export class AppConfigError extends Error {
  constructor(reason: string) {
    super(`Invalid application configuration: ${reason}`);
    this.name = 'AppConfigError';
  }
}

/**
 * Charge la configuration par HttpClient (aucun jeton : l'intercepteur ne vise que /api/), la
 * valide strictement et la garde pour la session. Un echec n'est pas garde : le chargement suivant
 * refait la requete. Aucune valeur par defaut : sans configuration valide, la connexion est indisponible.
 */
@Injectable({ providedIn: 'root' })
export class AppConfigService {
  private readonly http = inject(HttpClient);
  private loading: Promise<AppConfig> | null = null;

  /** Configuration de la session (une seule requete tant qu'elle reussit). */
  load(): Promise<AppConfig> {
    if (!this.loading) {
      const attempt = firstValueFrom(this.http.get<unknown>(CONFIG_URL)).then(parseAppConfig);
      this.loading = attempt;
      attempt.catch(() => {
        if (this.loading === attempt) {
          this.loading = null;
        }
      });
    }
    return this.loading;
  }

  /** Oublie la configuration gardee et la relit (bouton « Reessayer »). */
  reload(): Promise<AppConfig> {
    this.loading = null;
    return this.load();
  }
}

/**
 * Valide le contenu de config.json et ne garde que les champs connus.
 * - issuer : URL absolue en https://, ou en http:// pour localhost et 127.0.0.1 seulement ;
 * - clientId : non vide, sans espace.
 */
export function parseAppConfig(value: unknown): AppConfig {
  const oidc = isObject(value) ? value['oidc'] : undefined;
  if (!isObject(oidc)) {
    throw new AppConfigError('an object with an "oidc" object is expected');
  }
  const { issuer, clientId } = oidc;
  if (typeof issuer !== 'string' || !isAllowedIssuer(issuer)) {
    throw new AppConfigError('oidc.issuer must be an absolute https URL (http only for localhost)');
  }
  if (typeof clientId !== 'string' || !/^\S+$/.test(clientId)) {
    throw new AppConfigError('oidc.clientId must be a non-empty value without spaces');
  }
  return { oidc: { issuer, clientId } };
}

const LOCAL_HOSTS = new Set(['localhost', '127.0.0.1']);

function isAllowedIssuer(issuer: string): boolean {
  if (issuer !== issuer.trim()) {
    return false;
  }
  let url: URL;
  try {
    url = new URL(issuer); // sans base : une adresse relative est refusee
  } catch {
    return false;
  }
  return url.protocol === 'https:' || (url.protocol === 'http:' && LOCAL_HOSTS.has(url.hostname));
}

function isObject(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null && !Array.isArray(value);
}
