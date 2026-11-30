package ma.agencysuite.shared.web;

import jakarta.validation.Constraint;
import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;
import jakarta.validation.Payload;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Negative;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.time.LocalDate;
import java.util.List;
import ma.agencysuite.shared.contact.ValidCountryCode;
import ma.agencysuite.shared.contact.ValidPhoneNumber;
import ma.agencysuite.shared.i18n.LocalizedText;
import ma.agencysuite.shared.i18n.ValidLocalizedText;
import ma.agencysuite.shared.money.MoneyJson;
import ma.agencysuite.shared.money.ValidCurrencyCode;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * TESTS UNIQUEMENT : une contrainte de chaque sorte, pour verifier la liste {@code errors} des 400
 * {@code validation-failed} (corps et parametres).
 */
@RestController
@RequestMapping("/api/v1/test/validation-probes")
class ValidationProbeController {

    @PostMapping
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void create(@Valid @RequestBody Probe probe) {
        // Rien a faire : seule la validation compte.
    }

    @GetMapping
    String search(@RequestParam(required = false) @Size(max = 5) String q,
            @RequestParam(name = "size", required = false) @Min(1) @Max(100) Integer pageSize) {
        return "ok";
    }

    /** Corps de test ; tous les champs sont facultatifs sauf {@code title}. */
    @ClassRule
    record Probe(
            @NotBlank String title,
            @Size(min = 2, max = 5) String code,
            @Pattern(regexp = "\\d{15}") String ice,
            @Email String email,
            @ValidPhoneNumber String phone,
            @ValidCountryCode String country,
            @ValidCurrencyCode String currency,
            @ValidLocalizedText(max = 5) LocalizedText label,
            @Min(1) @Max(9) Integer count,
            @PastOrPresent LocalDate birthDate,
            @Negative Integer negative,
            @Valid MoneyJson purchase,
            @Valid Names name,
            @Valid List<Contact> contacts,
            LocalDate validFrom,
            LocalDate validTo,
            Boolean classError) {

        /** Comme les tarifs : propriete {@code periodOrdered}. */
        @AssertTrue
        boolean isPeriodOrdered() {
            return validFrom == null || validTo == null || !validTo.isBefore(validFrom);
        }
    }

    record Names(@Size(max = 5) String fr) {
    }

    record Contact(@Email String email) {
    }

    /** Contrainte de classe : erreur sur l'objet entier ({@code field: null}). */
    @Constraint(validatedBy = ClassRule.Validator.class)
    @Target(ElementType.TYPE)
    @Retention(RetentionPolicy.RUNTIME)
    @interface ClassRule {

        String message() default "regle de classe";

        Class<?>[] groups() default {};

        Class<? extends Payload>[] payload() default {};

        class Validator implements ConstraintValidator<ClassRule, Probe> {

            @Override
            public boolean isValid(Probe probe, ConstraintValidatorContext context) {
                return probe == null || !Boolean.TRUE.equals(probe.classError());
            }
        }
    }
}
