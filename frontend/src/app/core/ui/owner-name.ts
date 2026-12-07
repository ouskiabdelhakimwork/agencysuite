import { Component, computed, inject, input } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { TeamDirectory } from '../team/team-directory.service';

/**
 * Nom du responsable, d'apres l'annuaire de l'equipe (charge par l'ecran) : nom isole dans un
 * <bdi>, « Utilisateur inconnu » si l'identifiant n'est pas dans l'annuaire, « — » sinon.
 * Jamais d'identifiant technique.
 */
@Component({
  selector: 'app-owner-name',
  imports: [TranslatePipe],
  template: `
    @if (name(); as n) {
      <bdi class="owner-name">{{ n }}</bdi>
    } @else if (unknown()) {
      <span class="owner-unknown">{{ 'common.owner.unknown' | translate }}</span>
    } @else {
      <span class="owner-none">—</span>
    }
  `,
})
export class OwnerName {
  private readonly team = inject(TeamDirectory);

  readonly userId = input<string | null>(null);

  private readonly label = computed(() => this.team.label(this.userId()));
  protected readonly name = computed(() => {
    const label = this.label();
    return label.kind === 'name' ? label.name : null;
  });
  protected readonly unknown = computed(() => this.label().kind === 'unknown');
}
