import { Injectable, computed, inject, signal } from '@angular/core';
import { firstValueFrom } from 'rxjs';
import { TeamApi, TeamMember } from '../api/team-api';

export type TeamDirectoryState = 'idle' | 'loading' | 'ready' | 'error';

/**
 * Affichage d'un responsable : nom (isole dans un <bdi>), « Utilisateur inconnu » (identifiant
 * absent de l'annuaire : utilisateur desactive) ou « — » (aucun responsable, nom vide, annuaire
 * pas encore charge ou indisponible).
 */
export type OwnerLabel =
  | { readonly kind: 'name'; readonly name: string }
  | { readonly kind: 'unknown' }
  | { readonly kind: 'none' };

const NONE: OwnerLabel = { kind: 'none' };
const UNKNOWN: OwnerLabel = { kind: 'unknown' };

/**
 * Annuaire de l'equipe (GET /api/v1/team), charge une fois par session et a nouveau a la
 * demande apres une erreur. Sert a afficher le nom des responsables et a les proposer dans les
 * formulaires et les filtres. L'etat vit seulement en memoire.
 */
@Injectable({ providedIn: 'root' })
export class TeamDirectory {
  private readonly api = inject(TeamApi);

  private readonly stateSignal = signal<TeamDirectoryState>('idle');
  private readonly membersSignal = signal<readonly TeamMember[]>([]);
  private readonly byId = computed(
    () => new Map(this.membersSignal().map((member) => [member.id, member])),
  );
  private pending: Promise<void> | null = null;

  readonly state = this.stateSignal.asReadonly();
  /** Membres actifs et invites, dans l'ordre du serveur (par nom). */
  readonly members = this.membersSignal.asReadonly();

  /** Charge l'annuaire s'il ne l'est pas deja (appels paralleles partages). Ne rejette jamais. */
  load(): Promise<void> {
    if (this.pending) {
      return this.pending;
    }
    if (this.stateSignal() === 'ready') {
      return Promise.resolve();
    }
    this.stateSignal.set('loading');
    this.pending = firstValueFrom(this.api.list())
      .then(
        (members) => {
          this.membersSignal.set(members);
          this.stateSignal.set('ready');
        },
        () => this.stateSignal.set('error'),
      )
      .finally(() => {
        this.pending = null;
      });
    return this.pending;
  }

  /** Lit des signaux : se met a jour dans les templates quand l'annuaire arrive. */
  label(userId: string | null | undefined): OwnerLabel {
    if (!userId || this.stateSignal() !== 'ready') {
      return NONE;
    }
    const member = this.byId().get(userId);
    if (!member) {
      return UNKNOWN;
    }
    const name = member.fullName?.trim();
    return name ? { kind: 'name', name } : NONE;
  }

  /** Vrai si l'identifiant figure dans l'annuaire charge. */
  has(userId: string | null | undefined): boolean {
    return !!userId && this.byId().has(userId);
  }
}
