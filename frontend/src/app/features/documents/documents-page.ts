import { Component, viewChild } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { DocumentsSpace } from './documents-space';
import { LeavesWithUploads } from './leave-guard';

/**
 * Ecran « Documents » du menu (`/documents`) : espace interne de l'agence (modeles, documents de l'agence,
 * divers). Socle : visible de tout utilisateur d'agence, sans module a souscrire. Le dossier ouvert est le
 * parametre d'URL `folder` (voir DocumentsSpace). Quitter l'ecran avec un envoi en cours demande confirmation
 * (garde de sortie de la route, qui interroge l'espace).
 */
@Component({
  selector: 'app-documents-page',
  imports: [TranslatePipe, DocumentsSpace],
  template: `
    <section class="documents-page">
      <header class="page-header">
        <h1>{{ 'documents.title' | translate }}</h1>
      </header>
      <app-documents-space [type]="'internal'" />
    </section>
  `,
  styleUrl: '../admin-page.scss',
})
export class DocumentsPage implements LeavesWithUploads {
  private readonly space = viewChild(DocumentsSpace);

  confirmLeave(): boolean | Promise<boolean> {
    return this.space()?.confirmLeave() ?? true;
  }
}
