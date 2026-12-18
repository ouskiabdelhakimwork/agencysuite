package ma.agencysuite.crm;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import ma.agencysuite.shared.export.ExportResult;

/**
 * API publique du module CRM pour l'export Excel de la liste des demandes (etape 7, lot 7c) : memes lignes que
 * {@code GET /api/v1/requests} pour les memes filtres et le meme tri. Agit dans le perimetre d'agence de l'appelant et
 * ne controle aucune permission.
 */
public interface RequestExportApi {

    /**
     * Filtres de la liste ; {@code statuses} et {@code channel} sont des codes techniques, {@code sort} l'un de
     * {@code -createdAt}, {@code -statusChangedAt}, {@code departureDate}.
     */
    record Filter(Set<String> statuses, UUID ownerUserId, UUID customerId, String channel, LocalDate createdFrom,
            LocalDate createdTo, String q, String sort) {
    }

    /**
     * Une ligne, en codes techniques. {@code budgetAmount} garde toutes ses decimales ; {@code customerName} est
     * vide si le client n'est plus lisible.
     */
    record Row(String customerName, String status, String channel, String source, UUID ownerUserId,
            String destination, LocalDate departureDate, LocalDate returnDate, String datesNote, int adults,
            int children, BigDecimal budgetAmount, String budgetCurrency, String description, Instant createdAt) {
    }

    /**
     * @param maxRows nombre de lignes au plus ; au-dela, rien n'est lu de plus
     * @throws ma.agencysuite.shared.export.InvalidExportFilterException pour un statut ou un canal inconnu
     */
    ExportResult<Row> export(Filter filter, int maxRows);
}
