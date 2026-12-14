import { DatePipe, NgTemplateOutlet } from '@angular/common';
import { Component, computed, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import { NonNullableFormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Observable, firstValueFrom, map } from 'rxjs';
import { DuplicateCandidate, blankToNull, duplicateCandidates, isUuid } from '../../core/api/crm';
import {
  CUSTOMER_SOURCES,
  CUSTOMER_TYPES,
  CustomerFields,
  CustomerResponse,
  CustomerType,
  CustomersApi,
  isCustomerSource,
  isCustomerType,
} from '../../core/api/customers-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { countryName, countryOptions } from '../../core/i18n/countries';
import { LanguageService, SUPPORTED_LANGUAGES } from '../../core/i18n/language.service';
import { DATE_TIME_FORMAT } from '../../core/i18n/locale-data';
import { TeamDirectory } from '../../core/team/team-directory.service';
import { ConfirmDialog } from '../../core/ui/confirm-dialog';
import { DuplicateDialog } from '../../core/ui/duplicate-dialog';
import { phoneValidator } from '../../core/forms/phone';
import { FieldError } from '../../core/ui/field-error';
import { OwnerName } from '../../core/ui/owner-name';
import { NoticeBanner, Notice } from '../../core/ui/notice';
import {
  CRM_WRITE,
  CrmMessage,
  crmError,
  enumKey,
  errorNotice,
  notBlank,
  serverFormError,
  successNotice,
} from '../crm-shared';
import { DocumentsSpace } from '../documents/documents-space';
import { LeavesWithUploads, proceedIfMayLeave } from '../documents/leave-guard';
import { CustomerContacts } from './customer-contacts';
import { CustomerRequests } from './customer-requests';
import { CustomerTravelers } from './customer-travelers';

/** Limites alignees sur CreateCustomerRequest et UpdateCustomerRequest. */
export const CUSTOMER_LIMITS = {
  name: 200,
  ifNumber: 20,
  rc: 50,
  email: 254,
  phone: 30,
  addressLine: 300,
  city: 100,
  sector: 100,
  notes: 2000,
} as const;

/** ICE : exactement 15 chiffres (CustomerRequests.ICE_PATTERN). */
export const ICE_PATTERN = /^\d{15}$/;

const DEFAULT_COUNTRY = 'MA';
const DEFAULT_LOCALE = 'fr';

type DetailState = 'loading' | 'ready' | 'not-found' | 'error';
type Tab = 'info' | 'contacts' | 'travelers' | 'requests' | 'documents';

/** Valeur du parametre d'URL `tab` qui ouvre l'onglet Documents (le dossier ouvert est le parametre `folder`). */
const DOCUMENTS_TAB = 'documents';

/**
 * Fiche client (`/customers/:id`) et creation (`/customers/new`) : onglets Informations,
 * Contacts (entreprises), Voyageurs, Demandes et Documents (`?tab=documents`, espace de fichiers du
 * client, charge a la demande) ; alerte de doublon probable, conflit de version sans
 * perte de saisie, archivage et restauration. Les boutons d'ecriture sont masques sans
 * crm.write (confort : le serveur controle chaque appel).
 */
@Component({
  selector: 'app-customer-detail',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    NgTemplateOutlet,
    TranslatePipe,
    DatePipe,
    ConfirmDialog,
    DuplicateDialog,
    FieldError,
    OwnerName,
    NoticeBanner,
    CustomerContacts,
    CustomerTravelers,
    CustomerRequests,
    DocumentsSpace,
  ],
  templateUrl: './customer-detail.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss'],
})
export class CustomerDetail implements LeavesWithUploads {
  /** L'espace de documents, tant que l'onglet Documents est affiche. */
  private readonly documents = viewChild(DocumentsSpace);

  private readonly api = inject(CustomersApi);
  private readonly currentUser = inject(CurrentUserService);
  private readonly language = inject(LanguageService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly fb = inject(NonNullableFormBuilder);
  protected readonly team = inject(TeamDirectory);

  protected readonly types = CUSTOMER_TYPES;
  protected readonly sources = CUSTOMER_SOURCES;
  protected readonly locales = SUPPORTED_LANGUAGES;
  protected readonly dateFormat = DATE_TIME_FORMAT;
  protected readonly lang = computed(() => this.language.current().code);
  protected readonly countries = computed(() => countryOptions(this.lang()));

  protected readonly state = signal<DetailState>('loading');
  protected readonly customer = signal<CustomerResponse | null>(null);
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

  protected readonly canWrite = computed(() => this.currentUser.has(CRM_WRITE));
  protected readonly isCompany = computed(() => this.customer()?.type === 'COMPANY');
  /** L'onglet Contacts n'existe que pour une entreprise. */
  protected readonly activeTab = computed<Tab>(() =>
    this.tab() === 'contacts' && !this.isCompany() ? 'info' : this.tab(),
  );

  protected readonly form = this.fb.group({
    type: this.fb.control<CustomerType>('INDIVIDUAL'),
    name: ['', [Validators.required, notBlank, Validators.maxLength(CUSTOMER_LIMITS.name)]],
    ice: ['', Validators.pattern(ICE_PATTERN)],
    ifNumber: ['', Validators.maxLength(CUSTOMER_LIMITS.ifNumber)],
    rc: ['', Validators.maxLength(CUSTOMER_LIMITS.rc)],
    email: ['', [Validators.email, Validators.maxLength(CUSTOMER_LIMITS.email)]],
    phone: ['', [Validators.maxLength(CUSTOMER_LIMITS.phone), phoneValidator()]],
    addressLine: ['', Validators.maxLength(CUSTOMER_LIMITS.addressLine)],
    city: ['', Validators.maxLength(CUSTOMER_LIMITS.city)],
    country: [DEFAULT_COUNTRY],
    preferredLocale: [DEFAULT_LOCALE],
    sector: ['', Validators.maxLength(CUSTOMER_LIMITS.sector)],
    source: [''],
    ownerUserId: [''],
    notes: ['', Validators.maxLength(CUSTOMER_LIMITS.notes)],
  });

  private readonly formValue = toSignal(
    this.form.valueChanges.pipe(map(() => this.form.getRawValue())),
    { initialValue: this.form.getRawValue() },
  );
  protected readonly formIsCompany = computed(() => this.formValue().type === 'COMPANY');
  /** Un particulier n'a ni ICE, ni IF, ni RC : la saisie de ces champs sera effacee. */
  protected readonly legalIdsCleared = computed(() => {
    const v = this.formValue();
    return v.type === 'INDIVIDUAL' && [v.ice, v.ifNumber, v.rc].some((x) => x.trim() !== '');
  });
  /** Responsable actuel absent de l'annuaire (utilisateur desactive) : garde une option. */
  protected readonly unknownOwner = computed(() => {
    const owner = this.formValue().ownerUserId;
    return owner !== '' && this.team.state() === 'ready' && !this.team.has(owner);
  });

  constructor() {
    const type = this.form.controls.type;
    this.toggleLegalIds(type.value);
    type.valueChanges.pipe(takeUntilDestroyed()).subscribe((value) => this.toggleLegalIds(value));
    void this.team.load();
    this.route.paramMap
      .pipe(
        map((params) => params.get('id')),
        takeUntilDestroyed(),
      )
      .subscribe((id) => void this.open(id));
  }

  protected typeKey(type: string | null | undefined): string {
    return enumKey('crm.customerType', CUSTOMER_TYPES, type);
  }

  protected sourceKey(source: string | null | undefined): string {
    return enumKey('crm.source', CUSTOMER_SOURCES, source);
  }

  protected countryLabel(code: string | null): string | null {
    return countryName(code, this.lang());
  }

  protected localeLabel(code: string | null): string | null {
    return SUPPORTED_LANGUAGES.find((l) => l.code === code)?.label ?? null;
  }

  /**
   * Change d'onglet. L'onglet Documents est dans l'URL (`?tab=documents`) pour survivre a un rechargement ;
   * en le quittant, `tab` et `folder` sont retires. Les autres onglets n'ont pas d'adresse.
   */
  protected select(tab: Tab): void {
    if (this.tab() === 'documents' && tab !== 'documents') {
      // Un envoi en cours : confirmation avant de quitter l'onglet (les envois sont alors annules)
      proceedIfMayLeave(this.documents(), () => this.switchTab(tab));
      return;
    }
    this.switchTab(tab);
  }

  /** Garde de sortie de la route : quitter la fiche avec un envoi en cours demande confirmation. */
  confirmLeave(): boolean | Promise<boolean> {
    return this.documents()?.confirmLeave() ?? true;
  }

  private switchTab(tab: Tab): void {
    const previous = this.tab();
    this.tab.set(tab);
    if (tab === 'documents' || previous === 'documents') {
      void this.router.navigate([], {
        relativeTo: this.route,
        queryParams: { tab: tab === 'documents' ? DOCUMENTS_TAB : null, folder: null },
        queryParamsHandling: 'merge',
        replaceUrl: true,
      });
    }
  }

  // --- Chargement --------------------------------------------------------------------------

  protected retry(): void {
    void this.open(this.route.snapshot.paramMap.get('id'));
  }

  private async open(id: string | null): Promise<void> {
    this.editing.set(false);
    this.tab.set(
      id !== null && this.route.snapshot.queryParamMap.get('tab') === DOCUMENTS_TAB
        ? 'documents'
        : 'info',
    );
    this.notice.set(null);
    this.formError.set(null);
    this.duplicates.set(null);
    if (id === null) {
      await this.currentUser.load();
      this.creating.set(true);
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
      this.customer.set(await firstValueFrom(this.api.get(id)));
      this.state.set('ready');
    } catch (error) {
      this.state.set(isNotFound(error) ? 'not-found' : 'error');
    }
  }

  // --- Modification et creation ------------------------------------------------------------

  protected startEdit(): void {
    const customer = this.customer();
    if (!customer) {
      return;
    }
    this.fillForm(customer);
    this.editVersion = customer.version;
    this.formError.set(null);
    this.notice.set(null);
    this.tab.set('info');
    this.editing.set(true);
  }

  protected cancelEdit(): void {
    if (this.creating()) {
      void this.router.navigateByUrl('/customers');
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
    const current = this.customer();
    if (this.creating() || !current) {
      void this.save(
        (confirmDuplicate) => this.api.create({ ...fields, confirmDuplicate }),
        (created) => void this.router.navigate(['/customers', created.id], { replaceUrl: true }),
      );
      return;
    }
    const version = this.editVersion;
    void this.save(
      (confirmDuplicate) => this.api.update(current.id, { ...fields, version, confirmDuplicate }),
      (saved) => {
        this.customer.set(saved);
        this.editing.set(false);
        this.notice.set(successNotice('crm.customers.detail.saved'));
      },
    );
  }

  /** Un 409 possible-duplicate ouvre la fenetre ; la saisie reste dans le formulaire. */
  private async save(
    call: (confirmDuplicate: boolean) => Observable<CustomerResponse>,
    done: (saved: CustomerResponse) => void,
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
    const current = this.customer();
    if (!current) {
      return;
    }
    this.busy.set(true);
    try {
      const fresh = await firstValueFrom(this.api.get(current.id));
      this.customer.set(fresh);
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
    void this.changeArchived((id) => this.api.archive(id), 'crm.customers.detail.archivedDone');
  }

  protected restore(): void {
    void this.changeArchived((id) => this.api.restore(id), 'crm.customers.detail.restoredDone');
  }

  private async changeArchived(
    call: (id: string) => Observable<CustomerResponse>,
    doneKey: string,
  ): Promise<void> {
    const current = this.customer();
    if (!current) {
      return;
    }
    this.busy.set(true);
    try {
      this.customer.set(await firstValueFrom(call(current.id)));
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

  /** Fiche mise a jour par l'onglet Contacts (contacts et version relus). */
  protected contactsChanged(fresh: CustomerResponse): void {
    this.customer.set(fresh);
  }

  // --- Formulaire ---------------------------------------------------------------------------

  private fillForm(customer: CustomerResponse | null): void {
    const c = customer;
    this.form.reset({
      type: isCustomerType(c?.type) ? c.type : 'INDIVIDUAL',
      name: c?.name ?? '',
      ice: c?.ice ?? '',
      ifNumber: c?.ifNumber ?? '',
      rc: c?.rc ?? '',
      email: c?.email ?? '',
      phone: c?.phone ?? '',
      addressLine: c?.addressLine ?? '',
      city: c?.city ?? '',
      country: c ? (c.country ?? '') : DEFAULT_COUNTRY,
      preferredLocale: c ? (c.preferredLocale ?? '') : DEFAULT_LOCALE,
      sector: c?.sector ?? '',
      source: isCustomerSource(c?.source) ? c.source : '',
      // A la creation, l'utilisateur courant est le responsable par defaut.
      ownerUserId: c ? (c.ownerUserId ?? '') : (this.currentUser.profile()?.id ?? ''),
      notes: c?.notes ?? '',
    });
  }

  /** Corps envoye : ICE, IF et RC seulement pour une entreprise ; champs vides -> null. */
  private fields(): CustomerFields {
    const v = this.form.getRawValue();
    const company = v.type === 'COMPANY';
    return {
      type: v.type,
      name: v.name.trim(),
      ice: company ? blankToNull(v.ice) : null,
      ifNumber: company ? blankToNull(v.ifNumber) : null,
      rc: company ? blankToNull(v.rc) : null,
      email: blankToNull(v.email),
      phone: blankToNull(v.phone),
      addressLine: blankToNull(v.addressLine),
      city: blankToNull(v.city),
      country: blankToNull(v.country),
      preferredLocale: blankToNull(v.preferredLocale),
      sector: blankToNull(v.sector),
      source: isCustomerSource(v.source) ? v.source : null,
      ownerUserId: isUuid(v.ownerUserId) ? v.ownerUserId : null,
      notes: blankToNull(v.notes),
    };
  }

  /** Les champs ICE, IF et RC ne sont saisis (et valides) que pour une entreprise. */
  private toggleLegalIds(type: CustomerType): void {
    const { ice, ifNumber, rc } = this.form.controls;
    for (const control of [ice, ifNumber, rc]) {
      if (type === 'COMPANY') {
        control.enable({ emitEvent: false });
      } else {
        control.disable({ emitEvent: false });
      }
    }
  }
}

function isNotFound(error: unknown): boolean {
  return (
    typeof error === 'object' && error !== null && (error as { status?: unknown }).status === 404
  );
}
