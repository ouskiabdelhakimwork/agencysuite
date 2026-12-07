import { Component, computed, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { ADMIN_LINKS, CRM_LINKS } from '../../core/shell/nav-links';

/**
 * Page d'accueil : salutation, nom de l'agence et raccourcis vers les ecrans existants que
 * l'utilisateur a le droit de voir (memes ecrans et memes droits que le menu). Aucun chiffre :
 * il n'y a pas de tableau de bord.
 */
@Component({
  selector: 'app-home',
  imports: [TranslatePipe, RouterLink],
  templateUrl: './home.html',
  styleUrl: './home.scss',
})
export class Home {
  protected readonly user = inject(CurrentUserService);

  /** Raccourcis : CRM pour tout utilisateur d'agence, administration selon les permissions. */
  protected readonly shortcuts = computed(() => {
    if (!this.user.profile()) {
      return [];
    }
    return [...CRM_LINKS, ...ADMIN_LINKS.filter((link) => this.user.has(link.permission))];
  });
}
