import { Component, computed, effect, inject, input, signal, untracked } from '@angular/core';
import { Router, RouterLink } from '@angular/router';
import { TranslatePipe } from '@ngx-translate/core';
import { firstValueFrom } from 'rxjs';
import { PageResponse } from '../../core/api/crm';
import { ProductFields, ProductItem, ProductsApi } from '../../core/api/products-api';
import { SupplierResponse } from '../../core/api/suppliers-api';
import { LanguageService } from '../../core/i18n/language.service';
import {
  LocalizedText,
  LocalizedValue,
  pickLocalized,
  textDir,
} from '../../core/i18n/localized-text';
import { Pagination } from '../../core/ui/pagination';
import { LoadState } from '../crm-shared';
import { ProductForm } from '../products/product-form';
import { productTypeKey } from './supplier-shared';

type ProductTab = 'active' | 'archived';

/**
 * Onglet « Prestations » d'un fournisseur : prestations actives ou archivees
 * (`GET /api/v1/products?supplierId=&supplierArchived=` selon l'etat du fournisseur), et creation
 * d'une prestation, qui ouvre ensuite sa fiche. « Nouvelle prestation » est masque pour un
 * fournisseur archive (le serveur refuserait : 409 supplier-archived, dont le message s'affiche).
 */
@Component({
  selector: 'app-supplier-products',
  imports: [RouterLink, TranslatePipe, Pagination, ProductForm],
  host: { class: 'embedded' },
  templateUrl: './supplier-products.html',
  styleUrls: ['../admin-page.scss', '../crm-page.scss'],
})
export class SupplierProducts {
  private readonly api = inject(ProductsApi);
  private readonly router = inject(Router);
  private readonly language = inject(LanguageService);

  readonly supplier = input.required<SupplierResponse>();
  readonly canWrite = input(false);

  protected readonly typeKey = productTypeKey;
  protected readonly dir = textDir;
  protected readonly lang = computed(() => this.language.current().code);
  private readonly supplierId = computed(() => this.supplier().id);
  private readonly supplierArchived = computed(() => this.supplier().archived);
  protected readonly canCreate = computed(() => this.canWrite() && !this.supplierArchived());

  protected readonly tab = signal<ProductTab>('active');
  protected readonly state = signal<LoadState>('loading');
  protected readonly result = signal<PageResponse<ProductItem> | null>(null);
  protected readonly creating = signal(false);
  protected readonly busy = signal(false);
  /** Erreur de la derniere creation, affichee par le formulaire (champs et bandeau). */
  protected readonly formError = signal<unknown>(null);
  /** Numero du dernier chargement de la liste. */
  private loads = 0;

  constructor() {
    // Le parent remplace la fiche apres chaque changement : on recharge si le fournisseur, son
    // archivage ou l'onglet change.
    effect(() => {
      const id = this.supplierId();
      const supplierArchived = this.supplierArchived();
      const archived = this.tab() === 'archived';
      untracked(() => void this.load(id, supplierArchived, archived, 0));
    });
  }

  protected title(name: LocalizedText): LocalizedValue | null {
    return pickLocalized(name, this.lang());
  }

  protected select(tab: ProductTab): void {
    this.tab.set(tab);
  }

  protected goTo(page: number): void {
    void this.load(this.supplierId(), this.supplierArchived(), this.tab() === 'archived', page);
  }

  protected retry(): void {
    this.goTo(this.result()?.page ?? 0);
  }

  protected openCreate(): void {
    this.formError.set(null);
    this.creating.set(true);
  }

  protected closeCreate(): void {
    this.creating.set(false);
    this.formError.set(null);
  }

  /** Creation puis ouverture de la fiche prestation (tarifs). */
  protected async create(fields: ProductFields): Promise<void> {
    this.formError.set(null);
    this.busy.set(true);
    try {
      const created = await firstValueFrom(this.api.create(this.supplierId(), fields));
      void this.router.navigate(['/products', created.id]);
    } catch (error) {
      // 409 supplier-archived, 400 validation-failed : message du serveur, saisie gardee.
      this.formError.set(error);
    } finally {
      this.busy.set(false);
    }
  }

  /** Seule la reponse du dernier appel est affichee (onglet ou page change entre-temps). */
  private async load(
    supplierId: string,
    supplierArchived: boolean,
    archived: boolean,
    page: number,
  ): Promise<void> {
    const call = ++this.loads;
    try {
      const result = await firstValueFrom(
        this.api.list({ supplierId, supplierArchived, archived, page }),
      );
      if (call === this.loads) {
        this.result.set(result);
        this.state.set('ready');
      }
    } catch {
      if (call === this.loads) {
        this.state.set('error');
      }
    }
  }
}
