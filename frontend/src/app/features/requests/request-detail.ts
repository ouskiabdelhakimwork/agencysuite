import { DatePipe, NgTemplateOutlet } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed, toSignal } from '@angular/core/rxjs-interop';
import {
  AbstractControl,
  NonNullableFormBuilder,
  ReactiveFormsModule,
  ValidationErrors,
  ValidatorFn,
  Validators,
} from '@angular/forms';
import { ActivatedRoute, Router, RouterLink } from '@angular/router';
import { TranslatePipe, TranslateService } from '@ngx-translate/core';
import { firstValueFrom, map } from 'rxjs';
import { blankToNull, isUuid } from '../../core/api/crm';
import { CUSTOMER_SOURCES, CustomersApi, isCustomerSource } from '../../core/api/customers-api';
import { amountRejection } from '../../core/api/rates-api';
import { allowedTargets } from '../../core/api/request-transitions';
import {
  REQUEST_CHANNELS,
  REQUEST_LIMITS,
  RequestChannel,
  RequestCustomer,
  RequestFields,
  RequestResponse,
  RequestStatus,
  RequestsApi,
  isRequestChannel,
} from '../../core/api/requests-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { problemCode } from '../../core/http/problem';
import { SERVER_ERROR } from '../../core/http/server-errors';
import { DEFAULT_CURRENCY, currencyOptionsWith } from '../../core/i18n/currencies';
import { LanguageService } from '../../core/i18n/language.service';
import { DATE_TIME_FORMAT } from '../../core/i18n/locale-data';
import {
  AMOUNT_ERRORS,
  AMOUNT_NO_DECIMALS,
  Money,
  amountValidator,
  currencyDigits,
  formatMoney,
  parseAmount,
} from '../../core/money/money';
import { TeamDirectory } from '../../core/team/team-directory.service';
import { ConfirmDialog } from '../../core/ui/confirm-dialog';
import { FieldError } from '../../core/ui/field-error';
import { Notice, NoticeBanner } from '../../core/ui/notice';
import { OwnerName } from '../../core/ui/owner-name';
import {
  CRM_WRITE,
  CrmMessage,
  crmError,
  enumKey,
  serverFormError,
  successNotice,
} from '../crm-shared';
import { CustomerPicker } from './customer-picker';
import { LostChoice, LostReasonDialog } from './lost-reason-dialog';
import {
  channelKey,
  lostReasonKey,
  moveKey,
  needDates,
  relativeAge,
  statusChangeError,
  statusKey,
} from './requests-shared';

type DetailState = 'loading' | 'ready' | 'not-found' | 'error';

/** Chemins du corps (CreateRequestRequest, UpdateRequestRequest) -> controles du formulaire. */
const REQUEST_FIELDS = {
  atLeastOnePerson: 'adults',
  returnAfterDeparture: 'returnDate',
  'budget.amount': 'budgetAmount',
  'budget.currency': 'budgetCurrency',
} as const;

const DATE_ERRORS = { returnBeforeDeparture: 'crm.requests.errors.returnBeforeDeparture' } as const;
const PEOPLE_ERRORS = {
  noPerson: 'crm.requests.errors.noPerson',
  people: 'crm.requests.errors.people',
} as const;
const BUDGET_ERRORS = {
  amountMalformed: 'crm.requests.errors.amountMalformed',
  amountTooLarge: 'crm.requests.errors.amountTooLarge',
  amountDecimals: 'crm.requests.errors.amountDecimals',
  amountNotPositive: 'crm.requests.errors.amountNotPositive',
  amountNoDecimals: 'crm.requests.errors.amountNoDecimals',
} as const;

/** Nombre entier de 0 a 999 (@Min(0) @Max(999)) ; vide : Validators.required. */
function peopleCount(control: AbstractControl): ValidationErrors | null {
  const value = control.value as number | null;
  return value === null ||
    (Number.isInteger(value) && value >= 0 && value <= REQUEST_LIMITS.maxPeople)
    ? null
    : { people: true };
}

/** Au moins une personne (@AssertTrue isAtLeastOnePerson), porte par le champ adultes. */
function atLeastOnePerson(control: AbstractControl): ValidationErrors | null {
  const adults = control.value as number | null;
  const children = control.parent?.get('children')?.value as number | null | undefined;
  return typeof adults === 'number' && typeof children === 'number' && adults + children < 1
    ? { noPerson: true }
    : null;
}

/** Retour le jour du depart ou apres (@AssertTrue isReturnAfterDeparture). */
function returnAfterDeparture(control: AbstractControl): ValidationErrors | null {
  const departure = control.parent?.get('departureDate')?.value as string | undefined;
  const value = control.value as string;
  return departure && value && value < departure ? { returnBeforeDeparture: true } : null;
}

/**
 * Fiche demande (`/requests/:id`) et creation (`/requests/new?customerId=`) : client (recherche
 * dans les clients actifs ou creation rapide), canal, source, responsable (utilisateur courant
 * par defaut, obligatoire en modification), besoin (destination, dates, personnes, budget exact,
 * description). En-tete : statut, anciennete et boutons des seules transitions autorisees (raison
 * de perte, confirmation du gain, reouverture). Conflit de version : saisie gardee, « Recharger ».
 * Boutons d'ecriture masques sans crm.write (le serveur controle chaque appel).
 */
@Component({
  selector: 'app-request-detail',
  imports: [
    ReactiveFormsModule,
    RouterLink,
    NgTemplateOutlet,
    TranslatePipe,
    DatePipe,
    ConfirmDialog,
    FieldError,
    NoticeBanner,
    OwnerName,
    CustomerPicker,
    LostReasonDialog,
  ],
  templateUrl: './request-detail.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss', './request-status.scss'],
})
export class RequestDetail {
  private readonly api = inject(RequestsApi);
  private readonly customers = inject(CustomersApi);
  private readonly currentUser = inject(CurrentUserService);
  private readonly language = inject(LanguageService);
  private readonly translate = inject(TranslateService);
  private readonly route = inject(ActivatedRoute);
  private readonly router = inject(Router);
  private readonly fb = inject(NonNullableFormBuilder);
  protected readonly team = inject(TeamDirectory);

  protected readonly channels = REQUEST_CHANNELS;
  protected readonly sources = CUSTOMER_SOURCES;
  protected readonly dateFormat = DATE_TIME_FORMAT;
  protected readonly dateErrors = DATE_ERRORS;
  protected readonly peopleErrors = PEOPLE_ERRORS;
  protected readonly budgetErrors = BUDGET_ERRORS;
  protected readonly statusKey = statusKey;
  protected readonly channelKey = channelKey;
  protected readonly lostReasonKey = lostReasonKey;
  protected readonly moveKey = moveKey;
  protected readonly lang = computed(() => this.language.current().code);

  protected readonly state = signal<DetailState>('loading');
  protected readonly request = signal<RequestResponse | null>(null);
  protected readonly creating = signal(false);
  protected readonly editing = signal(false);
  protected readonly busy = signal(false);
  protected readonly formError = signal<CrmMessage | null>(null);
  protected readonly statusError = signal<CrmMessage | null>(null);
  protected readonly notice = signal<Notice | null>(null);
  /** Client choisi dans le formulaire. */
  protected readonly customer = signal<RequestCustomer | null>(null);
  protected readonly losing = signal(false);
  /** Erreur de validation du dernier envoi de la perte, affichee dans sa fenetre. */
  protected readonly lostError = signal<unknown>(null);
  protected readonly confirmingWon = signal(false);
  /** Version de la fiche au debut de la modification (verrouillage optimiste). */
  private editVersion = 0;

  protected readonly canWrite = computed(() => this.currentUser.has(CRM_WRITE));
  protected readonly targets = computed(() => {
    const r = this.request();
    return r ? allowedTargets(r.status) : [];
  });

  /** Responsable obligatoire en modification ; a la creation, vide = utilisateur courant. */
  private readonly ownerRequired: ValidatorFn = (control) =>
    !this.creating() && !isUuid(control.value) ? { required: true } : null;

  /** Devise du budget : le nombre de decimales autorisees du montant en depend. */
  private readonly budgetCurrencyControl = this.fb.control(DEFAULT_CURRENCY, Validators.required);

  protected readonly form = this.fb.group({
    customerId: ['', Validators.required],
    channel: this.fb.control<RequestChannel | ''>('', Validators.required),
    source: [''],
    ownerUserId: ['', this.ownerRequired],
    destination: ['', Validators.maxLength(REQUEST_LIMITS.destination)],
    departureDate: [''],
    returnDate: ['', returnAfterDeparture],
    datesNote: ['', Validators.maxLength(REQUEST_LIMITS.datesNote)],
    adults: this.fb.control<number | null>(1, [Validators.required, peopleCount, atLeastOnePerson]),
    children: this.fb.control<number | null>(0, [Validators.required, peopleCount]),
    budgetAmount: ['', amountValidator(() => this.budgetCurrencyControl.value)],
    budgetCurrency: this.budgetCurrencyControl,
    description: ['', Validators.maxLength(REQUEST_LIMITS.description)],
  });

  protected readonly formValue = toSignal(
    this.form.valueChanges.pipe(map(() => this.form.getRawValue())),
    { initialValue: this.form.getRawValue() },
  );
  protected readonly currencies = computed(() =>
    currencyOptionsWith(this.lang(), this.formValue().budgetCurrency),
  );
  /** Responsable actuel absent de l'annuaire (utilisateur desactive) : garde une option. */
  protected readonly unknownOwner = computed(() => {
    const owner = this.formValue().ownerUserId;
    return owner !== '' && this.team.state() === 'ready' && !this.team.has(owner);
  });

  constructor() {
    const { departureDate, returnDate, adults, children, budgetAmount, budgetCurrency } =
      this.form.controls;
    // Les controles croises sont refaits quand l'autre champ change.
    departureDate.valueChanges
      .pipe(takeUntilDestroyed())
      .subscribe(() => returnDate.updateValueAndValidity());
    children.valueChanges
      .pipe(takeUntilDestroyed())
      .subscribe(() => adults.updateValueAndValidity());
    budgetCurrency.valueChanges
      .pipe(takeUntilDestroyed())
      .subscribe(() => budgetAmount.updateValueAndValidity());
    void this.team.load();
    this.route.paramMap
      .pipe(
        map((params) => params.get('id')),
        takeUntilDestroyed(),
      )
      .subscribe((id) => void this.open(id));
  }

  protected sourceKey(source: string | null | undefined): string {
    return enumKey('crm.source', CUSTOMER_SOURCES, source);
  }

  protected money(value: Money): string {
    return formatMoney(value, this.lang());
  }

  protected dates(r: RequestResponse): string | null {
    return needDates({ ...r, datesNote: null }, this.lang());
  }

  protected age(r: RequestResponse): string {
    return relativeAge(r.statusChangedAt, Date.now(), this.lang());
  }

  // --- Chargement --------------------------------------------------------------------------

  protected retry(): void {
    void this.open(this.route.snapshot.paramMap.get('id'));
  }

  private async open(id: string | null): Promise<void> {
    this.editing.set(false);
    this.notice.set(null);
    this.formError.set(null);
    this.statusError.set(null);
    if (id === null) {
      await this.currentUser.load();
      this.creating.set(true);
      this.request.set(null);
      this.fillForm(null);
      this.editing.set(true);
      this.state.set('ready');
      await this.preselectCustomer(this.route.snapshot.queryParamMap.get('customerId'));
      return;
    }
    this.creating.set(false);
    if (!isUuid(id)) {
      this.state.set('not-found');
      return;
    }
    this.state.set('loading');
    try {
      this.request.set(await firstValueFrom(this.api.get(id)));
      this.state.set('ready');
    } catch (error) {
      this.state.set(isNotFound(error) ? 'not-found' : 'error');
    }
  }

  /** `?customerId=` (onglet Demandes du client) : client choisi s'il existe et n'est pas archive. */
  private async preselectCustomer(customerId: string | null): Promise<void> {
    if (!isUuid(customerId)) {
      return;
    }
    try {
      const c = await firstValueFrom(this.customers.get(customerId));
      if (!c.archived && this.creating() && this.form.controls.customerId.value === '') {
        this.pickCustomer({ id: c.id, name: c.name, type: c.type });
      }
    } catch {
      // Client illisible : il reste a choisir.
    }
  }

  // --- Modification et creation ------------------------------------------------------------

  protected pickCustomer(customer: RequestCustomer): void {
    this.customer.set(customer);
    const control = this.form.controls.customerId;
    control.setValue(customer.id);
    control.markAsTouched();
  }

  protected startEdit(): void {
    const r = this.request();
    if (!r) {
      return;
    }
    this.fillForm(r);
    this.editVersion = r.version;
    this.formError.set(null);
    this.statusError.set(null);
    this.notice.set(null);
    this.editing.set(true);
  }

  protected cancelEdit(): void {
    if (this.creating()) {
      void this.router.navigateByUrl('/requests');
      return;
    }
    this.editing.set(false);
    this.formError.set(null);
  }

  protected async submit(): Promise<void> {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const fields = this.fields();
    const current = this.request();
    this.formError.set(null);
    this.busy.set(true);
    try {
      if (this.creating() || !current) {
        const created = await firstValueFrom(this.api.create(fields));
        void this.router.navigate(['/requests', created.id], { replaceUrl: true });
        return;
      }
      const saved = await firstValueFrom(
        this.api.update(current.id, { ...fields, version: this.editVersion }),
      );
      this.request.set(saved);
      this.editing.set(false);
      this.notice.set(successNotice('crm.requests.detail.saved'));
    } catch (error) {
      // La saisie reste dans le formulaire.
      this.formError.set(
        this.budgetRejected(error) ? null : serverFormError(this.form, error, REQUEST_FIELDS),
      );
    } finally {
      this.busy.set(false);
    }
  }

  /**
   * Budget refuse par le serveur (`reason` d'un 400 validation-failed, sans erreur de champ) :
   * meme message sous le champ que le controle du navigateur.
   */
  private budgetRejected(error: unknown): boolean {
    const reason = amountRejection(error);
    if (!reason) {
      return false;
    }
    const { budgetAmount, budgetCurrency } = this.form.controls;
    if (reason === 'UNKNOWN_CURRENCY') {
      budgetCurrency.setErrors({ [SERVER_ERROR]: 'INVALID_CURRENCY' });
      budgetCurrency.markAsTouched();
      return true;
    }
    const max = currencyDigits(budgetCurrency.value);
    const name = {
      MALFORMED_AMOUNT: AMOUNT_ERRORS.malformed,
      TOO_LARGE: AMOUNT_ERRORS.tooLarge,
      TOO_MANY_DECIMALS: max === 0 ? AMOUNT_NO_DECIMALS : AMOUNT_ERRORS.tooManyDecimals,
      NOT_POSITIVE: AMOUNT_ERRORS.notPositive,
    }[reason];
    budgetAmount.setErrors({ [name]: { max } });
    budgetAmount.markAsTouched();
    return true;
  }

  /** Conflit de version : la saisie est remplacee par la fiche a jour, seulement sur demande. */
  protected async reloadAfterConflict(): Promise<void> {
    const current = this.request();
    if (!current) {
      return;
    }
    this.busy.set(true);
    try {
      const fresh = await firstValueFrom(this.api.get(current.id));
      this.request.set(fresh);
      if (this.editing()) {
        this.fillForm(fresh);
        this.editVersion = fresh.version;
      }
      this.formError.set(null);
      this.statusError.set(null);
    } catch (error) {
      this.formError.set(crmError(error));
    } finally {
      this.busy.set(false);
    }
  }

  // --- Statut -------------------------------------------------------------------------------

  /** Perte : fenetre de raison ; gain : confirmation (etat final) ; sinon envoi direct. */
  protected ask(target: RequestStatus): void {
    this.notice.set(null);
    this.statusError.set(null);
    if (target === 'LOST') {
      this.lostError.set(null);
      this.losing.set(true);
    } else if (target === 'WON') {
      this.confirmingWon.set(true);
    } else {
      void this.changeStatus(target);
    }
  }

  protected cancelLost(): void {
    this.losing.set(false);
  }

  protected confirmLost(choice: LostChoice): void {
    void this.changeStatus('LOST', choice);
  }

  protected cancelWon(): void {
    this.confirmingWon.set(false);
  }

  protected confirmWon(): void {
    this.confirmingWon.set(false);
    void this.changeStatus('WON');
  }

  private async changeStatus(target: RequestStatus, choice?: LostChoice): Promise<void> {
    const current = this.request();
    if (!current) {
      return;
    }
    this.busy.set(true);
    try {
      const fresh = await firstValueFrom(
        this.api.changeStatus(current.id, {
          version: current.version,
          status: target,
          ...(choice ?? {}),
        }),
      );
      this.request.set(fresh);
      this.losing.set(false);
      this.notice.set(successNotice('crm.requests.detail.statusChanged'));
    } catch (error) {
      if (this.losing() && problemCode(error) === 'validation-failed') {
        // Raison refusee : la fenetre reste ouverte, erreur sous le champ.
        this.lostError.set(error);
        return;
      }
      this.losing.set(false);
      this.statusError.set(statusChangeError(error, this.translate));
    } finally {
      this.busy.set(false);
    }
  }

  protected dismissNotice(): void {
    this.notice.set(null);
  }

  // --- Formulaire ---------------------------------------------------------------------------

  private fillForm(r: RequestResponse | null): void {
    this.customer.set(r ? r.customer : null);
    this.form.reset({
      customerId: r?.customer.id ?? '',
      channel: isRequestChannel(r?.channel) ? r.channel : '',
      source: isCustomerSource(r?.source) ? r.source : '',
      // A la creation, l'utilisateur courant est le responsable par defaut.
      ownerUserId: r ? (r.ownerUserId ?? '') : (this.currentUser.profile()?.id ?? ''),
      destination: r?.destination ?? '',
      departureDate: r?.departureDate ?? '',
      returnDate: r?.returnDate ?? '',
      datesNote: r?.datesNote ?? '',
      adults: r ? r.adults : 1,
      children: r ? r.children : 0,
      budgetAmount: r?.budget?.amount ?? '',
      budgetCurrency: r?.budget?.currency ?? DEFAULT_CURRENCY,
      description: r?.description ?? '',
    });
  }

  /** Corps envoye : champs vides -> null ; budget en chaine (virgule -> point), jamais un nombre. */
  private fields(): RequestFields {
    const v = this.form.getRawValue();
    const parsed =
      v.budgetAmount.trim() === '' ? null : parseAmount(v.budgetAmount, v.budgetCurrency);
    return {
      customerId: v.customerId,
      channel: v.channel as RequestChannel,
      source: isCustomerSource(v.source) ? v.source : null,
      ownerUserId: isUuid(v.ownerUserId) ? v.ownerUserId : null,
      destination: blankToNull(v.destination),
      departureDate: v.departureDate || null,
      returnDate: v.returnDate || null,
      datesNote: blankToNull(v.datesNote),
      adults: v.adults ?? 0,
      children: v.children ?? 0,
      budget:
        parsed && 'amount' in parsed ? { amount: parsed.amount, currency: v.budgetCurrency } : null,
      description: blankToNull(v.description),
    };
  }
}

function isNotFound(error: unknown): boolean {
  return (
    typeof error === 'object' && error !== null && (error as { status?: unknown }).status === 404
  );
}
