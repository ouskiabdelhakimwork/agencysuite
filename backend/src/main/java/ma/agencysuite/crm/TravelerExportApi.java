package ma.agencysuite.crm;

import java.time.LocalDate;
import java.util.UUID;
import ma.agencysuite.shared.export.ExportResult;

/**
 * API publique du module CRM pour l'export Excel de la liste des voyageurs (etape 7, lot 7c) : memes lignes que
 * {@code GET /api/v1/travelers} pour les memes filtres et le meme tri. Agit dans le perimetre d'agence de l'appelant
 * et ne controle aucune permission, sauf la date et le lieu de naissance (RG-14) : sans {@code identity.read}, les
 * lignes les portent vides et {@link #includesIdentity()} est faux.
 */
public interface TravelerExportApi {

    /** Filtres de la liste ; {@code sort} : l'un de {@code name}, {@code -createdAt}, {@code -updatedAt}. */
    record Filter(String q, UUID customerId, boolean archived, String sort) {
    }

    /**
     * Une ligne, en codes techniques. {@code customerRef} : e-mail (a defaut ICE) du premier client rattache non
     * archive, la reference que l'import relit.
     */
    record Row(String lastName, String firstName, String lastNameAr, String firstNameAr, String gender,
            LocalDate birthDate, String birthPlace, String nationality, String email, String phone, String dietary,
            String emergencyContactName, String emergencyContactPhone, String notes, String customerRef) {
    }

    /** Vrai si l'utilisateur courant peut lire la date et le lieu de naissance : l'export les contient alors. */
    boolean includesIdentity();

    /** @param maxRows nombre de lignes au plus ; au-dela, rien n'est lu de plus */
    ExportResult<Row> export(Filter filter, int maxRows);
}
