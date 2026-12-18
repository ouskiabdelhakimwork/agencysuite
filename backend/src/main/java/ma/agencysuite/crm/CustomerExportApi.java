package ma.agencysuite.crm;

import java.util.UUID;
import ma.agencysuite.shared.export.ExportResult;

/**
 * API publique du module CRM pour l'export Excel de la liste des clients (etape 7, lot 7c). Les lignes sont celles de
 * {@code GET /api/v1/customers} pour les memes filtres et le meme tri : la meme recherche, page apres page, sans
 * seconde requete a maintenir. Agit dans le perimetre d'agence de l'appelant et ne controle aucune permission.
 */
public interface CustomerExportApi {

    /**
     * Filtres de la liste ; {@code type} est le code technique ({@code INDIVIDUAL}, {@code COMPANY}), {@code sort}
     * l'un de {@code name}, {@code -createdAt}, {@code -updatedAt}.
     */
    record Filter(String q, String type, UUID ownerUserId, boolean archived, String sort) {
    }

    /** Une ligne, en codes techniques ; le responsable est un identifiant que l'appelant traduit. */
    record Row(String type, String name, String ice, String ifNumber, String rc, String email, String phone,
            String addressLine, String city, String country, String preferredLocale, String sector, String source,
            UUID ownerUserId, String notes) {
    }

    /**
     * @param maxRows nombre de lignes au plus ; au-dela, rien n'est lu de plus
     * @throws ma.agencysuite.shared.export.InvalidExportFilterException pour un type inconnu
     */
    ExportResult<Row> export(Filter filter, int maxRows);
}
