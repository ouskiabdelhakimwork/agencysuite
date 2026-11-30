import { Component, ElementRef, afterNextRender, inject, output, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { DuplicateCandidate, blankToNull, duplicateCandidates } from '../../core/api/crm';
import {
  CUSTOMER_TYPES,
  CustomerResponse,
  CustomerType,
  CustomersApi,
} from '../../core/api/customers-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { phoneValidator } from '../../core/forms/phone';
import { DuplicateDialog } from '../../core/ui/duplicate-dialog';
import { FieldError } from '../../core/ui/field-error';
import { CrmMessage, enumKey, notBlank, serverFormError } from '../crm-shared';

/**
 * Limites de CreateCustomerRequest (memes valeurs que CUSTOMER_LIMITS de la fiche client, non
 * importee ici pour ne pas charger cet ecran avec les demandes).
 */
const CUSTOMER_LIMITS = { name: 200, phone: 30, email: 254 } as const;

/**
 * Creation rapide d'un client depuis le formulaire de demande : type, nom, telephone (controle
 * immediat), e-mail. Les autres champs restent vides ; le responsable est l'utilisateur courant,
 * comme dans le formulaire client. Doublon probable : meme fenetre qu'au lot 5.5
 * (« Enregistrer quand meme » renvoie `confirmDuplicate: true`). Le client cree est emis.
 */
@Component({
  selector: 'app-quick-customer-dialog',
  imports: [ReactiveFormsModule, TranslatePipe, FieldError, DuplicateDialog],
  template: `
    <div class="backdrop" (click)="cancelled.emit()"></div>
    <form
      class="dialog"
      role="dialog"
      aria-modal="true"
      aria-labelledby="quick-customer-title"
      [formGroup]="form"
      (ngSubmit)="submit()"
      (keydown.escape)="cancelled.emit()"
      novalidate
    >
      <h2 id="quick-customer-title" class="title">
        {{ 'crm.requests.quickCustomer.title' | translate }}
      </h2>
      <fieldset class="types">
        <legend>{{ 'crm.customers.fields.type' | translate }}</legend>
        @for (t of types; track t) {
          <label>
            <input type="radio" formControlName="type" [value]="t" [attr.data-type]="t" />
            {{ typeKey(t) | translate }}
          </label>
        }
      </fieldset>
      <label class="field">
        <span>{{ 'crm.customers.fields.name' | translate }}</span>
        <input type="text" formControlName="name" name="name" autocomplete="off" />
        <app-field-error [control]="form.controls.name" />
      </label>
      <label class="field">
        <span>{{ 'crm.fields.phone' | translate }}</span>
        <input type="tel" formControlName="phone" name="phone" dir="ltr" autocomplete="off" />
        <app-field-error [control]="form.controls.phone" />
      </label>
      <label class="field">
        <span>{{ 'crm.fields.email' | translate }}</span>
        <input type="email" formControlName="email" name="email" dir="ltr" autocomplete="off" />
        <app-field-error [control]="form.controls.email" />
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
          {{ 'crm.requests.quickCustomer.create' | translate }}
        </button>
      </div>
    </form>
    @if (duplicates(); as d) {
      <app-duplicate-dialog
        [candidates]="d"
        basePath="/customers"
        [busy]="busy()"
        (confirmed)="saveAnyway()"
        (cancelled)="duplicates.set(null)"
      />
    }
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
      inset-block-start: 10%;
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
    .types {
      display: flex;
      flex-wrap: wrap;
      gap: 1rem;
      margin-block: 0 0.75rem;
      border: none;
      padding: 0;
    }
    .field {
      display: flex;
      flex-direction: column;
      gap: 0.25rem;
      margin-block-end: 0.75rem;
    }
    input:not([type='radio']) {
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
export class QuickCustomerDialog {
  private readonly api = inject(CustomersApi);
  private readonly currentUser = inject(CurrentUserService);
  private readonly fb = inject(NonNullableFormBuilder);

  readonly created = output<CustomerResponse>();
  readonly cancelled = output<void>();

  protected readonly types = CUSTOMER_TYPES;
  protected readonly busy = signal(false);
  protected readonly message = signal<CrmMessage | null>(null);
  protected readonly duplicates = signal<readonly DuplicateCandidate[] | null>(null);

  protected readonly form = this.fb.group({
    type: this.fb.control<CustomerType>('INDIVIDUAL'),
    name: ['', [Validators.required, notBlank, Validators.maxLength(CUSTOMER_LIMITS.name)]],
    phone: ['', [Validators.maxLength(CUSTOMER_LIMITS.phone), phoneValidator()]],
    email: ['', [Validators.email, Validators.maxLength(CUSTOMER_LIMITS.email)]],
  });

  constructor() {
    const host = inject<ElementRef<HTMLElement>>(ElementRef);
    afterNextRender(() =>
      host.nativeElement.querySelector<HTMLInputElement>('input[name="name"]')?.focus(),
    );
  }

  protected typeKey(type: string): string {
    return enumKey('crm.customerType', CUSTOMER_TYPES, type);
  }

  protected submit(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    void this.save(false);
  }

  protected saveAnyway(): void {
    this.duplicates.set(null);
    void this.save(true);
  }

  private async save(confirmDuplicate: boolean): Promise<void> {
    const v = this.form.getRawValue();
    this.message.set(null);
    this.busy.set(true);
    try {
      const customer = await firstValueFrom(
        this.api.create({
          type: v.type,
          name: v.name.trim(),
          ice: null,
          ifNumber: null,
          rc: null,
          email: blankToNull(v.email),
          phone: blankToNull(v.phone),
          addressLine: null,
          city: null,
          country: null,
          preferredLocale: null,
          sector: null,
          source: null,
          ownerUserId: this.currentUser.profile()?.id ?? null,
          notes: null,
          confirmDuplicate,
        }),
      );
      this.created.emit(customer);
    } catch (error) {
      const candidates = confirmDuplicate ? null : duplicateCandidates(error);
      if (candidates) {
        this.duplicates.set(candidates);
      } else {
        this.message.set(serverFormError(this.form, error));
      }
    } finally {
      this.busy.set(false);
    }
  }
}
