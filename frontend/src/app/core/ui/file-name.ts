import { Component, computed, input } from '@angular/core';

/** Un nom de fichier en deux morceaux : le nom sans extension et l'extension (sans point, casse d'origine). */
export interface FileNameParts {
  readonly stem: string;
  /** Vide si le fichier n'a pas d'extension. */
  readonly extension: string;
}

/**
 * Coupe un nom de fichier au dernier point : « contrat.v2.pdf » donne « contrat.v2 » et « pdf ». Pas
 * d'extension (le nom entier est alors le nom) quand il n'y a pas de point, quand le seul point est le
 * premier caractere (« .profil »), quand il est le dernier, ou quand ce qui le suit contient une espace
 * (« Dr. Karim » : ce n'est pas une extension). Meme regle de coupure que le serveur (`FileNames`).
 */
export function splitFileName(name: string): FileNameParts {
  const dot = name.lastIndexOf('.');
  if (dot <= 0 || dot === name.length - 1) {
    return { stem: name, extension: '' };
  }
  const extension = name.slice(dot + 1);
  return /\s/.test(extension)
    ? { stem: name, extension: '' }
    : { stem: name.slice(0, dot), extension };
}

/**
 * Nom de fichier pour l'ecran : le nom sans extension dans un <bdi> (un nom arabe garde son ordre dans une
 * page francaise, et un nom latin dans une page arabe), l'extension a part, en gauche-a-droite, en petite
 * etiquette. Sans cela, « عقد.pdf » s'afficherait « pdf.عقد » : le point et l'extension latine sont
 * rejetes de l'autre cote du nom arabe. Le nom complet est dans l'infobulle et dans `aria-label` (porte par
 * un groupe : un <span> nu ignore `aria-label` pour les lecteurs d'ecran) ; les morceaux visibles sont
 * masques aux lecteurs d'ecran pour ne pas etre lus deux fois. Toujours du texte, jamais du HTML.
 */
@Component({
  selector: 'app-file-name',
  template: `
    <span class="file-label" role="group" [attr.aria-label]="name()" [attr.title]="name()"
      ><bdi class="file-stem" aria-hidden="true">{{ parts().stem }}</bdi>
      @if (parts().extension; as extension) {
        <span class="file-ext" dir="ltr" aria-hidden="true">{{ extension }}</span>
      }
    </span>
  `,
  styles: `
    :host {
      display: inline-block;
      max-inline-size: 100%;
      min-inline-size: 0;
    }
    .file-label {
      display: inline-flex;
      align-items: baseline;
      gap: 0.375rem;
      max-inline-size: 100%;
    }
    .file-stem {
      min-inline-size: 0;
      overflow-wrap: anywhere;
    }
    .file-ext {
      flex: none;
      padding-block: 0.0625rem;
      padding-inline: 0.375rem;
      border-radius: var(--radius-control);
      background: var(--neutral-bg);
      color: var(--neutral-text);
      font-size: 0.6875rem;
      font-weight: 600;
      letter-spacing: var(--caps-spacing);
      line-height: 1.4;
      text-transform: var(--caps-transform);
      unicode-bidi: isolate;
    }
  `,
})
export class FileName {
  /** Nom complet du fichier, extension comprise. */
  readonly name = input.required<string>();

  protected readonly parts = computed(() => splitFileName(this.name()));
}
