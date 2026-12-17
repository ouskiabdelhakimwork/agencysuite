package ma.agencysuite.crm;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * API publique du module CRM pour l'import de voyageurs (etape 7, lot 7b1), sur le modele de {@link CustomerImportApi} :
 * memes regles que la saisie, et aucun appel ne leve d'exception metier.
 *
 * <p>Agit dans le perimetre d'agence de l'appelant, qui n'est jamais ouvert ici. La regle de la date et du lieu de
 * naissance (RG-14) est celle de la saisie : elle lit la permission {@code identity.read} de l'utilisateur courant
 * ({@code UserContext}). Sans utilisateur courant, ces deux champs sont refuses.
 */
public interface TravelerImportApi {

    /**
     * Voyageur a importer, tel que la saisie l'enverrait. {@code gender} est le code technique ; {@code customerId}
     * le client de rattachement, facultatif.
     */
    record TravelerImport(String lastName, String firstName, String lastNameAr, String firstNameAr, String gender,
            LocalDate birthDate, String birthPlace, String nationality, String email, String phone, String dietary,
            String emergencyContactName, String emergencyContactPhone, String notes, UUID customerId) {
    }

    /**
     * @param field nom du champ de la requete de creation, ou {@code null}
     * @param code code stable, jamais la valeur
     */
    record FieldError(String field, String code) {
    }

    /** Criteres de doublon normalises comme a l'enregistrement ; {@code null} si absents ou si la fiche a des erreurs. */
    record Identifiers(String nameKey, LocalDate birthDate, String email, String phone) {
    }

    /** Voyageur non archive de l'agence. Jamais sa date de naissance. */
    record Match(UUID id, String name) {
    }

    record Check(List<FieldError> errors, Identifiers identifiers) {
    }

    sealed interface Creation {
    }

    record Created(UUID id) implements Creation {
    }

    record Rejected(List<FieldError> errors) implements Creation {
    }

    record Duplicate(List<Match> matches) implements Creation {
    }

    /** Client de rattachement designe par son e-mail ou son ICE. */
    sealed interface CustomerLookup {
    }

    record Found(UUID id) implements CustomerLookup {
    }

    record Unknown() implements CustomerLookup {
    }

    record Archived() implements CustomerLookup {
    }

    record Ambiguous() implements CustomerLookup {
    }

    /** Valide sans rien ecrire. */
    Check validate(TravelerImport traveler);

    /** Doublons probables (nom et date de naissance, e-mail ou telephone), dans l'agence courante seulement. */
    List<Match> findDuplicates(Identifiers identifiers);

    /** Voyageurs non archives de l'agence courante parmi ces identifiants. */
    List<Match> findByIds(Collection<UUID> ids);

    /**
     * Cree le voyageur et le rattache. Un resultat autre que {@link Created} peut laisser la transaction en cours
     * marquee a annuler : l'appelant ouvre une transaction par voyageur et l'annule dans ce cas.
     */
    Creation create(TravelerImport traveler, boolean confirmDuplicate);

    /**
     * Correspondance exacte apres normalisation. Une valeur avec {@code @} est un e-mail, sinon un ICE. Un seul client
     * non archive : {@link Found} ; plusieurs : {@link Ambiguous} ; aucun mais un archive : {@link Archived}.
     */
    CustomerLookup findCustomer(String emailOrIce);
}
