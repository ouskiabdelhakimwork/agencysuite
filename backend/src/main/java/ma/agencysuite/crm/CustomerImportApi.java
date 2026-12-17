package ma.agencysuite.crm;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * API publique du module CRM pour l'import de clients (etape 7, lot 7a2). Memes regles que la saisie : la ligne devient
 * la requete de creation de l'API, validee par les memes contraintes, et creee par le meme service. Aucun appel ne leve
 * d'exception metier : le resultat la decrit.
 *
 * <p>Agit dans le perimetre d'agence de l'appelant, qui n'est jamais ouvert ici. Ne controle aucune permission :
 * c'est a l'appelant de le faire.
 */
public interface CustomerImportApi {

    /**
     * Client a importer, tel que la saisie l'enverrait. {@code type} et {@code source} sont les codes techniques ;
     * une valeur vide vaut absente.
     */
    record CustomerImport(String type, String name, String ice, String ifNumber, String rc, String email, String phone,
            String addressLine, String city, String country, String preferredLocale, String sector, String source,
            UUID ownerUserId, String notes) {
    }

    /**
     * @param field nom du champ de la requete de creation ({@code phone}, {@code ownerUserId}...), ou {@code null}
     * @param code code de validation stable, jamais la valeur
     */
    record FieldError(String field, String code) {
    }

    /** Identifiants normalises comme a l'enregistrement ; {@code null} si absents, ou si la fiche a des erreurs. */
    record Identifiers(String email, String phone, String ice) {
    }

    /** Client non archive de l'agence qui partage un identifiant. */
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
    Check validate(CustomerImport customer);

    /** Doublons probables (meme e-mail, telephone ou ICE), dans l'agence courante seulement. */
    List<Match> findDuplicates(Identifiers identifiers);

    /** Clients non archives de l'agence courante parmi ces identifiants. */
    List<Match> findByIds(Collection<UUID> ids);

    /**
     * Cree le client. Un resultat autre que {@link Created} peut laisser la transaction en cours marquee a annuler :
     * l'appelant ouvre une transaction par client et l'annule dans ce cas.
     */
    Creation create(CustomerImport customer, boolean confirmDuplicate);
}
