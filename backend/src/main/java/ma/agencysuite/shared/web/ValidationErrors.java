package ma.agencysuite.shared.web;

import static java.util.Map.entry;
import static ma.agencysuite.shared.web.ValidationErrorCode.INVALID;
import static ma.agencysuite.shared.web.ValidationErrorCode.INVALID_COUNTRY;
import static ma.agencysuite.shared.web.ValidationErrorCode.INVALID_CURRENCY;
import static ma.agencysuite.shared.web.ValidationErrorCode.INVALID_DATE;
import static ma.agencysuite.shared.web.ValidationErrorCode.INVALID_EMAIL;
import static ma.agencysuite.shared.web.ValidationErrorCode.INVALID_FORMAT;
import static ma.agencysuite.shared.web.ValidationErrorCode.INVALID_LOCALIZED_TEXT;
import static ma.agencysuite.shared.web.ValidationErrorCode.INVALID_PHONE;
import static ma.agencysuite.shared.web.ValidationErrorCode.OUT_OF_RANGE;
import static ma.agencysuite.shared.web.ValidationErrorCode.REQUIRED;
import static ma.agencysuite.shared.web.ValidationErrorCode.TOO_LONG;
import static ma.agencysuite.shared.web.ValidationErrorCode.TOO_SHORT;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.constraints.AssertFalse;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Future;
import jakarta.validation.constraints.FutureOrPresent;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Past;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import java.lang.annotation.Annotation;
import java.lang.reflect.Array;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import ma.agencysuite.shared.contact.ValidCountryCode;
import ma.agencysuite.shared.contact.ValidPhoneNumber;
import ma.agencysuite.shared.i18n.ValidLocalizedText;
import ma.agencysuite.shared.money.ValidCurrencyCode;
import org.hibernate.validator.constraints.Length;
import org.springframework.context.MessageSourceResolvable;
import org.springframework.core.MethodParameter;
import org.springframework.validation.Errors;
import org.springframework.validation.ObjectError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.validation.method.ParameterValidationResult;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

/**
 * Liste {@code errors} des 400 {@code validation-failed} : un chemin de champ et un code par
 * contrainte non respectee. Le code vient du <b>type de l'annotation</b> de la contrainte (table
 * unique ci-dessous), jamais du message. La valeur recue n'est ni renvoyee ni journalisee : elle
 * n'est lue que pour distinguer {@code TOO_LONG} de {@code TOO_SHORT}.
 */
public final class ValidationErrors {

    /** Nom de la propriete ajoutee au ProblemDetail. */
    public static final String PROPERTY = "errors";

    /** Contrainte -> code ; {@code @Size} et {@code @Length} sont traites a part (trop long / trop court). */
    private static final Map<Class<? extends Annotation>, ValidationErrorCode> CODES = Map.ofEntries(
            entry(NotNull.class, REQUIRED),
            entry(NotBlank.class, REQUIRED),
            entry(NotEmpty.class, REQUIRED),
            entry(Pattern.class, INVALID_FORMAT),
            entry(Email.class, INVALID_EMAIL),
            entry(ValidPhoneNumber.class, INVALID_PHONE),
            entry(ValidCountryCode.class, INVALID_COUNTRY),
            entry(ValidCurrencyCode.class, INVALID_CURRENCY),
            entry(ValidLocalizedText.class, INVALID_LOCALIZED_TEXT),
            entry(Min.class, OUT_OF_RANGE),
            entry(Max.class, OUT_OF_RANGE),
            entry(Positive.class, OUT_OF_RANGE),
            entry(PositiveOrZero.class, OUT_OF_RANGE),
            entry(DecimalMin.class, OUT_OF_RANGE),
            entry(DecimalMax.class, OUT_OF_RANGE),
            entry(Past.class, INVALID_DATE),
            entry(PastOrPresent.class, INVALID_DATE),
            entry(Future.class, INVALID_DATE),
            entry(FutureOrPresent.class, INVALID_DATE),
            entry(AssertTrue.class, INVALID),
            entry(AssertFalse.class, INVALID));

    private static final Set<Class<? extends Annotation>> LENGTHS = Set.of(Size.class, Length.class);

    /** Ordre stable : erreurs de l'objet entier d'abord, puis par champ et par code. */
    private static final Comparator<ValidationError> ORDER = Comparator
            .comparing(ValidationError::field, Comparator.nullsFirst(Comparator.naturalOrder()))
            .thenComparing(ValidationError::code);

    private ValidationErrors() {
    }

    /**
     * Erreurs d'un corps valide par {@code @Valid} ({@code MethodArgumentNotValidException}) : erreur de
     * propriete -> son chemin ({@code periodOrdered} pour un {@code @AssertTrue isPeriodOrdered()}),
     * erreur de l'objet (contrainte de classe) -> {@code field: null}.
     */
    public static List<ValidationError> of(Errors errors) {
        return of(errors, null);
    }

    /**
     * Erreurs de la validation des parametres ({@code HandlerMethodValidationException}) : un parametre
     * de requete ou de chemin prend son nom ; un corps valide garde les chemins de ses champs.
     */
    public static List<ValidationError> of(HandlerMethodValidationException exception) {
        List<ValidationError> result = new ArrayList<>();
        for (ParameterValidationResult parameter : exception.getParameterValidationResults()) {
            String name = parameterName(parameter);
            if (parameter instanceof ParameterErrors errors) {
                result.addAll(of(errors, name));
            } else {
                for (MessageSourceResolvable error : parameter.getResolvableErrors()) {
                    result.add(new ValidationError(name, codeOf(parameter, error)));
                }
            }
        }
        exception.getCrossParameterValidationResults().forEach(error -> result.add(new ValidationError(null, INVALID)));
        return sorted(result);
    }

    private static List<ValidationError> of(Errors errors, String globalField) {
        List<ValidationError> result = new ArrayList<>();
        errors.getFieldErrors().forEach(error -> result.add(new ValidationError(error.getField(), codeOf(error))));
        errors.getGlobalErrors().forEach(error -> result.add(new ValidationError(globalField, codeOf(error))));
        return sorted(result);
    }

    private static List<ValidationError> sorted(List<ValidationError> errors) {
        return errors.stream().distinct().sorted(ORDER).toList();
    }

    /** Erreur issue de Bean Validation : code selon l'annotation ; autre erreur (liaison) : INVALID. */
    private static ValidationErrorCode codeOf(ObjectError error) {
        return error.contains(ConstraintViolation.class) ? codeOf(error.unwrap(ConstraintViolation.class)) : INVALID;
    }

    private static ValidationErrorCode codeOf(ParameterValidationResult parameter, MessageSourceResolvable error) {
        try {
            return codeOf(parameter.unwrap(error, ConstraintViolation.class));
        } catch (IllegalArgumentException | ClassCastException notAViolation) {
            // Erreur qui ne vient pas d'une contrainte Bean Validation : code generique.
            return INVALID;
        }
    }

    static ValidationErrorCode codeOf(ConstraintViolation<?> violation) {
        Annotation constraint = violation.getConstraintDescriptor().getAnnotation();
        Class<? extends Annotation> type = constraint.annotationType();
        if (LENGTHS.contains(type)) {
            Object min = violation.getConstraintDescriptor().getAttributes().get("min");
            int size = sizeOf(violation.getInvalidValue());
            return min instanceof Integer minimum && size >= 0 && size < minimum ? TOO_SHORT : TOO_LONG;
        }
        return CODES.getOrDefault(type, INVALID);
    }

    /** Taille d'une valeur soumise a {@code @Size} ; -1 si elle ne se mesure pas. */
    private static int sizeOf(Object value) {
        return switch (value) {
            case CharSequence text -> text.length();
            case Collection<?> collection -> collection.size();
            case Map<?, ?> map -> map.size();
            case null -> -1;
            default -> value.getClass().isArray() ? Array.getLength(value) : -1;
        };
    }

    /**
     * Nom expose d'un parametre : celui de {@code @RequestParam}, {@code @PathVariable} ou
     * {@code @RequestHeader}, sinon le nom Java ; {@code null} pour le corps de la requete (ses erreurs
     * portent les chemins de ses champs). Un element de liste prend son indice ({@code ids[2]}) ; une cle
     * de map n'est jamais reprise (valeur envoyee par le client).
     */
    private static String parameterName(ParameterValidationResult result) {
        MethodParameter parameter = result.getMethodParameter();
        if (parameter.hasParameterAnnotation(RequestBody.class)) {
            return null;
        }
        String name = declaredName(parameter);
        Integer index = result.getContainerIndex();
        return index != null && name != null ? name + "[" + index + "]" : name;
    }

    private static String declaredName(MethodParameter parameter) {
        RequestParam requestParam = parameter.getParameterAnnotation(RequestParam.class);
        if (requestParam != null && !requestParam.name().isEmpty()) {
            return requestParam.name();
        }
        PathVariable pathVariable = parameter.getParameterAnnotation(PathVariable.class);
        if (pathVariable != null && !pathVariable.name().isEmpty()) {
            return pathVariable.name();
        }
        RequestHeader header = parameter.getParameterAnnotation(RequestHeader.class);
        if (header != null && !header.name().isEmpty()) {
            return header.name();
        }
        return parameter.getParameterName();
    }
}
