import {
  Component,
  ElementRef,
  afterNextRender,
  effect,
  inject,
  input,
  output,
  signal,
  untracked,
} from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';
import { blankToNull } from '../../core/api/crm';
import { LOST_REASONS, LostReason, REQUEST_LIMITS } from '../../core/api/requests-api';
import { FieldError } from '../../core/ui/field-error';
import { CrmMessage, serverFormError } from '../crm-shared';
import { lostReasonKey } from './requests-shared';

/** Raison et commentaire d'une perte. */
export interface LostChoice {
  readonly lostReason: LostReason;
  readonly lostComment: string | null;
}

/** Chemins du corps (StatusChangeRequest) -> controles de la fenetre. */
const LOST_FIELDS = { lostReasonGivenWhenLost: 'lostReason' } as const;

/**
 * Fenetre « Demande perdue » : raison obligatoire, commentaire facultatif (500 caracteres).
 * L'appelant envoie le changement de statut ; tant qu'il est en cours (`busy`), la fenetre reste
 * ouverte. Un 400 validation-failed passe en `error` : ses erreurs de champ s'affichent sous la
 * raison ou le commentaire (bandeau s'il en reste). « Annuler » (ou Echap) n'envoie rien.
 */
@Component({
  selector: 'app-lost-reason-dialog',
  imports: [ReactiveFormsModule, TranslatePipe, FieldError],
  template: `
    <div class="backdrop" (click)="cancelled.emit()"></div>
    <form
      class="dialog"
      role="dialog"
      aria-modal="true"
      aria-labelledby="lost-title"
      [formGroup]="form"
      (ngSubmit)="submit()"
      (keydown.escape)="cancelled.emit()"
      novalidate
    >
      <h2 id="lost-title" class="title">{{ 'crm.requests.lost.title' | translate }}</h2>
      @if (subject(); as s) {
        <p class="subject">
          <bdi>{{ s }}</bdi>
        </p>
      }
      <fieldset class="reasons">
        <legend>{{ 'crm.requests.fields.lostReason' | translate }}</legend>
        @for (r of reasons; track r) {
          <label>
            <input type="radio" formControlName="lostReason" [value]="r" [attr.data-reason]="r" />
            {{ reasonKey(r) | translate }}
          </label>
        }
        <app-field-error [control]="form.controls.lostReason" />
      </fieldset>
      <label class="field">
        <span>{{ 'crm.requests.fields.lostComment' | translate }}</span>
        <textarea formControlName="lostComment" name="lostComment" rows="3"></textarea>
        <app-field-error [control]="form.controls.lostComment" />
      </label>
      @if (message(); as m) {
        <p class="form-error" role="alert">
          @if (m.detail) {
            {{ m.detail }}
          } @else {
            {{ m.key ?? '' | translate: m.params }}
          }
        </p>
      }
      <div class="buttons">
        <button type="button" class="cancel" (click)="cancelled.emit()">
          {{ 'common.cancel' | translate }}
        </button>
        <button type="submit" class="confirm" [disabled]="busy()">
          {{ 'crm.requests.lost.confirm' | translate }}
        </button>
      </div>
    </form>
  `,
  styles: `
    .backdrop {
      position: fixed;
      inset: 0;
      background: rgb(0 0 0 / 35%);
      z-index: 10;
    }
    .dialog {
      position: fixed;
      inset-block-start: 12%;
      inset-inline: 0;
      margin-inline: auto;
      inline-size: min(30rem, calc(100% - 2rem));
      max-block-size: 80vh;
      overflow-y: auto;
      padding-block: 1.25rem;
      padding-inline: 1.5rem;
      border-radius: 0.5rem;
      background: var(--color-surface);
      box-shadow: 0 0.5rem 2rem rgb(0 0 0 / 20%);
      z-index: 11;
    }
    .title {
      margin-block: 0 0.75rem;
      font-size: 1.125rem;
    }
    .subject {
      margin-block: 0 0.75rem;
      font-weight: 600;
    }
    .reasons {
      display: flex;
      flex-direction: column;
      gap: 0.25rem;
      margin-block: 0 1rem;
      border: none;
      padding: 0;
    }
    legend {
      margin-block-end: 0.25rem;
      font-weight: 600;
    }
    .field {
      display: flex;
      flex-direction: column;
      gap: 0.25rem;
      margin-block-end: 1rem;
    }
    textarea {
      padding-block: 0.375rem;
      padding-inline: 0.5rem;
      border: 1px solid var(--color-border);
      border-radius: 0.25rem;
      font: inherit;
    }
    .form-error {
      margin-block: 0 0.75rem;
      color: var(--color-danger);
      font-size: 0.875rem;
    }
    .buttons {
      display: flex;
      justify-content: flex-end;
      gap: 0.5rem;
    }
    button {
      padding-block: 0.375rem;
      padding-inline: 1rem;
      border: 1px solid var(--color-border);
      border-radius: 0.25rem;
      background: transparent;
      color: inherit;
      font: inherit;
      cursor: pointer;
    }
    .confirm {
      border-color: var(--color-primary);
      background: var(--color-primary);
      color: #fff;
    }
  `,
})
export class LostReasonDialog {
  private readonly fb = inject(NonNullableFormBuilder);

  /** Client de la demande, affiche en titre secondaire. */
  readonly subject = input<string | null>(null);
  readonly busy = input(false);
  /** Erreur brute du dernier envoi (400 validation-failed), ou null. */
  readonly error = input<unknown>(null);

  readonly confirmed = output<LostChoice>();
  readonly cancelled = output<void>();

  protected readonly reasons = LOST_REASONS;
  protected readonly reasonKey = lostReasonKey;
  protected readonly message = signal<CrmMessage | null>(null);

  protected readonly form = this.fb.group({
    lostReason: this.fb.control<LostReason | ''>('', Validators.required),
    lostComment: ['', Validators.maxLength(REQUEST_LIMITS.lostComment)],
  });

  constructor() {
    const host = inject<ElementRef<HTMLElement>>(ElementRef);
    afterNextRender(() =>
      host.nativeElement.querySelector<HTMLInputElement>('input[type="radio"]')?.focus(),
    );
    effect(() => {
      const error = this.error();
      untracked(() =>
        this.message.set(error ? serverFormError(this.form, error, LOST_FIELDS) : null),
      );
    });
  }

  protected submit(): void {
    const { lostReason, lostComment } = this.form.getRawValue();
    if (this.form.invalid || lostReason === '') {
      this.form.markAllAsTouched();
      return;
    }
    this.message.set(null);
    this.confirmed.emit({ lostReason, lostComment: blankToNull(lostComment) });
  }
}
