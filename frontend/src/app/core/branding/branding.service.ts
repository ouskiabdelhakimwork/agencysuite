import { DOCUMENT, Injectable, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { BrandingApi, BrandingResponse } from '../api/branding-api';
import { BRAND_CSS_VARIABLES, brandTheme } from './brand-theme';

/** État du logo de l'agence : `error` = l'agence en a un, mais il n'a pas pu être lu ou affiché. */
export type LogoStatus = 'none' | 'loading' | 'ready' | 'error';

/**
 * Identité visuelle de l'agence courante (US-108) : couleurs appliquées sur `<html>` et logo lu en
 * blob. Vit en mémoire seulement ; le thème du produit reste en place tant que la réponse n'est pas
 * arrivée, si elle échoue ou si l'agence n'a rien personnalisé : aucune erreur n'est affichée.
 *
 * - `load()` lit `GET /api/v1/me/branding` (une fois par chargement, après `/me`, voir AuthService) ;
 * - `apply()` prend une réponse déjà obtenue (écran « Identité visuelle ») : l'effet est immédiat ;
 * - `clear()` à la déconnexion : thème du produit, adresse temporaire du logo libérée.
 *
 * Les couleurs ne touchent que les variables de BRAND_CSS_VARIABLES : jamais les couleurs d'erreur,
 * de succès, d'avertissement ni de statut.
 */
@Injectable({ providedIn: 'root' })
export class BrandingService {
  private readonly api = inject(BrandingApi);
  private readonly root = inject(DOCUMENT).documentElement;

  private readonly brandingSignal = signal<BrandingResponse | null>(null);
  private readonly logoUrlSignal = signal<string | null>(null);
  private readonly logoStatusSignal = signal<LogoStatus>('none');

  /** Dernière identité visuelle connue ; nulle avant la première réponse et après `clear()`. */
  readonly branding = this.brandingSignal.asReadonly();
  /** Adresse temporaire (`blob:`) du logo, nulle sans logo ou en cas d'erreur : la marque du produit s'affiche. */
  readonly logoUrl = this.logoUrlSignal.asReadonly();
  /** État du logo : aucun, en cours de lecture, affichable, ou illisible (erreur de lecture ou d'affichage). */
  readonly logoStatus = this.logoStatusSignal.asReadonly();

  /** Change à chaque `clear()` : une réponse arrivée après une déconnexion est ignorée. */
  private session = 0;
  /** Numéro de la dernière demande de logo : seule la plus récente est prise en compte. */
  private logoRequest = 0;
  private objectUrl: string | null = null;
  private loadedLogoVersion: number | null = null;

  /**
   * Lit l'identité visuelle et l'applique. Vrai si la lecture a réussi. Ne rejette jamais : en cas
   * d'échec, ce qui était affiché reste.
   */
  async load(): Promise<boolean> {
    const session = this.session;
    try {
      const response = await firstValueFrom(this.api.get());
      if (session !== this.session) {
        return false;
      }
      this.apply(response);
      return true;
    } catch {
      return false;
    }
  }

  /** Applique tout de suite une identité visuelle (réponse d'un enregistrement) : couleurs, puis logo. */
  apply(response: BrandingResponse): void {
    this.brandingSignal.set(response);
    this.applyTheme(response);
    void this.syncLogo(response.logoVersion);
  }

  /** L'image du logo n'a pas pu être affichée : retour à la marque du produit. */
  logoFailed(): void {
    this.logoRequest++;
    this.dropLogo('error');
  }

  /** Déconnexion : plus d'identité d'agence, thème du produit, adresse temporaire libérée. */
  clear(): void {
    this.session++;
    this.logoRequest++;
    this.dropLogo();
    this.brandingSignal.set(null);
    this.applyTheme(null);
  }

  private applyTheme(response: BrandingResponse | null): void {
    const theme = brandTheme(response);
    for (const name of BRAND_CSS_VARIABLES) {
      const value = theme[name];
      if (value === undefined) {
        this.root.style.removeProperty(name);
      } else {
        this.root.style.setProperty(name, value);
      }
    }
  }

  private async syncLogo(version: number | null): Promise<void> {
    if (version === null) {
      this.logoRequest++;
      this.dropLogo();
      return;
    }
    if (version === this.loadedLogoVersion && this.objectUrl !== null) {
      return;
    }
    const request = ++this.logoRequest;
    const session = this.session;
    // Le logo précédent reste affiché pendant la lecture du nouveau.
    this.logoStatusSignal.set(this.objectUrl === null ? 'loading' : 'ready');
    try {
      const blob = await firstValueFrom(this.api.logo(version));
      if (request === this.logoRequest && session === this.session) {
        this.showLogo(blob, version);
      }
    } catch {
      // Logo absent ou illisible : la marque du produit s'affiche, sans message.
      if (request === this.logoRequest && session === this.session) {
        this.dropLogo('error');
      }
    }
  }

  private showLogo(blob: Blob, version: number): void {
    const previous = this.objectUrl;
    this.objectUrl = URL.createObjectURL(blob);
    this.loadedLogoVersion = version;
    this.logoUrlSignal.set(this.objectUrl);
    this.logoStatusSignal.set('ready');
    if (previous !== null) {
      URL.revokeObjectURL(previous);
    }
  }

  /** Plus de logo à afficher : `none` (l'agence n'en a pas) ou `error` (elle en a un, illisible). */
  private dropLogo(status: 'none' | 'error' = 'none'): void {
    if (this.objectUrl !== null) {
      URL.revokeObjectURL(this.objectUrl);
    }
    this.objectUrl = null;
    this.loadedLogoVersion = null;
    this.logoUrlSignal.set(null);
    this.logoStatusSignal.set(status);
  }
}
