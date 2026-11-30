import { DatePipe, formatDate } from '@angular/common';
import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import {
  AbstractControl,
  NonNullableFormBuilder,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { blankToNull } from '../../core/api/crm';
import {
  RATE_BASES,
  RateBasis,
  RateFields,
  RateResponse,
  RatesApi,
  amountRejection,
  isRateBasis,
  rateOverlap,
} from '../../core/api/rates-api';
import { currencyOptionsWith } from '../../core/i18n/currencies';
import { LanguageService } from '../../core/i18n/language.service';
import {
  Money,
  amountValidator,
  currencyDigits,
  formatMoney,
  parseAmount,
} from '../../core/money/money';
import { ConfirmDialog } from '../../core/ui/confirm-dialog';
import { FieldError } from '../../core/ui/field-error';
import { Notice, NoticeBanner } from '../../core/ui/notice';
import {
  CrmMessage,
  LoadState,
  crmError,
  fieldValue,
  messageNotice,
  serverFormError,
  successNotice,
} from '../crm-shared';
import { rateBasisKey } from '../suppliers/supplier-shared';

/** Longueur maximale du libelle (CreateRateRequest.label). */
export const RATE_LABEL_MAX_LENGTH = 100;

/** Format des dates de periode (DatePipe et formatDate, locales enregistrees). */
const PERIOD_FORMAT = 'mediumDate';

/** Groupe du tableau : une base, ses tarifs par debut de validite. */
export interface RateGroup {
  readonly basis: string;
  readonly rates: readonly RateResponse[];
}

/**
 * Tarifs groupes par base, dans l'ordre de l'enum RateBasis (une base inconnue a la fin), chaque
 * groupe trie par debut puis fin de validite (dates AAAA-MM-JJ : ordre des chaines).
 */
export function groupRates(rates: readonly RateResponse[]): RateGroup[] {
  const bases: string[] = [...RATE_BASES];
  for (const rate of rates) {
    if (!bases.includes(rate.basis)) {
      bases.push(rate.basis);
    }
  }
  return bases
    .map((basis) => ({
      basis,
      rates: rates
        .filter((r) => r.basis === basis)
        .sort(
          (a, b) => a.validFrom.localeCompare(b.validFrom) || a.validTo.localeCompare(b.validTo),
        ),
    }))
    .filter((group) => group.rates.length > 0);
}

/**
 * Message d'une erreur de tarif : chevauchement (dates du tarif en conflit), montant refuse par
 * le serveur (raison traduite), sinon les messages habituels (conflit de version, detail du
 * serveur).
 */
export function rateError(error: unknown, lang: string, currency: string): CrmMessage {
  const overlap = rateOverlap(error);
  if (overlap) {
    return {
      key: 'suppliers.rates.overlap',
      params: {
        from: formatDate(overlap.validFrom, PERIOD_FORMAT, lang),
        to: formatDate(overlap.validTo, PERIOD_FORMAT, lang),
      },
    };
  }
  const reason = amountRejection(error);
  if (reason) {
    return {
      key: `suppliers.rates.amountReason.${reason}`,
      params: { max: currencyDigits(currency) },
    };
  }
  return crmError(error);
}

/** Fin de validite au plus tot le debut (@AssertTrue isPeriodOrdered). */
function periodOrdered(control: AbstractControl): ValidationErrors | null {
  const from = control.parent?.get('validFrom')?.value as string | undefined;
  const to = control.value as string;
  return from && to && to < from ? { periodOrder: true } : null;
}

const AMOUNT_ERRORS = {
  amountMalformed: 'suppliers.rates.errors.amountMalformed',
  amountTooLarge: 'suppliers.rates.errors.amountTooLarge',
  amountDecimals: 'suppliers.rates.errors.amountDecimals',
  amountNotPositive: 'suppliers.rates.errors.amountNotPositive',
  amountNoDecimals: 'suppliers.rates.errors.amountNoDecimals',
} as const;
const PERIOD_ERRORS = { periodOrder: 'suppliers.rates.errors.periodOrder' } as const;

/** Chemins du corps (CreateRateRequest) -> controles du formulaire. */
const RATE_FIELDS = {
  'purchase.amount': 'amount',
  'purchase.currency': 'currency',
  periodOrdered: 'validTo',
} as const;

type RateTab = 'active' | 'archived';
type Editing = { readonly mode: 'new' } | { readonly mode: 'edit'; readonly rate: RateResponse };

/**
 * Tarifs d'une prestation : tableau groupe par base, filtre « Valables le » (`on`), onglets
 * Actifs / Archives ; ajout et modification dans un panneau (montant saisi en chaine, jamais
 * converti en nombre ; devise du fournisseur par defaut) ; archivage avec confirmation et
 * restauration. Un chevauchement affiche les dates du tarif en conflit et met sa ligne en
 * evidence. Ajout et modification masques pour une prestation archivee (refuses par le serveur).
 */
@Component({
  selector: 'app-product-rates',
  imports: [ReactiveFormsModule, TranslatePipe, DatePipe, ConfirmDialog, FieldError, NoticeBanner],
  host: { class: 'embedded' },
  templateUrl: './product-rates.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss', './product-rates.scss'],
})
export class ProductRates {
  private readonly api = inject(RatesApi);
  private readonly language = inject(LanguageService);
  private readonly fb = inject(NonNullableFormBuilder);

  readonly productId = input.required<string>();
  readonly productArchived = input(false);
  /** Devise par defaut du fournisseur ; null tant qu'elle n'est pas connue. */
  readonly defaultCurrency = input<string | null>(null);
  readonly canWrite = input(false);

  protected readonly bases = RATE_BASES;
  protected readonly basisKey = rateBasisKey;
  protected readonly fieldValue = fieldValue;
  protected readonly periodFormat = PERIOD_FORMAT;
  protected readonly amountErrors = AMOUNT_ERRORS;
  protected readonly periodErrors = PERIOD_ERRORS;
  protected readonly lang = computed(() => this.language.current().code);
  protected readonly canEdit = computed(() => this.canWrite() && !this.productArchived());

  protected readonly tab = signal<RateTab>('active');
  /** Filtre « Valables le » (AAAA-MM-JJ), vide : tous. */
  protected readonly on = signal('');
  protected readonly state = signal<LoadState>('loading');
  protected readonly rates = signal<readonly RateResponse[]>([]);
  protected readonly groups = computed(() => groupRates(this.rates()));
  protected readonly editing = signal<Editing | null>(null);
  protected readonly busy = signal(false);
  protected readonly formError = signal<CrmMessage | null>(null);
  protected readonly notice = signal<Notice | null>(null);
  /** Tarif en conflit d'un 409 rate-overlap, mis en evidence dans le tableau. */
  protected readonly conflictId = signal<string | null>(null);
  protected readonly toArchive = signal<RateResponse | null>(null);
  protected readonly currencyValue = signal('');
  /** Numero du dernier chargement de la liste. */
  private loads = 0;
  protected readonly currencies = computed(() =>
    currencyOptionsWith(this.lang(), this.currencyValue()),
  );

  /** Devise du tarif saisi : le nombre de decimales autorisees du montant en depend. */
  private readonly currencyControl = this.fb.control('', Validators.required);

  protected readonly form = this.fb.group({
    basis: this.fb.control<RateBasis>('DOUBLE'),
    validFrom: ['', Validators.required],
    validTo: ['', [Validators.required, periodOrdered]],
    label: ['', Validators.maxLength(RATE_LABEL_MAX_LENGTH)],
    amount: ['', [Validators.required, amountValidator(() => this.currencyControl.value)]],
    currency: this.currencyControl,
  });

  constructor() {
    effect(() => {
      const productId = this.productId();
      const archived = this.tab() === 'archived';
      const on = this.on();
      untracked(() => void this.load(productId, archived, on));
    });
    const { validFrom, validTo, amount, currency } = this.form.controls;
    // Les controles croises sont refaits quand l'autre champ change.
    validFrom.valueChanges
      .pipe(takeUntilDestroyed())
      .subscribe(() => validTo.updateValueAndValidity());
    currency.valueChanges.pipe(takeUntilDestroyed()).subscribe((code) => {
      this.currencyValue.set(code);
      amount.updateValueAndValidity();
    });
  }

  protected money(value: Money): string {
    return formatMoney(value, this.lang());
  }

  protected selectTab(tab: RateTab): void {
    this.conflictId.set(null);
    this.tab.set(tab);
  }

  protected setOn(value: string): void {
    this.on.set(/^\d{4}-\d{2}-\d{2}$/.test(value) ? value : '');
  }

  protected retry(): void {
    void this.load(this.productId(), this.tab() === 'archived', this.on());
  }

  // --- Ajout et modification -----------------------------------------------------------------

  protected openNew(): void {
    this.fill(null);
    this.formError.set(null);
    this.notice.set(null);
    this.conflictId.set(null);
    this.editing.set({ mode: 'new' });
  }

  protected openEdit(rate: RateResponse): void {
    this.fill(rate);
    this.formError.set(null);
    this.notice.set(null);
    this.conflictId.set(null);
    this.editing.set({ mode: 'edit', rate });
  }

  protected close(): void {
    this.editing.set(null);
    this.formError.set(null);
    this.conflictId.set(null);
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
    const parsed = parseAmount(v.amount, v.currency);
    if (!('amount' in parsed)) {
      return;
    }
    const fields: RateFields = {
      basis: v.basis,
      validFrom: v.validFrom,
      validTo: v.validTo,
      // Chaine saisie (virgule -> point), jamais un nombre.
      purchase: { amount: parsed.amount, currency: v.currency },
      label: blankToNull(v.label),
    };
    const productId = this.productId();
    this.formError.set(null);
    this.conflictId.set(null);
    this.busy.set(true);
    try {
      await firstValueFrom(
        editing.mode === 'new'
          ? this.api.create(productId, fields)
          : this.api.update(productId, editing.rate.id, {
              ...fields,
              version: editing.rate.version,
            }),
      );
      this.editing.set(null);
      this.notice.set(successNotice('suppliers.rates.saved'));
      await this.load(productId, this.tab() === 'archived', this.on());
    } catch (error) {
      // La saisie reste dans le formulaire ; un chevauchement met la ligne en conflit en evidence.
      this.conflictId.set(rateOverlap(error)?.conflictingRateId ?? null);
      this.formError.set(
        serverFormError(this.form, error, RATE_FIELDS, rateError(error, this.lang(), v.currency)),
      );
    } finally {
      this.busy.set(false);
    }
  }

  /** Conflit de version : la saisie est remplacee par le tarif a jour, sur demande seulement. */
  protected async reloadAfterConflict(): Promise<void> {
    const editing = this.editing();
    this.busy.set(true);
    try {
      const fresh = await this.load(this.productId(), this.tab() === 'archived', this.on());
      if (editing?.mode === 'edit') {
        const rate = fresh.find((r) => r.id === editing.rate.id);
        if (rate) {
          this.openEdit(rate);
        } else {
          this.close();
        }
      }
      this.formError.set(null);
    } finally {
      this.busy.set(false);
    }
  }

  // --- Archivage ------------------------------------------------------------------------------

  protected askArchive(rate: RateResponse): void {
    this.toArchive.set(rate);
  }

  protected cancelArchive(): void {
    this.toArchive.set(null);
  }

  protected async confirmArchive(): Promise<void> {
    const rate = this.toArchive();
    this.toArchive.set(null);
    if (rate) {
      await this.change(rate, (p, r) => this.api.archive(p, r), 'suppliers.rates.archivedDone');
    }
  }

  /** 409 rate-overlap si sa periode chevauche un tarif actif : meme message que la saisie. */
  protected async restore(rate: RateResponse): Promise<void> {
    await this.change(rate, (p, r) => this.api.restore(p, r), 'suppliers.rates.restoredDone');
  }

  /** Sujet de la confirmation d'archivage : base et periode. */
  protected archiveSubject(rate: RateResponse): string {
    const lang = this.lang();
    return `${formatDate(rate.validFrom, PERIOD_FORMAT, lang)} – ${formatDate(rate.validTo, PERIOD_FORMAT, lang)}`;
  }

  protected dismissNotice(): void {
    this.notice.set(null);
  }

  private async change(
    rate: RateResponse,
    call: (productId: string, rateId: string) => ReturnType<RatesApi['archive']>,
    doneKey: string,
  ): Promise<void> {
    const productId = this.productId();
    this.busy.set(true);
    this.conflictId.set(null);
    try {
      await firstValueFrom(call(productId, rate.id));
      this.notice.set(successNotice(doneKey));
      await this.load(productId, this.tab() === 'archived', this.on());
    } catch (error) {
      this.conflictId.set(rateOverlap(error)?.conflictingRateId ?? null);
      this.notice.set(messageNotice(rateError(error, this.lang(), rate.purchase.currency)));
    } finally {
      this.busy.set(false);
    }
  }

  /**
   * Relit les tarifs ; liste vide et etat d'erreur si l'appel echoue. Seule la reponse du dernier
   * appel est affichee (onglet ou date change pendant le chargement).
   */
  private async load(
    productId: string,
    archived: boolean,
    on: string,
  ): Promise<readonly RateResponse[]> {
    const call = ++this.loads;
    try {
      const rates = await firstValueFrom(this.api.list(productId, { archived, on: on || null }));
      if (call === this.loads) {
        this.rates.set(rates);
        this.state.set('ready');
      }
      return rates;
    } catch {
      if (call === this.loads) {
        this.state.set('error');
      }
      return [];
    }
  }

  private fill(rate: RateResponse | null): void {
    const currency = rate?.purchase.currency ?? this.defaultCurrency() ?? '';
    this.form.reset({
      basis: isRateBasis(rate?.basis) ? rate.basis : 'DOUBLE',
      validFrom: rate?.validFrom ?? '',
      validTo: rate?.validTo ?? '',
      label: rate?.label ?? '',
      amount: rate?.purchase.amount ?? '',
      currency,
    });
    this.currencyValue.set(currency);
  }
}
