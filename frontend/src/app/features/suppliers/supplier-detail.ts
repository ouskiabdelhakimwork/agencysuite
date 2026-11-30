import { DatePipe, NgTemplateOutlet } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Observable, firstValueFrom, map } from 'rxjs';
import { DuplicateCandidate, blankToNull, duplicateCandidates, isUuid } from '../../core/api/crm';
import {
  SUPPLIER_TYPES,
  SupplierFields,
  SupplierResponse,
  SupplierType,
  SuppliersApi,
  isSupplierType,
} from '../../core/api/suppliers-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { countryName, countryOptions } from '../../core/i18n/countries';
import { DEFAULT_CURRENCY, currencyName, currencyOptionsWith } from '../../core/i18n/currencies';
import { LanguageService } from '../../core/i18n/language.service';
import { DATE_TIME_FORMAT } from '../../core/i18n/locale-data';
import { ConfirmDialog } from '../../core/ui/confirm-dialog';
import { DuplicateDialog } from '../../core/ui/duplicate-dialog';
import { phoneValidator } from '../../core/forms/phone';
import { FieldError } from '../../core/ui/field-error';
import { Notice, NoticeBanner } from '../../core/ui/notice';
import {
  CrmMessage,
  crmError,
  errorNotice,
  notBlank,
  serverFormError,
  successNotice,
} from '../crm-shared';
import { SUPPLIER_WRITE, supplierTypeKey } from './supplier-shared';
import { SupplierProducts } from './supplier-products';

/** Limites alignees sur CreateSupplierRequest et UpdateSupplierRequest. */
export const SUPPLIER_LIMITS = {
  name: 200,
  email: 254,
  phone: 30,
  contactName: 200,
  addressLine: 300,
  city: 100,
  paymentTerms: 500,
  notes: 2000,
} as const;

/** ICE : exactement 15 chiffres, facultatif (SupplierRequests.ICE_PATTERN). */
export const SUPPLIER_ICE_PATTERN = /^\d{15}$/;

const DEFAULT_COUNTRY = 'MA';

type DetailState = 'loading' | 'ready' | 'not-found' | 'error';
type Tab = 'info' | 'products';

/**
 * Fiche fournisseur (`/suppliers/:id`) et creation (`/suppliers/new`) : onglets Informations et
 * Prestations ; doublon probable (ICE, e-mail, telephone), conflit de version sans perte de
 * saisie, archivage et restauration. Ecriture masquee sans supplier.write.
 */
@Component({
  selector: 'app-supplier-detail',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    NgTemplateOutlet,
    TranslatePipe,
    DatePipe,
    ConfirmDialog,
    DuplicateDialog,
    FieldError,
    NoticeBanner,
    SupplierProducts,
  ],
  templateUrl: './supplier-detail.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss'],
})
export class SupplierDetail {
  private readonly api = inject(SuppliersApi);
  private readonly currentUser = inject(CurrentUserService);
  private readonly language = inject(LanguageService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly fb = inject(NonNullableFormBuilder);

  protected readonly types = SUPPLIER_TYPES;
  protected readonly typeKey = supplierTypeKey;
  protected readonly dateFormat = DATE_TIME_FORMAT;
  protected readonly lang = computed(() => this.language.current().code);
  protected readonly countries = computed(() => countryOptions(this.lang()));

  protected readonly state = signal<DetailState>('loading');
  protected readonly supplier = signal<SupplierResponse | null>(null);
  protected readonly creating = signal(false);
  protected readonly editing = signal(false);
  protected readonly tab = signal<Tab>('info');
  protected readonly busy = signal(false);
  protected readonly formError = signal<CrmMessage | null>(null);
  protected readonly notice = signal<Notice | null>(null);
  protected readonly duplicates = signal<readonly DuplicateCandidate[] | null>(null);
  protected readonly confirmingArchive = signal(false);
  /** Requete refusee pour doublon probable, renvoyee avec confirmDuplicate: true. */
  private retryWithConfirmation: (() => Promise<void>) | null = null;
  /** Version de la fiche au debut de la modification (verrouillage optimiste). */
  private editVersion = 0;

  protected readonly canWrite = computed(() => this.currentUser.has(SUPPLIER_WRITE));

  protected readonly form = this.fb.group({
    type: this.fb.control<SupplierType>('HOTEL'),
    name: ['', [Validators.required, notBlank, Validators.maxLength(SUPPLIER_LIMITS.name)]],
    ice: ['', Validators.pattern(SUPPLIER_ICE_PATTERN)],
    contactName: ['', Validators.maxLength(SUPPLIER_LIMITS.contactName)],
    email: ['', [Validators.email, Validators.maxLength(SUPPLIER_LIMITS.email)]],
    phone: ['', [Validators.maxLength(SUPPLIER_LIMITS.phone), phoneValidator()]],
    addressLine: ['', Validators.maxLength(SUPPLIER_LIMITS.addressLine)],
    city: ['', Validators.maxLength(SUPPLIER_LIMITS.city)],
    country: [DEFAULT_COUNTRY],
    defaultCurrency: [DEFAULT_CURRENCY],
    paymentTerms: ['', Validators.maxLength(SUPPLIER_LIMITS.paymentTerms)],
    notes: ['', Validators.maxLength(SUPPLIER_LIMITS.notes)],
  });

  protected readonly formValue = toSignal(
    this.form.valueChanges.pipe(map(() => this.form.getRawValue())),
    { initialValue: this.form.getRawValue() },
  );
  protected readonly currencies = computed(() =>
    currencyOptionsWith(this.lang(), this.formValue().defaultCurrency),
  );
  /** Devise par defaut modifiee sur un fournisseur existant : les tarifs gardent la leur. */
  protected readonly currencyChanged = computed(() => {
    const current = this.supplier();
    return (
      !this.creating() &&
      current !== null &&
      this.formValue().defaultCurrency !== current.defaultCurrency
    );
  });

  constructor() {
    this.route.paramMap
      .pipe(
        map((params) => params.get('id')),
        takeUntilDestroyed(),
      )
      .subscribe((id) => void this.open(id));
  }

  protected countryLabel(code: string | null): string | null {
    return countryName(code, this.lang());
  }

  protected currencyLabel(code: string): string {
    const name = currencyName(code, this.lang());
    return name ? `${code} — ${name}` : code;
  }

  protected select(tab: Tab): void {
    this.tab.set(tab);
  }

  // --- Chargement --------------------------------------------------------------------------

  protected retry(): void {
    void this.open(this.route.snapshot.paramMap.get('id'));
  }

  private async open(id: string | null): Promise<void> {
    this.editing.set(false);
    this.tab.set('info');
    this.notice.set(null);
    this.formError.set(null);
    this.duplicates.set(null);
    if (id === null) {
      this.creating.set(true);
      this.supplier.set(null);
      this.fillForm(null);
      this.editing.set(true);
      this.state.set('ready');
      return;
    }
    this.creating.set(false);
    if (!isUuid(id)) {
      this.state.set('not-found');
      return;
    }
    this.state.set('loading');
    try {
      this.supplier.set(await firstValueFrom(this.api.get(id)));
      this.state.set('ready');
    } catch (error) {
      this.state.set(isNotFound(error) ? 'not-found' : 'error');
    }
  }

  // --- Modification et creation ------------------------------------------------------------

  protected startEdit(): void {
    const supplier = this.supplier();
    if (!supplier) {
      return;
    }
    this.fillForm(supplier);
    this.editVersion = supplier.version;
    this.formError.set(null);
    this.notice.set(null);
    this.tab.set('info');
    this.editing.set(true);
  }

  protected cancelEdit(): void {
    if (this.creating()) {
      void this.router.navigateByUrl('/suppliers');
      return;
    }
    this.editing.set(false);
    this.formError.set(null);
  }

  protected submit(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const fields = this.fields();
    const current = this.supplier();
    if (this.creating() || !current) {
      void this.save(
        (confirmDuplicate) => this.api.create({ ...fields, confirmDuplicate }),
        (created) => void this.router.navigate(['/suppliers', created.id], { replaceUrl: true }),
      );
      return;
    }
    const version = this.editVersion;
    void this.save(
      (confirmDuplicate) => this.api.update(current.id, { ...fields, version, confirmDuplicate }),
      (saved) => {
        this.supplier.set(saved);
        this.editing.set(false);
        this.notice.set(successNotice('suppliers.detail.saved'));
      },
    );
  }

  /** Un 409 possible-duplicate ouvre la fenetre ; la saisie reste dans le formulaire. */
  private async save(
    call: (confirmDuplicate: boolean) => Observable<SupplierResponse>,
    done: (saved: SupplierResponse) => void,
    confirmDuplicate = false,
  ): Promise<void> {
    this.formError.set(null);
    this.busy.set(true);
    try {
      const saved = await firstValueFrom(call(confirmDuplicate));
      this.retryWithConfirmation = null;
      done(saved);
    } catch (error) {
      const candidates = confirmDuplicate ? null : duplicateCandidates(error);
      if (candidates) {
        this.retryWithConfirmation = () => this.save(call, done, true);
        this.duplicates.set(candidates);
      } else {
        this.formError.set(serverFormError(this.form, error));
      }
    } finally {
      this.busy.set(false);
    }
  }

  protected saveAnyway(): void {
    const retry = this.retryWithConfirmation;
    this.duplicates.set(null);
    this.retryWithConfirmation = null;
    void retry?.();
  }

  protected closeDuplicates(): void {
    this.duplicates.set(null);
    this.retryWithConfirmation = null;
  }

  /** Conflit de version : la saisie est remplacee par la fiche a jour, seulement sur demande. */
  protected async reloadAfterConflict(): Promise<void> {
    const current = this.supplier();
    if (!current) {
      return;
    }
    this.busy.set(true);
    try {
      const fresh = await firstValueFrom(this.api.get(current.id));
      this.supplier.set(fresh);
      this.fillForm(fresh);
      this.editVersion = fresh.version;
      this.formError.set(null);
    } catch (error) {
      this.formError.set(crmError(error));
    } finally {
      this.busy.set(false);
    }
  }

  // --- Archivage --------------------------------------------------------------------------

  protected askArchive(): void {
    this.confirmingArchive.set(true);
  }

  protected cancelArchive(): void {
    this.confirmingArchive.set(false);
  }

  protected archive(): void {
    this.confirmingArchive.set(false);
    void this.changeArchived((id) => this.api.archive(id), 'suppliers.detail.archivedDone');
  }

  protected restore(): void {
    void this.changeArchived((id) => this.api.restore(id), 'suppliers.detail.restoredDone');
  }

  private async changeArchived(
    call: (id: string) => Observable<SupplierResponse>,
    doneKey: string,
  ): Promise<void> {
    const current = this.supplier();
    if (!current) {
      return;
    }
    this.busy.set(true);
    try {
      this.supplier.set(await firstValueFrom(call(current.id)));
      this.notice.set(successNotice(doneKey));
    } catch (error) {
      this.notice.set(errorNotice(error));
    } finally {
      this.busy.set(false);
    }
  }

  protected dismissNotice(): void {
    this.notice.set(null);
  }

  // --- Formulaire ---------------------------------------------------------------------------

  private fillForm(supplier: SupplierResponse | null): void {
    const s = supplier;
    this.form.reset({
      type: isSupplierType(s?.type) ? s.type : 'HOTEL',
      name: s?.name ?? '',
      ice: s?.ice ?? '',
      contactName: s?.contactName ?? '',
      email: s?.email ?? '',
      phone: s?.phone ?? '',
      addressLine: s?.addressLine ?? '',
      city: s?.city ?? '',
      country: s ? (s.country ?? '') : DEFAULT_COUNTRY,
      defaultCurrency: s?.defaultCurrency ?? DEFAULT_CURRENCY,
      paymentTerms: s?.paymentTerms ?? '',
      notes: s?.notes ?? '',
    });
  }

  /** Corps envoye : champs vides -> null (le serveur applique MA et MAD par defaut). */
  private fields(): SupplierFields {
    const v = this.form.getRawValue();
    return {
      type: v.type,
      name: v.name.trim(),
      ice: blankToNull(v.ice),
      email: blankToNull(v.email),
      phone: blankToNull(v.phone),
      contactName: blankToNull(v.contactName),
      addressLine: blankToNull(v.addressLine),
      city: blankToNull(v.city),
      country: blankToNull(v.country),
      defaultCurrency: blankToNull(v.defaultCurrency),
      paymentTerms: blankToNull(v.paymentTerms),
      notes: blankToNull(v.notes),
    };
  }
}

function isNotFound(error: unknown): boolean {
  return (
    typeof error === 'object' && error !== null && (error as { status?: unknown }).status === 404
  );
}
