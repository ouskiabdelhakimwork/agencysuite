import { PRODUCT_TYPES } from '../../core/api/products-api';
import { RATE_BASES } from '../../core/api/rates-api';
import { SUPPLIER_TYPES } from '../../core/api/suppliers-api';
import { enumKey } from '../crm-shared';

/**
 * Elements communs des ecrans fournisseurs, prestations et tarifs. L'ecriture demande
 * supplier.write (et non crm.write) ; masquer les boutons est un confort, le serveur controle
 * chaque appel.
 */
export const SUPPLIER_WRITE = 'supplier.write';

export function supplierTypeKey(type: string | null | undefined): string {
  return enumKey('suppliers.type', SUPPLIER_TYPES, type);
}

export function productTypeKey(type: string | null | undefined): string {
  return enumKey('suppliers.productType', PRODUCT_TYPES, type);
}

export function rateBasisKey(basis: string | null | undefined): string {
  return enumKey('suppliers.rateBasis', RATE_BASES, basis);
}
