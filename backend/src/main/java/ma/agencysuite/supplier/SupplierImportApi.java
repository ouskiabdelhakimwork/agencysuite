package ma.agencysuite.supplier;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * API publique du module fournisseurs pour l'import (etape 7, lot 7b2). Memes regles que la saisie : la ligne devient la
 * requete de creation de l'API, validee par les memes contraintes, et creee par le meme service. Aucun appel ne leve
 * d'exception metier : le resultat la decrit.
 *
 * <p>Agit dans le perimetre d'agence de l'appelant, qui n'est jamais ouvert ici. Ne controle aucune permission :
 * c'est a l'appelant de le faire.
 */
public interface SupplierImportApi {

    /**
     * Fournisseur a importer, tel que la saisie l'enverrait. {@code type} est le code technique, {@code country} un
     * code ISO 3166-1 alpha-2, {@code defaultCurrency} un code ISO 4217 ; une valeur vide vaut absente.
     */
    record SupplierImport(String type, String name, String ice, String email, String phone, String contactName,
            String addressLine, String city, String country, String defaultCurrency, String paymentTerms,
            String notes) {
    }

    /**
     * @param field nom du champ de la requete de creation ({@code phone}, {@code defaultCurrency}...), ou {@code null}
     * @param code code de validation stable, jamais la valeur
     */
    record FieldError(String field, String code) {
    }

    /** Identifiants normalises comme a l'enregistrement ; {@code null} si absents, ou si la fiche a des erreurs. */
    record Identifiers(String email, String phone, String ice) {
    }

    /** Fournisseur non archive de l'agence qui partage un identifiant. */
    record Match(UUID id, String name) {
    }

    record Check(List<FieldError> errors, Identifiers identifiers) {
    }

    /** Issue d'une creation. */
    sealed interface Creation {
    }

    record Created(UUID id) implements Creation {
    }

    record Rejected(List<FieldError> errors) implements Creation {
    }

    record Duplicate(List<Match> matches) implements Creation {
    }

    /** Valide sans rien ecrire. */
    Check validate(SupplierImport supplier);

    /** Doublons probables (meme ICE, e-mail ou telephone), dans l'agence courante seulement. */
    List<Match> findDuplicates(Identifiers identifiers);

    /** Fournisseurs non archives de l'agence courante parmi ces identifiants. */
    List<Match> findByIds(Collection<UUID> ids);

    /**
     * Cree le fournisseur. Un resultat autre que {@link Created} peut laisser la transaction en cours marquee a
     * annuler : l'appelant ouvre une transaction par fournisseur et l'annule dans ce cas.
     */
    Creation create(SupplierImport supplier, boolean confirmDuplicate);
}
