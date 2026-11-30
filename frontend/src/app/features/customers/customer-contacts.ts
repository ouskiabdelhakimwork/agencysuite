import { Component, computed, inject, input, output, signal } from '@angular/core';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { blankToNull } from '../../core/api/crm';
import {
  ContactFields,
  ContactResponse,
  CustomerResponse,
  CustomersApi,
} from '../../core/api/customers-api';
import { ConfirmDialog } from '../../core/ui/confirm-dialog';
import { phoneValidator } from '../../core/forms/phone';
import { FieldError } from '../../core/ui/field-error';
import { Notice, NoticeBanner } from '../../core/ui/notice';
import { CrmMessage, errorNotice, notBlank, serverFormError, successNotice } from '../crm-shared';

/** Limites alignees sur ContactRequest. */
export const CONTACT_LIMITS = { fullName: 200, jobTitle: 100, email: 254, phone: 30 } as const;

type Editing =
  { readonly mode: 'new' } | { readonly mode: 'edit'; readonly contact: ContactResponse };

/**
 * Onglet « Contacts » d'une entreprise : liste (principal en premier), ajout, modification,
 * suppression (avec confirmation) et case « Contact principal ». Apres chaque changement, la
 * fiche est relue et transmise au parent (`updated`).
 */
@Component({
  selector: 'app-customer-contacts',
  imports: [ReactiveFormsModule, TranslatePipe, ConfirmDialog, FieldError, NoticeBanner],
  host: { class: 'embedded' },
  templateUrl: './customer-contacts.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss'],
})
export class CustomerContacts {
  private readonly api = inject(CustomersApi);
  private readonly fb = inject(NonNullableFormBuilder);

  readonly customer = input.required<CustomerResponse>();
  readonly canWrite = input(false);
  /** Fiche relue apres un changement (contacts et versions a jour). */
  readonly updated = output<CustomerResponse>();

  /** Principal en premier ; ensuite l'ordre du serveur (par nom). */
  protected readonly contacts = computed(() =>
    [...this.customer().contacts].sort((a, b) => Number(b.isPrimary) - Number(a.isPrimary)),
  );
  protected readonly editing = signal<Editing | null>(null);
  protected readonly busy = signal(false);
  protected readonly formError = signal<CrmMessage | null>(null);
  protected readonly notice = signal<Notice | null>(null);
  protected readonly toDelete = signal<ContactResponse | null>(null);

  protected readonly form = this.fb.group({
    fullName: ['', [Validators.required, notBlank, Validators.maxLength(CONTACT_LIMITS.fullName)]],
    jobTitle: ['', Validators.maxLength(CONTACT_LIMITS.jobTitle)],
    email: ['', [Validators.email, Validators.maxLength(CONTACT_LIMITS.email)]],
    phone: ['', [Validators.maxLength(CONTACT_LIMITS.phone), phoneValidator()]],
    isPrimary: [false],
  });

  protected openNew(): void {
    this.form.reset();
    this.formError.set(null);
    this.notice.set(null);
    this.editing.set({ mode: 'new' });
  }

  protected openEdit(contact: ContactResponse): void {
    this.fill(contact);
    this.formError.set(null);
    this.notice.set(null);
    this.editing.set({ mode: 'edit', contact });
  }

  protected close(): void {
    this.editing.set(null);
    this.formError.set(null);
  }

  protected async submit(): Promise<void> {
    const editing = this.editing();
    if (!editing) {
      return;
    }
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const v = this.form.getRawValue();
    const fields: ContactFields = {
      fullName: v.fullName.trim(),
      jobTitle: blankToNull(v.jobTitle),
      email: blankToNull(v.email),
      phone: blankToNull(v.phone),
      isPrimary: v.isPrimary,
    };
    const customerId = this.customer().id;
    this.formError.set(null);
    this.busy.set(true);
    try {
      await firstValueFrom(
        editing.mode === 'new'
          ? this.api.addContact(customerId, fields)
          : this.api.updateContact(customerId, editing.contact.id, {
              ...fields,
              version: editing.contact.version,
            }),
      );
      this.editing.set(null);
      this.notice.set(successNotice('crm.customers.contacts.saved'));
      await this.refresh();
    } catch (error) {
      // La saisie reste dans le formulaire.
      this.formError.set(serverFormError(this.form, error));
    } finally {
      this.busy.set(false);
    }
  }

  /** Conflit de version : la saisie est remplacee par le contact a jour, sur demande seulement. */
  protected async reloadAfterConflict(): Promise<void> {
    const editing = this.editing();
    this.busy.set(true);
    try {
      const fresh = await this.refresh();
      if (fresh && editing?.mode === 'edit') {
        const contact = fresh.contacts.find((c) => c.id === editing.contact.id);
        if (contact) {
          this.openEdit(contact);
        } else {
          this.close();
        }
      }
      this.formError.set(null);
    } finally {
      this.busy.set(false);
    }
  }

  protected askDelete(contact: ContactResponse): void {
    this.toDelete.set(contact);
  }

  protected cancelDelete(): void {
    this.toDelete.set(null);
  }

  protected async confirmDelete(): Promise<void> {
    const contact = this.toDelete();
    this.toDelete.set(null);
    if (!contact) {
      return;
    }
    this.busy.set(true);
    try {
      await firstValueFrom(this.api.deleteContact(this.customer().id, contact.id));
      if (this.editing()?.mode === 'edit') {
        this.close();
      }
      this.notice.set(successNotice('crm.customers.contacts.deleted'));
      await this.refresh();
    } catch (error) {
      this.notice.set(errorNotice(error));
    } finally {
      this.busy.set(false);
    }
  }

  protected dismissNotice(): void {
    this.notice.set(null);
  }

  /** Relit la fiche et la transmet au parent ; null en cas d'erreur (message affiche). */
  private async refresh(): Promise<CustomerResponse | null> {
    try {
      const fresh = await firstValueFrom(this.api.get(this.customer().id));
      this.updated.emit(fresh);
      return fresh;
    } catch (error) {
      this.notice.set(errorNotice(error));
      return null;
    }
  }

  private fill(contact: ContactResponse): void {
    this.form.reset({
      fullName: contact.fullName,
      jobTitle: contact.jobTitle ?? '',
      email: contact.email ?? '',
      phone: contact.phone ?? '',
      isPrimary: contact.isPrimary,
    });
  }
}
