package ma.agencysuite.shared.web;

/**
 * Code stable d'une erreur de validation, renvoye dans {@code errors[].code} des 400
 * {@code validation-failed} : le frontend le traduit ({@code common.validation.<CODE>}). Jamais la
 * valeur recue, ni le message de Bean Validation, ni un nom de classe Java.
 */
public enum ValidationErrorCode {
    /** {@code @NotNull}, {@code @NotBlank}, {@code @NotEmpty}. */
    REQUIRED,
    /** {@code @Size}, {@code @Length} : valeur trop longue. */
    TOO_LONG,
    /** {@code @Size}, {@code @Length} : valeur trop courte. */
    TOO_SHORT,
    /** {@code @Pattern}. */
    INVALID_FORMAT,
    /** {@code @Email}. */
    INVALID_EMAIL,
    /** {@code @ValidPhoneNumber}. */
    INVALID_PHONE,
    /** {@code @ValidCountryCode}. */
    INVALID_COUNTRY,
    /** {@code @ValidCurrencyCode}. */
    INVALID_CURRENCY,
    /** {@code @ValidLocalizedText}. */
    INVALID_LOCALIZED_TEXT,
    /** {@code @Min}, {@code @Max}, {@code @Positive}, {@code @PositiveOrZero}, {@code @DecimalMin}, {@code @DecimalMax}. */
    OUT_OF_RANGE,
    /** {@code @Past}, {@code @PastOrPresent}, {@code @Future}, {@code @FutureOrPresent}. */
    INVALID_DATE,
    /** {@code @AssertTrue}, {@code @AssertFalse} et toute autre contrainte. */
    INVALID
}
