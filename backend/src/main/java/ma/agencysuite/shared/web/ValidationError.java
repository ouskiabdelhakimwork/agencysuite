package ma.agencysuite.shared.web;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Une entree de {@code errors} dans un 400 {@code validation-failed}.
 *
 * @param field chemin du champ dans le corps JSON tel que le client l'envoie ({@code phone},
 *              {@code purchase.amount}, {@code contacts[0].email}) ou nom du parametre de requete ;
 *              {@code null} pour une erreur qui porte sur l'objet entier
 * @param code  code stable, jamais la valeur recue
 */
@JsonInclude(JsonInclude.Include.ALWAYS)
public record ValidationError(String field, ValidationErrorCode code) {
}
