import { Component } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { DocumentsSpace } from './documents-space';

/**
 * Ecran « Documents » du menu (`/documents`) : espace interne de l'agence (modeles, documents de l'agence,
 * divers). Socle : visible de tout utilisateur d'agence, sans module a souscrire. Le dossier ouvert est le
 * parametre d'URL `folder` (voir DocumentsSpace).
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
export class DocumentsPage {}
