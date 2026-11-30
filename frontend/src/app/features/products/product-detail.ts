import { DatePipe } from '@angular/common';
import { Component, computed, inject, signal } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { ActivatedRoute, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { Observable, firstValueFrom, map } from 'rxjs';
import { isUuid } from '../../core/api/crm';
import { ProductFields, ProductResponse, ProductsApi } from '../../core/api/products-api';
import { SuppliersApi } from '../../core/api/suppliers-api';
import { CurrentUserService } from '../../core/auth/current-user.service';
import { LanguageService } from '../../core/i18n/language.service';
import {
  LocalizedText,
  TEXT_LANGUAGES,
  pickLocalized,
  textDir,
} from '../../core/i18n/localized-text';
import { DATE_TIME_FORMAT } from '../../core/i18n/locale-data';
import { ConfirmDialog } from '../../core/ui/confirm-dialog';
import { Notice, NoticeBanner } from '../../core/ui/notice';
import { errorNotice, successNotice } from '../crm-shared';
import { SUPPLIER_WRITE, productTypeKey } from '../suppliers/supplier-shared';
import { ProductForm } from './product-form';
import { ProductRates } from './product-rates';

type DetailState = 'loading' | 'ready' | 'not-found' | 'error';

/**
 * Fiche prestation (`/products/:id`) : titre dans la langue de l'interface avec repli, type, lien
 * vers le fournisseur ; nom et description en FR / AR / EN ; archivage avec confirmation ;
 * tarifs. La devise par defaut des nouveaux tarifs est celle du fournisseur (lue sur sa fiche,
 * la prestation n'en donne que l'abrege).
 */
@Component({
  selector: 'app-product-detail',
  imports: [
    RouterLink,
    TranslatePipe,
    DatePipe,
    ConfirmDialog,
    NoticeBanner,
    ProductForm,
    ProductRates,
  ],
  templateUrl: './product-detail.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss'],
})
export class ProductDetail {
  private readonly api = inject(ProductsApi);
  private readonly suppliers = inject(SuppliersApi);
  private readonly currentUser = inject(CurrentUserService);
  private readonly language = inject(LanguageService);
  private readonly route = inject(ActivatedRoute);

  protected readonly languages = TEXT_LANGUAGES;
  protected readonly typeKey = productTypeKey;
  protected readonly dir = textDir;
  protected readonly dateFormat = DATE_TIME_FORMAT;
  protected readonly lang = computed(() => this.language.current().code);

  protected readonly state = signal<DetailState>('loading');
  protected readonly product = signal<ProductResponse | null>(null);
  /** Devise par defaut du fournisseur ; null tant qu'elle n'est pas connue. */
  protected readonly supplierCurrency = signal<string | null>(null);
  protected readonly editing = signal(false);
  protected readonly busy = signal(false);
  /** Erreur du dernier enregistrement, affichee par le formulaire (champs et bandeau). */
  protected readonly formError = signal<unknown>(null);
  protected readonly notice = signal<Notice | null>(null);
  protected readonly confirmingArchive = signal(false);
  /** Prestation donnee au formulaire : remplacee seulement a l'ouverture et sur « Recharger ». */
  protected readonly formProduct = signal<ProductResponse | null>(null);
  /** Version de la prestation au debut de la modification (verrouillage optimiste). */
  private editVersion = 0;

  protected readonly canWrite = computed(() => this.currentUser.has(SUPPLIER_WRITE));
  /** Titre : langue de l'interface, sinon fr, en, ar. */
  protected readonly title = computed(() => pickLocalized(this.product()?.name, this.lang()));

  constructor() {
    this.route.paramMap
      .pipe(
        map((params) => params.get('id')),
        takeUntilDestroyed(),
      )
      .subscribe((id) => void this.open(id));
  }

  protected text(value: LocalizedText | null, lang: string): string | null {
    return value?.[lang]?.trim() || null;
  }

  protected retry(): void {
    void this.open(this.route.snapshot.paramMap.get('id'));
  }

  private async open(id: string | null): Promise<void> {
    this.editing.set(false);
    this.notice.set(null);
    this.formError.set(null);
    if (!isUuid(id)) {
      this.state.set('not-found');
      return;
    }
    this.state.set('loading');
    try {
      const product = await firstValueFrom(this.api.get(id));
      this.product.set(product);
      this.state.set('ready');
      void this.loadSupplierCurrency(product.supplier.id);
    } catch (error) {
      this.state.set(isNotFound(error) ? 'not-found' : 'error');
    }
  }

  /** Sans la fiche du fournisseur, la devise d'un nouveau tarif reste a choisir. */
  private async loadSupplierCurrency(supplierId: string): Promise<void> {
    try {
      const supplier = await firstValueFrom(this.suppliers.get(supplierId));
      this.supplierCurrency.set(supplier.defaultCurrency);
    } catch {
      this.supplierCurrency.set(null);
    }
  }

  // --- Modification --------------------------------------------------------------------------

  protected startEdit(): void {
    const product = this.product();
    if (!product) {
      return;
    }
    this.formProduct.set(product);
    this.editVersion = product.version;
    this.formError.set(null);
    this.notice.set(null);
    this.editing.set(true);
  }

  protected cancelEdit(): void {
    this.editing.set(false);
    this.formError.set(null);
  }

  protected async save(fields: ProductFields): Promise<void> {
    const current = this.product();
    if (!current) {
      return;
    }
    this.formError.set(null);
    this.busy.set(true);
    try {
      const saved = await firstValueFrom(
        this.api.update(current.id, { ...fields, version: this.editVersion }),
      );
      this.product.set(saved);
      this.editing.set(false);
      this.notice.set(successNotice('suppliers.product.saved'));
    } catch (error) {
      // La saisie reste dans le formulaire (conflit de version : bouton « Recharger »).
      this.formError.set(error);
    } finally {
      this.busy.set(false);
    }
  }

  /** Conflit de version : la saisie est remplacee par la prestation a jour, sur demande. */
  protected async reloadAfterConflict(): Promise<void> {
    const current = this.product();
    if (!current) {
      return;
    }
    this.busy.set(true);
    try {
      const fresh = await firstValueFrom(this.api.get(current.id));
      this.product.set(fresh);
      this.formProduct.set(fresh);
      this.editVersion = fresh.version;
      this.formError.set(null);
    } catch (error) {
      this.formError.set(error);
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
    void this.changeArchived((id) => this.api.archive(id), 'suppliers.product.archivedDone');
  }

  protected restore(): void {
    void this.changeArchived((id) => this.api.restore(id), 'suppliers.product.restoredDone');
  }

  private async changeArchived(
    call: (id: string) => Observable<ProductResponse>,
    doneKey: string,
  ): Promise<void> {
    const current = this.product();
    if (!current) {
      return;
    }
    this.busy.set(true);
    try {
      this.product.set(await firstValueFrom(call(current.id)));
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
}

function isNotFound(error: unknown): boolean {
  return (
    typeof error === 'object' && error !== null && (error as { status?: unknown }).status === 404
  );
}
