package ma.agencysuite.supplier;

import ma.agencysuite.shared.export.ExportResult;

/**
 * API publique du module fournisseurs pour l'export Excel de la liste (etape 7, lot 7c) : memes lignes que
 * {@code GET /api/v1/suppliers} pour les memes filtres et le meme tri. Agit dans le perimetre d'agence de l'appelant
 * et ne controle aucune permission.
 */
public interface SupplierExportApi {

    /**
     * Filtres de la liste ; {@code type} est le code technique, {@code sort} l'un de {@code name}, {@code -createdAt},
     * {@code -updatedAt}.
     */
    record Filter(String q, String type, String city, boolean archived, String sort) {
    }

    /** Une ligne, en codes techniques. */
    record Row(String type, String name, String ice, String email, String phone, String contactName,
            String addressLine, String city, String country, String defaultCurrency, String paymentTerms,
            String notes) {
    }

    /**
     * @param maxRows nombre de lignes au plus ; au-dela, rien n'est lu de plus
     * @throws ma.agencysuite.shared.export.InvalidExportFilterException pour un type inconnu
     */
    ExportResult<Row> export(Filter filter, int maxRows);
}
