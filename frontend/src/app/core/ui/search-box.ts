import { Component, input, output } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { TranslatePipe } from '@ngx-translate/core';
import { Subject, debounceTime } from 'rxjs';

/** Pause de saisie avant la recherche. */
export const SEARCH_DELAY_MS = 300;

/**
 * Champ de recherche : emet le texte saisi apres une courte pause (300 ms). L'appelant annule
 * l'appel precedent (switchMap) ; un texte vide signifie « liste complete ».
 */
@Component({
  selector: 'app-search-box',
  imports: [TranslatePipe],
  template: `
    <input
      type="search"
      class="search-input"
      autocomplete="off"
      [value]="value()"
      [attr.aria-label]="labelKey() | translate"
      [placeholder]="labelKey() | translate"
      (input)="typed($event)"
    />
  `,
  styles: `
    :host {
      display: block;
    }
    .search-input {
      inline-size: 100%;
      padding-block: 0.375rem;
      padding-inline: 0.5rem;
      border: 1px solid var(--color-border);
      border-radius: 0.25rem;
      font: inherit;
    }
  `,
})
export class SearchBox {
  /** Texte affiche (par exemple celui de l'URL). */
  readonly value = input('');
  readonly labelKey = input.required<string>();
  /** Texte saisi, apres la pause. */
  readonly search = output<string>();

  private readonly typing = new Subject<string>();

  constructor() {
    this.typing
      .pipe(debounceTime(SEARCH_DELAY_MS), takeUntilDestroyed())
      .subscribe((text) => this.search.emit(text));
  }

  protected typed(event: Event): void {
    this.typing.next((event.target as HTMLInputElement).value);
  }
}
