import { HttpClient } from '@angular/common/http';
import { Injectable, inject } from '@angular/core';
import { Observable } from 'rxjs';

/** Membre de GET /api/v1/team (record TeamMemberItem de TeamController). */
export interface TeamMember {
  readonly id: string;
  /** Peut etre nul (compte cree sans nom). */
  readonly fullName: string | null;
  /** ACTIVE ou INVITED. */
  readonly status: string;
}

@Injectable({ providedIn: 'root' })
export class TeamApi {
  private readonly http = inject(HttpClient);

  /** Membres actifs et invites de l'agence, par nom. Ouvert a tout utilisateur de l'agence. */
  list(): Observable<TeamMember[]> {
    return this.http.get<TeamMember[]>('/api/v1/team');
  }
}
