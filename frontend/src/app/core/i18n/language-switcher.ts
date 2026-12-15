import { Component, inject } from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { LanguageService } from './language.service';

/** Selecteur de langue FR / AR / EN (menu du compte, ou en-tete quand personne n'est connecte). */
@Component({
  selector: 'app-language-switcher',
  imports: [TranslatePipe],
  template: `
    <nav class="lang-switcher" [attr.aria-label]="'shell.language' | translate">
      @for (lang of language.languages; track lang.code) {
        <button
          type="button"
          [attr.lang]="lang.code"
          [class.active]="lang.code === language.current().code"
          [attr.aria-pressed]="lang.code === language.current().code"
          (click)="language.use(lang.code)"
        >
          {{ lang.label }}
        </button>
      }
    </nav>
  `,
  styles: `
    .lang-switcher {
      display: flex;
      flex-wrap: wrap;
      gap: 0.25rem;
    }
    button {
      min-block-size: 2rem;
      padding-block: 0.125rem;
      padding-inline: 0.75rem;
      border: 1px solid var(--border-strong);
      border-radius: var(--radius-pill);
      background: transparent;
      color: inherit;
      font-size: 0.875rem;
      font-weight: 600;
    }
    @media (max-width: 47.9375rem) {
      button {
        min-block-size: 1.875rem;
        padding-inline: 0.625rem;
        font-size: 0.8125rem;
      }
    }
    button.active {
      background: var(--brand-secondary);
      border-color: var(--on-secondary);
      color: var(--on-secondary);
    }
  `,
})
export class LanguageSwitcher {
  protected readonly language = inject(LanguageService);
}
