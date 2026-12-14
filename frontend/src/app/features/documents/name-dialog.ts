import {
  Component,
  ElementRef,
  afterNextRender,
  computed,
  inject,
  input,
  linkedSignal,
  output,
  signal,
} from '@angular/core';
import { TranslatePipe } from '@ngx-translate/core';
import { CrmMessage } from '../crm-shared';

/**
 * Dialogue pour saisir un nom : creer un dossier, renommer un dossier ou un fichier. Le parent l'affiche avec
 * @if et reagit a `submitted` (le nom saisi, sans espaces aux extremites) ou `cancelled`. Pour un fichier,
 * `extension` est affichee a cote du champ, fixe : le champ ne modifie que le nom sans extension et le parent
 * ajoute l'extension (le serveur refuse de toute facon une extension qui ne correspond pas au contenu). Le nom
 * est juge par le serveur (longueur, caracteres) : son message arrive par `error` et s'affiche dans le dialogue.
 */
@Component({
  selector: 'app-name-dialog',
  imports: [TranslatePipe],
  template: `
    <div class="backdrop" (click)="cancelled.emit()"></div>
    <form
      class="dialog name-dialog"
      role="dialog"
      aria-modal="true"
      aria-labelledby="name-dialog-title"
      novalidate
      (submit)="submit($event)"
      (keydown.escape)="cancelled.emit()"
    >
      <h2 id="name-dialog-title" class="title">{{ titleKey() | translate }}</h2>
      <label class="field">
        <span>{{ labelKey() | translate }}</span>
        <span class="name-row">
          <input
            type="text"
            class="name-input"
            autocomplete="off"
            dir="auto"
            [value]="value()"
            [attr.aria-invalid]="blank() ? 'true' : null"
            [attr.aria-describedby]="blank() ? 'name-dialog-error' : null"
            (input)="edited($event)"
          />
          @if (extension(); as ext) {
            <span class="fixed-extension" dir="ltr">{{ ext }}</span>
          }
        </span>
      </label>
      @if (extension()) {
        <p class="extension-hint">{{ 'documents.nameDialog.extensionHint' | translate }}</p>
      }
      @if (blank()) {
        <p id="name-dialog-error" class="field-error" role="alert">
          {{ 'common.form.required' | translate }}
        </p>
      }
      @if (error(); as e) {
        <p class="form-error" role="alert">
          @if (e.detail) {
            {{ e.detail }}
          } @else {
            {{ e.key ?? '' | translate: e.params }}
          }
        </p>
      }
      <div class="buttons">
        <button type="button" class="cancel" (click)="cancelled.emit()">
          {{ 'common.cancel' | translate }}
        </button>
        <button type="submit" class="primary confirm" [disabled]="busy()">
          {{ confirmKey() | translate }}
        </button>
      </div>
    </form>
  `,
  styles: `
    .name-row {
      display: flex;
      align-items: center;
      gap: 0.5rem;
    }
    .name-input {
      flex: 1 1 auto;
      min-inline-size: 0;
    }
    .fixed-extension {
      flex: none;
      padding-block: 0.25rem;
      padding-inline: 0.5rem;
      border-radius: var(--radius-control);
      background: var(--neutral-bg);
      color: var(--neutral-text);
      font-weight: 600;
      unicode-bidi: isolate;
    }
    .extension-hint {
      margin-block: 0.5rem 0;
      color: var(--text-muted);
      font-size: 0.8125rem;
    }
    .field-error,
    .form-error {
      margin-block: 0.5rem 0;
    }
    .buttons {
      margin-block-start: 1.25rem;
    }
  `,
})
export class NameDialog {
  readonly titleKey = input.required<string>();
  readonly labelKey = input.required<string>();
  readonly confirmKey = input.required<string>();
  /** Valeur de depart du champ : le nom sans extension pour un fichier ; vide pour un nouveau dossier. */
  readonly initial = input('');
  /** Extension fixe d'un fichier (sans point), affichee a cote du champ ; vide : le champ est le nom entier. */
  readonly extension = input('');
  /** Enregistrement en cours : le bouton est desactive (pas de double envoi). */
  readonly busy = input(false);
  /** Refus du serveur (ou erreur generique) a afficher dans le dialogue. */
  readonly error = input<CrmMessage | null>(null);

  readonly submitted = output<string>();
  readonly cancelled = output<void>();

  protected readonly value = linkedSignal(() => this.initial());
  private readonly attempted = signal(false);
  /** Un nom vide ou fait d'espaces : refuse sans appeler le serveur, une fois le formulaire valide. */
  protected readonly blank = computed(() => this.attempted() && this.value().trim() === '');

  constructor() {
    const host = inject<ElementRef<HTMLElement>>(ElementRef);
    afterNextRender(() => {
      const field = host.nativeElement.querySelector<HTMLInputElement>('.name-input');
      field?.focus();
      field?.select();
    });
  }

  protected edited(event: Event): void {
    this.value.set((event.target as HTMLInputElement).value);
  }

  protected submit(event: Event): void {
    event.preventDefault();
    this.attempted.set(true);
    const name = this.value().trim();
    if (name === '' || this.busy()) {
      return;
    }
    this.submitted.emit(name);
  }
}
