import { Component, effect, inject, input, output, signal, untracked } from '@angular/core';
import {
  AbstractControl,
  NonNullableFormBuilder,
  ReactiveFormsModule,
  ValidationErrors,
  Validators,
} from '@angular/forms';
import { TranslatePipe } from '@ngx-translate/core';
import { blankToNull } from '../../core/api/crm';
import {
  PRODUCT_TYPES,
  ProductFields,
  ProductResponse,
  ProductType,
  isProductType,
} from '../../core/api/products-api';
import { LocalizedText, TEXT_LANGUAGES, textDir } from '../../core/i18n/localized-text';
import { FieldError } from '../../core/ui/field-error';
import { CrmMessage, serverFormError } from '../crm-shared';
import { productTypeKey } from '../suppliers/supplier-shared';

/** Limites alignees sur CreateProductRequest et UpdateProductRequest (par langue). */
export const PRODUCT_LIMITS = { name: 200, description: 2000, cancellationPolicy: 2000 } as const;

type TextValue = Readonly<Record<(typeof TEXT_LANGUAGES)[number], string>>;

/** Nom obligatoire dans au moins une langue (@ValidLocalizedText(required = true)). */
export function atLeastOneLanguage(group: AbstractControl): ValidationErrors | null {
  const value = group.value as Partial<TextValue>;
  return TEXT_LANGUAGES.some((lang) => (value[lang] ?? '').trim() !== '')
    ? null
    : { nameRequired: true };
}

/** Texte par langue envoye au serveur : seules les langues renseignees, sans espaces autour. */
export function toLocalizedText(value: TextValue): LocalizedText {
  return Object.fromEntries(
    TEXT_LANGUAGES.map((lang) => [lang, value[lang].trim()] as const).filter(([, v]) => v !== ''),
  );
}

const NAME_ERRORS = { nameRequired: 'suppliers.product.errors.nameRequired' } as const;

/**
 * Formulaire d'une prestation, utilise a la creation (onglet Prestations du fournisseur) et a la
 * modification (fiche prestation) : type, nom en FR / AR / EN (au moins un), description en
 * trois langues, conditions d'annulation. Les champs arabes sont en `dir="rtl"` quelle que soit
 * la langue de l'interface. Le parent appelle l'API ; `product` remplace la saisie quand il change
 * (ouverture, puis « Recharger » apres un conflit de version). `error` est l'erreur de l'appel :
 * ses erreurs de champ s'affichent sous les champs, le reste en bandeau.
 */
@Component({
  selector: 'app-product-form',
  imports: [ReactiveFormsModule, TranslatePipe, FieldError],
  host: { class: 'embedded' },
  templateUrl: './product-form.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss'],
})
export class ProductForm {
  private readonly fb = inject(NonNullableFormBuilder);

  /** Prestation modifiee ; null a la creation. */
  readonly product = input<ProductResponse | null>(null);
  readonly busy = input(false);
  /** Erreur du dernier appel du parent (null : aucune). */
  readonly error = input<unknown>(null);
  readonly submitKey = input('common.actions.save');
  readonly submitted = output<ProductFields>();
  readonly cancelled = output<void>();
  /** « Recharger » apres un conflit de version. */
  readonly reload = output<void>();

  protected readonly types = PRODUCT_TYPES;
  protected readonly languages = TEXT_LANGUAGES;
  protected readonly typeKey = productTypeKey;
  protected readonly dir = textDir;
  protected readonly nameErrors = NAME_ERRORS;
  /** Bandeau de l'erreur du parent : null si toutes ses erreurs de champ sont sous leurs champs. */
  protected readonly message = signal<CrmMessage | null>(null);

  protected readonly form = this.fb.group({
    type: this.fb.control<ProductType>('ACCOMMODATION'),
    name: this.fb.group(
      {
        fr: ['', Validators.maxLength(PRODUCT_LIMITS.name)],
        ar: ['', Validators.maxLength(PRODUCT_LIMITS.name)],
        en: ['', Validators.maxLength(PRODUCT_LIMITS.name)],
      },
      { validators: atLeastOneLanguage },
    ),
    description: this.fb.group({
      fr: ['', Validators.maxLength(PRODUCT_LIMITS.description)],
      ar: ['', Validators.maxLength(PRODUCT_LIMITS.description)],
      en: ['', Validators.maxLength(PRODUCT_LIMITS.description)],
    }),
    cancellationPolicy: ['', Validators.maxLength(PRODUCT_LIMITS.cancellationPolicy)],
  });

  constructor() {
    effect(() => {
      const product = this.product();
      untracked(() => this.fill(product));
    });
    effect(() => {
      const error = this.error();
      untracked(() => this.message.set(error === null ? null : serverFormError(this.form, error)));
    });
  }

  protected submit(): void {
    if (this.form.invalid) {
      this.form.markAllAsTouched();
      return;
    }
    const v = this.form.getRawValue();
    this.submitted.emit({
      type: v.type,
      name: toLocalizedText(v.name),
      description: toLocalizedText(v.description),
      cancellationPolicy: blankToNull(v.cancellationPolicy),
    });
  }

  private fill(product: ProductResponse | null): void {
    const text = (value: LocalizedText | null | undefined): TextValue => ({
      fr: value?.['fr'] ?? '',
      ar: value?.['ar'] ?? '',
      en: value?.['en'] ?? '',
    });
    this.form.reset({
      type: isProductType(product?.type) ? product.type : 'ACCOMMODATION',
      name: text(product?.name),
      description: text(product?.description),
      cancellationPolicy: product?.cancellationPolicy ?? '',
    });
  }
}
