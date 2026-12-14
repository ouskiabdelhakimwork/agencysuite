import { signal } from '@angular/core';

/** Delai entre deux lectures de l'etat des fichiers « En analyse ». */
export const POLL_INTERVAL_MS = 3000;
/** Duree d'affichage maximale de la mise a jour automatique ; au-dela, le bouton « Actualiser ». */
export const POLL_MAX_MS = 2 * 60 * 1000;

export interface AnalysisPollerOptions {
  /** Relit l'etat des fichiers affiches ; appele par le minuteur seulement. Ne doit pas rejeter. */
  readonly refresh: () => Promise<void>;
  /** Document dont on suit la visibilite (onglet du navigateur cache ou non). */
  readonly document: Document;
  readonly intervalMs?: number;
  readonly maxMs?: number;
}

/**
 * Mise a jour automatique des fichiers « En analyse » (plan du lot 3, section 4).
 *
 * L'ecran appelle {@link sync} apres chaque chargement de la liste en disant s'il reste un fichier en
 * analyse. Tant que c'est le cas, l'etat est relu toutes les 3 secondes, avec ces arrets :
 *  - plus aucun fichier en analyse : aucune requete (pas de minuteur du tout) ;
 *  - 2 minutes d'affichage : arret, `timedOut` passe a vrai (bouton « Actualiser ») ;
 *  - onglet du navigateur cache : pause ; au retour, une lecture immediate puis le minuteur repart
 *    (le temps ou l'onglet est cache ne compte pas dans les 2 minutes) ;
 *  - ecran quitte : {@link destroy}.
 * Une lecture demandee par l'utilisateur (« Actualiser », nouveau depot) appelle {@link reset} avant de
 * charger : la fenetre de 2 minutes repart de zero.
 */
export class AnalysisPoller {
  /** Vrai quand l'arret des 2 minutes a eu lieu alors qu'un fichier est encore en analyse. */
  readonly timedOut = signal(false);

  private readonly intervalMs: number;
  private readonly maxMs: number;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private pending = false;
  private destroyed = false;
  /** Temps d'affichage deja consomme, hors la periode en cours. */
  private usedMs = 0;
  /** Debut de la periode d'affichage en cours, nul quand rien ne court. */
  private since: number | null = null;
  private readonly onVisibility = () => this.visibilityChanged();

  constructor(private readonly options: AnalysisPollerOptions) {
    this.intervalMs = options.intervalMs ?? POLL_INTERVAL_MS;
    this.maxMs = options.maxMs ?? POLL_MAX_MS;
    options.document.addEventListener('visibilitychange', this.onVisibility);
  }

  /** A appeler apres chaque chargement de la liste : `pending` = au moins un fichier « En analyse ». */
  sync(pending: boolean): void {
    this.pending = pending;
    if (this.destroyed) {
      return;
    }
    if (!pending) {
      this.stop();
      this.usedMs = 0;
      this.timedOut.set(false);
      return;
    }
    if (this.timedOut() || this.hidden || this.timer !== null) {
      return;
    }
    if (this.since === null) {
      this.since = Date.now();
    }
    this.schedule();
  }

  /** Remet la fenetre de 2 minutes a zero (action de l'utilisateur) ; la liste doit etre rechargee ensuite. */
  reset(): void {
    this.stop();
    this.usedMs = 0;
    this.timedOut.set(false);
  }

  /** Ecran quitte : plus de minuteur, plus d'ecouteur. */
  destroy(): void {
    this.destroyed = true;
    this.stop();
    this.options.document.removeEventListener('visibilitychange', this.onVisibility);
  }

  private get hidden(): boolean {
    return this.options.document.visibilityState === 'hidden';
  }

  private schedule(): void {
    this.timer = setTimeout(() => void this.tick(), this.intervalMs);
  }

  private async tick(): Promise<void> {
    this.timer = null;
    if (this.destroyed || !this.pending || this.hidden) {
      return;
    }
    if (this.consumed() >= this.maxMs) {
      this.stop();
      this.timedOut.set(true);
      return;
    }
    await this.options.refresh();
    // La liste rechargee rappelle sync() : c'est lui qui replanifie, ou qui s'arrete s'il ne reste rien.
  }

  private visibilityChanged(): void {
    if (this.destroyed) {
      return;
    }
    if (this.hidden) {
      this.stop();
      return;
    }
    if (this.pending && !this.timedOut()) {
      // Retour sur l'onglet : l'etat a pu changer pendant l'absence, on le relit tout de suite.
      this.since = Date.now();
      void this.options.refresh();
    }
  }

  /** Temps d'affichage ecoule depuis le debut de la fenetre. */
  private consumed(): number {
    return this.usedMs + (this.since === null ? 0 : Date.now() - this.since);
  }

  /** Arrete le minuteur et comptabilise la periode en cours. */
  private stop(): void {
    if (this.timer !== null) {
      clearTimeout(this.timer);
      this.timer = null;
    }
    if (this.since !== null) {
      this.usedMs += Date.now() - this.since;
      this.since = null;
    }
  }
}
