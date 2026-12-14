import { DatePipe, NgTemplateOutlet } from '@angular/common';
import { Component, computed, inject, signal, viewChild } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
  AbstractControl,
  NonNullableFormBuilder,
  ReactiveFormsModule,
  ValidationErrors,
  ValidatorFn,
  Validators,
} from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Observable, combineLatest, distinctUntilChanged, firstValueFrom, map } from 'rxjs';
import { DuplicateCandidate, blankToNull, duplicateCandidates, isUuid } from '../../core/api/crm';
import { CustomersApi } from '../../core/api/customers-api';
import {
  GENDERS,
  TravelerCustomer,
  TravelerFields,
  TravelerResponse,
  TravelersApi,
  isGender,
} from '../../core/api/travelers-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { countryName, countryOptions } from '../../core/i18n/countries';
import { LanguageService } from '../../core/i18n/language.service';
import { DATE_TIME_FORMAT } from '../../core/i18n/locale-data';
import { ConfirmDialog } from '../../core/ui/confirm-dialog';
import { DuplicateDialog } from '../../core/ui/duplicate-dialog';
import { phoneValidator } from '../../core/forms/phone';
import { FieldError } from '../../core/ui/field-error';
import { Notice, NoticeBanner } from '../../core/ui/notice';
import {
  CRM_WRITE,
  CrmMessage,
  IDENTITY_READ,
  crmError,
  enumKey,
  errorNotice,
  notBlank,
  serverFormError,
  successNotice,
} from '../crm-shared';
import { DocumentsSpace } from '../documents/documents-space';
import { LeavesWithUploads, proceedIfMayLeave } from '../documents/leave-guard';
import { TravelerCustomers } from './traveler-customers';

/** Limites alignees sur CreateTravelerRequest et UpdateTravelerRequest. */
export const TRAVELER_LIMITS = {
  name: 100,
  birthPlace: 100,
  email: 254,
  phone: 30,
  dietary: 200,
  emergencyContactName: 200,
  notes: 2000,
} as const;

/** La date de naissance doit etre posterieure au 01/01/1900 (TravelerRequests.MIN_BIRTH_DATE). */
export const MIN_BIRTH_DATE = '1900-01-02';

/** Erreurs du serveur portees par une regle (@AssertTrue) : champ du formulaire concerne. */
const TRAVELER_FIELDS = { birthDateAfterMinimum: 'birthDate' } as const;

/** Date du jour (fuseau du navigateur), au format AAAA-MM-JJ. */
export function todayIso(): string {
  const now = new Date();
  const pad = (n: number) => String(n).padStart(2, '0');
  return `${now.getFullYear()}-${pad(now.getMonth() + 1)}-${pad(now.getDate())}`;
}

/** Date de naissance AAAA-MM-JJ, ni future, ni anterieure au 02/01/1900. */
export const birthDateValidator: ValidatorFn = (
  control: AbstractControl,
): ValidationErrors | null => {
  const value = control.value as string;
  if (!value) {
    return null;
  }
  const valid = /^\d{4}-\d{2}-\d{2}$/.test(value) && value >= MIN_BIRTH_DATE && value <= todayIso();
  return valid ? null : { birthDate: true };
};

/**
 * Prenom et nom proposes a partir du nom d'un client particulier : coupe au premier espace
 * (nom, puis prenom). A verifier par l'utilisateur.
 */
export function splitCustomerName(name: string): { lastName: string; firstName: string } {
  const trimmed = name.trim();
  const space = trimmed.indexOf(' ');
  return space < 0
    ? { lastName: trimmed, firstName: '' }
    : { lastName: trimmed.slice(0, space), firstName: trimmed.slice(space + 1).trim() };
}

type DetailState = 'loading' | 'ready' | 'not-found' | 'error';
type Tab = 'info' | 'documents';

/** Valeur du parametre d'URL `tab` qui ouvre l'onglet Documents (le dossier ouvert est le parametre `folder`). */
const DOCUMENTS_TAB = 'documents';

/**
 * Fiche voyageur (`/travelers/:id`) et creation (`/travelers/new`, prerempli par
 * `?customerId=` depuis un client). Onglets Informations et Documents (`?tab=documents`, espace de
 * fichiers du voyageur, charge a la demande). Champs arabes en RTL quelle que soit la langue. Date et
 * lieu de naissance : affiches et modifiables avec identity.read ; sinon « Masque » ou « — », champs
 * desactives et jamais envoyes.
 */
@Component({
  selector: 'app-traveler-detail',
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
    TravelerCustomers,
    DocumentsSpace,
  ],
  templateUrl: './traveler-detail.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss'],
})
export class TravelerDetail implements LeavesWithUploads {
  /** L'espace de documents, tant que l'onglet Documents est affiche. */
  private readonly documents = viewChild(DocumentsSpace);

  private readonly api = inject(TravelersApi);
  private readonly customersApi = inject(CustomersApi);
  private readonly currentUser = inject(CurrentUserService);
  private readonly language = inject(LanguageService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly fb = inject(NonNullableFormBuilder);

  protected readonly genders = GENDERS;
  protected readonly dateFormat = DATE_TIME_FORMAT;
  protected readonly minBirthDate = MIN_BIRTH_DATE;
  protected readonly today = todayIso();
  protected readonly lang = computed(() => this.language.current().code);
  protected readonly countries = computed(() => countryOptions(this.lang()));

  protected readonly state = signal<DetailState>('loading');
  protected readonly traveler = signal<TravelerResponse | null>(null);
  protected readonly creating = signal(false);
  protected readonly editing = signal(false);
  protected readonly busy = signal(false);
  protected readonly formError = signal<CrmMessage | null>(null);
  protected readonly notice = signal<Notice | null>(null);
  protected readonly duplicates = signal<readonly DuplicateCandidate[] | null>(null);
  protected readonly confirmingArchive = signal(false);
  protected readonly tab = signal<Tab>('info');
  /** Creation depuis un client : client rattache automatiquement. */
  protected readonly fromCustomer = signal<TravelerCustomer | null>(null);
  /** Nom et prenom proposes d'apres le client : a verifier. */
  protected readonly prefilledNames = signal(false);
  private retryWithConfirmation: (() => Promise<void>) | null = null;
  private editVersion = 0;

  protected readonly canWrite = computed(() => this.currentUser.has(CRM_WRITE));
  protected readonly canReadIdentity = computed(() => this.currentUser.has(IDENTITY_READ));

  protected readonly form = this.fb.group({
    lastName: ['', [Validators.required, notBlank, Validators.maxLength(TRAVELER_LIMITS.name)]],
    firstName: ['', [Validators.required, notBlank, Validators.maxLength(TRAVELER_LIMITS.name)]],
    lastNameAr: ['', Validators.maxLength(TRAVELER_LIMITS.name)],
    firstNameAr: ['', Validators.maxLength(TRAVELER_LIMITS.name)],
    gender: [''],
    birthDate: ['', birthDateValidator],
    birthPlace: ['', Validators.maxLength(TRAVELER_LIMITS.birthPlace)],
    nationality: [''],
    email: ['', [Validators.email, Validators.maxLength(TRAVELER_LIMITS.email)]],
    phone: ['', [Validators.maxLength(TRAVELER_LIMITS.phone), phoneValidator()]],
    dietary: ['', Validators.maxLength(TRAVELER_LIMITS.dietary)],
    emergencyContactName: ['', Validators.maxLength(TRAVELER_LIMITS.emergencyContactName)],
    emergencyContactPhone: ['', [Validators.maxLength(TRAVELER_LIMITS.phone), phoneValidator()]],
    notes: ['', Validators.maxLength(TRAVELER_LIMITS.notes)],
  });

  /** Les creations n'ont qu'un formulaire : l'onglet Documents n'existe que pour une fiche enregistree. */
  protected readonly activeTab = computed<Tab>(() => (this.creating() ? 'info' : this.tab()));

  constructor() {
    combineLatest([this.route.paramMap, this.route.queryParamMap])
      .pipe(
        map(([params, query]) => ({ id: params.get('id'), customerId: query.get('customerId') })),
        // Les parametres `tab` et `folder` changent a chaque navigation dans les documents : la fiche ne se recharge pas
        distinctUntilChanged((a, b) => a.id === b.id && a.customerId === b.customerId),
        takeUntilDestroyed(),
      )
      .subscribe(({ id, customerId }) => void this.open(id, customerId));
  }

  /**
   * Change d'onglet. L'onglet Documents est dans l'URL (`?tab=documents`) pour survivre a un rechargement ;
   * en le quittant, `tab` et `folder` sont retires.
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

  protected genderKey(gender: string | null | undefined): string {
    return enumKey('crm.gender', GENDERS, gender);
  }

  protected countryLabel(code: string | null): string | null {
    return countryName(code, this.lang());
  }

  // --- Chargement --------------------------------------------------------------------------

  protected retry(): void {
    const snapshot = this.route.snapshot;
    void this.open(snapshot.paramMap.get('id'), snapshot.queryParamMap.get('customerId'));
  }

  private async open(id: string | null, customerId: string | null): Promise<void> {
    this.editing.set(false);
    this.notice.set(null);
    this.formError.set(null);
    this.duplicates.set(null);
    this.fromCustomer.set(null);
    this.prefilledNames.set(false);
    if (id === null) {
      this.tab.set('info');
      await this.openCreate(customerId);
      return;
    }
    this.tab.set(
      this.route.snapshot.queryParamMap.get('tab') === DOCUMENTS_TAB ? 'documents' : 'info',
    );
    this.creating.set(false);
    if (!isUuid(id)) {
      this.state.set('not-found');
      return;
    }
    this.state.set('loading');
    try {
      this.traveler.set(await firstValueFrom(this.api.get(id)));
      this.state.set('ready');
    } catch (error) {
      this.state.set((error as { status?: unknown }).status === 404 ? 'not-found' : 'error');
    }
  }

  /**
   * Creation, eventuellement depuis un client, rattache automatiquement. Seul un particulier
   * preremplit la fiche : nom coupe en nom et prenom (a verifier), e-mail et telephone repris.
   * Une entreprise ne preremplit rien : ses coordonnees ne sont pas celles du voyageur.
   */
  private async openCreate(customerId: string | null): Promise<void> {
    this.creating.set(true);
    this.state.set('loading');
    this.fillForm(null);
    if (isUuid(customerId)) {
      try {
        const customer = await firstValueFrom(this.customersApi.get(customerId));
        this.fromCustomer.set({
          id: customer.id,
          name: customer.name,
          type: customer.type,
          archived: customer.archived,
        });
        if (customer.type === 'INDIVIDUAL') {
          this.form.patchValue({
            ...splitCustomerName(customer.name),
            email: customer.email ?? '',
            phone: customer.phone ?? '',
          });
          this.prefilledNames.set(true);
        }
      } catch (error) {
        this.notice.set(errorNotice(error));
      }
    }
    this.editing.set(true);
    this.state.set('ready');
  }

  // --- Modification et creation ------------------------------------------------------------

  protected startEdit(): void {
    const traveler = this.traveler();
    if (!traveler) {
      return;
    }
    this.fillForm(traveler);
    this.editVersion = traveler.version;
    this.formError.set(null);
    this.notice.set(null);
    this.editing.set(true);
  }

  protected cancelEdit(): void {
    if (this.creating()) {
      const from = this.fromCustomer();
      void this.router.navigateByUrl(from ? `/customers/${from.id}` : '/travelers');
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
    const current = this.traveler();
    if (this.creating() || !current) {
      const from = this.fromCustomer();
      const customerIds = from ? [from.id] : undefined;
      void this.save(
        (confirmDuplicate) => this.api.create({ ...fields, customerIds, confirmDuplicate }),
        (created) => void this.router.navigate(['/travelers', created.id], { replaceUrl: true }),
      );
      return;
    }
    const version = this.editVersion;
    void this.save(
      (confirmDuplicate) => this.api.update(current.id, { ...fields, version, confirmDuplicate }),
      (saved) => {
        this.traveler.set(saved);
        this.editing.set(false);
        this.notice.set(successNotice('crm.travelers.detail.saved'));
      },
    );
  }

  private async save(
    call: (confirmDuplicate: boolean) => Observable<TravelerResponse>,
    done: (saved: TravelerResponse) => void,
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
        this.formError.set(serverFormError(this.form, error, TRAVELER_FIELDS));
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

  protected async reloadAfterConflict(): Promise<void> {
    const current = this.traveler();
    if (!current) {
      return;
    }
    this.busy.set(true);
    try {
      const fresh = await firstValueFrom(this.api.get(current.id));
      this.traveler.set(fresh);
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
    void this.changeArchived((id) => this.api.archive(id), 'crm.travelers.detail.archivedDone');
  }

  protected restore(): void {
    void this.changeArchived((id) => this.api.restore(id), 'crm.travelers.detail.restoredDone');
  }

  private async changeArchived(
    call: (id: string) => Observable<TravelerResponse>,
    doneKey: string,
  ): Promise<void> {
    const current = this.traveler();
    if (!current) {
      return;
    }
    this.busy.set(true);
    try {
      this.traveler.set(await firstValueFrom(call(current.id)));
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

  /** Clients rattaches modifies par la section « Clients rattaches ». */
  protected customersChanged(fresh: TravelerResponse): void {
    this.traveler.set(fresh);
  }

  // --- Formulaire ---------------------------------------------------------------------------

  private fillForm(traveler: TravelerResponse | null): void {
    const t = traveler;
    this.form.reset({
      lastName: t?.lastName ?? '',
      firstName: t?.firstName ?? '',
      lastNameAr: t?.lastNameAr ?? '',
      firstNameAr: t?.firstNameAr ?? '',
      gender: isGender(t?.gender) ? t.gender : '',
      birthDate: t?.birthDate ?? '',
      birthPlace: t?.birthPlace ?? '',
      nationality: t?.nationality ?? '',
      email: t?.email ?? '',
      phone: t?.phone ?? '',
      dietary: t?.dietary ?? '',
      emergencyContactName: t?.emergencyContactName ?? '',
      emergencyContactPhone: t?.emergencyContactPhone ?? '',
      notes: t?.notes ?? '',
    });
  }

  /**
   * Corps envoye. Sans identity.read, la date et le lieu de naissance ne sont jamais envoyes : le
   * serveur refuserait une valeur (403) et une cle absente laisse les valeurs enregistrees.
   */
  private fields(): TravelerFields {
    const v = this.form.getRawValue();
    const fields: TravelerFields = {
      lastName: v.lastName.trim(),
      firstName: v.firstName.trim(),
      lastNameAr: blankToNull(v.lastNameAr),
      firstNameAr: blankToNull(v.firstNameAr),
      gender: isGender(v.gender) ? v.gender : null,
      nationality: blankToNull(v.nationality),
      email: blankToNull(v.email),
      phone: blankToNull(v.phone),
      dietary: blankToNull(v.dietary),
      emergencyContactName: blankToNull(v.emergencyContactName),
      emergencyContactPhone: blankToNull(v.emergencyContactPhone),
      notes: blankToNull(v.notes),
    };
    if (!this.currentUser.has(IDENTITY_READ)) {
      return fields;
    }
    return {
      ...fields,
      birthDate: blankToNull(v.birthDate),
      birthPlace: blankToNull(v.birthPlace),
    };
  }
}
