package ma.agencysuite.dataexchange.application;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.UUID;
import java.util.regex.Pattern;
import ma.agencysuite.crm.TravelerImportApi;
import ma.agencysuite.crm.TravelerImportApi.Identifiers;
import ma.agencysuite.crm.TravelerImportApi.TravelerImport;
import ma.agencysuite.dataexchange.domain.ImportEntityType;
import ma.agencysuite.dataexchange.domain.ImportField;
import ma.agencysuite.dataexchange.domain.RowIssue;
import ma.agencysuite.dataexchange.domain.TravelerCodes;
import ma.agencysuite.dataexchange.domain.TravelerImportField;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/**
 * Une ligne du fichier vers un voyageur a creer : sexe et nationalite vers leurs codes, date de naissance, zero de tete
 * des telephones, client de rattachement. Les regles des champs, dont {@code identity.read}, sont celles de crm.
 */
@Component
class TravelerRecordImporter implements RecordImporter {

    static final String INVALID_DATE_FORMAT = "invalid-date-format";
    static final String UNKNOWN_CUSTOMER = "unknown-customer";
    static final String CUSTOMER_ARCHIVED = "customer-archived";
    static final String AMBIGUOUS_CUSTOMER = "ambiguous-customer";

    private static final Pattern DAY_MONTH_YEAR = Pattern.compile("[0-9]{2}/[0-9]{2}/[0-9]{4}");
    private static final Pattern ISO_DATE = Pattern.compile("[0-9]{4}-[0-9]{2}-[0-9]{2}");
    private static final DateTimeFormatter DAY_FIRST =
            DateTimeFormatter.ofPattern("dd/MM/uuuu").withResolverStyle(ResolverStyle.STRICT);

    /** Champs de la requete de creation de crm vers les champs de l'import. */
    private static final Map<String, TravelerImportField> CRM_FIELDS = Map.ofEntries(
            Map.entry("lastName", TravelerImportField.LAST_NAME),
            Map.entry("firstName", TravelerImportField.FIRST_NAME),
            Map.entry("lastNameAr", TravelerImportField.LAST_NAME_AR),
            Map.entry("firstNameAr", TravelerImportField.FIRST_NAME_AR),
            Map.entry("gender", TravelerImportField.GENDER), Map.entry("birthDate", TravelerImportField.BIRTH_DATE),
            Map.entry("birthPlace", TravelerImportField.BIRTH_PLACE),
            Map.entry("nationality", TravelerImportField.NATIONALITY), Map.entry("email", TravelerImportField.EMAIL),
            Map.entry("phone", TravelerImportField.PHONE), Map.entry("dietary", TravelerImportField.DIETARY),
            Map.entry("emergencyContactName", TravelerImportField.EMERGENCY_CONTACT_NAME),
            Map.entry("emergencyContactPhone", TravelerImportField.EMERGENCY_CONTACT_PHONE),
            Map.entry("notes", TravelerImportField.NOTES), Map.entry("customerIds", TravelerImportField.CUSTOMER));

    private final TravelerImportApi travelers;
    private final Map<String, String> genders;
    private final Map<String, String> nationalities = RowValues.countries();

    TravelerRecordImporter(TravelerImportApi travelers, MessageSource messages) {
        this.travelers = travelers;
        this.genders = RowValues.labels(messages, "import.traveler.gender.", TravelerCodes.GENDERS);
        RowValues.label(genders, "F", "FEMALE");
        RowValues.label(genders, "M", "MALE");
        RowValues.label(genders, "H", "MALE");
        for (String code : Locale.getISOCountries()) {
            try {
                RowValues.label(nationalities, Locale.of("", code).getISO3Country(), code);
            } catch (MissingResourceException e) {
                // Pays sans code alpha-3 connu de Java : reconnu par ses deux lettres et son nom
            }
        }
    }

    @Override
    public ImportEntityType type() {
        return ImportEntityType.TRAVELER;
    }

    @Override
    public Prepared prepare(Map<String, String> values, UUID importer, List<RowIssue> cellErrors) {
        List<RowIssue> errors = new ArrayList<>(cellErrors);
        List<RowIssue> warnings = new ArrayList<>();
        String gender = RowValues.code(values, TravelerImportField.GENDER, genders, RowValues.UNKNOWN_VALUE, errors);
        String nationality = RowValues.code(values, TravelerImportField.NATIONALITY, nationalities, "INVALID_COUNTRY",
                errors);
        LocalDate birthDate = date(values, errors);

        TravelerImport traveler = new TravelerImport(value(values, TravelerImportField.LAST_NAME),
                value(values, TravelerImportField.FIRST_NAME), value(values, TravelerImportField.LAST_NAME_AR),
                value(values, TravelerImportField.FIRST_NAME_AR), gender, birthDate,
                value(values, TravelerImportField.BIRTH_PLACE), nationality,
                value(values, TravelerImportField.EMAIL),
                RowValues.phone(values, TravelerImportField.PHONE, warnings),
                value(values, TravelerImportField.DIETARY),
                value(values, TravelerImportField.EMERGENCY_CONTACT_NAME),
                RowValues.phone(values, TravelerImportField.EMERGENCY_CONTACT_PHONE, warnings),
                value(values, TravelerImportField.NOTES), customer(values, errors));

        TravelerImportApi.Check check = travelers.validate(traveler);
        check.errors().forEach(error -> RowValues.add(errors, fieldOf(error.field()), error.code()));
        Identifiers identifiers = check.identifiers();
        // Le nom seul n'est pas un critere : il faut aussi la date de naissance
        String nameAndBirthDate = identifiers.birthDate() == null ? null
                : identifiers.nameKey() + '|' + identifiers.birthDate();
        List<String> keys = errors.isEmpty()
                ? RowValues.keys("name", nameAndBirthDate, "email", identifiers.email(), "phone", identifiers.phone())
                : List.of();
        return new Prepared(errors, warnings, keys,
                () -> travelers.findDuplicates(identifiers).stream().map(TravelerImportApi.Match::id).toList(),
                force -> create(traveler, force));
    }

    /** Texte en jour/mois/annee ou annee-mois-jour seulement : aucun autre format n'est devine. */
    private static LocalDate date(Map<String, String> values, List<RowIssue> errors) {
        String value = value(values, TravelerImportField.BIRTH_DATE);
        if (value == null) {
            return null;
        }
        try {
            if (DAY_MONTH_YEAR.matcher(value).matches()) {
                return LocalDate.parse(value, DAY_FIRST);
            }
            if (ISO_DATE.matcher(value).matches()) {
                return LocalDate.parse(value);
            }
        } catch (DateTimeParseException e) {
            // Jour ou mois hors limites : meme erreur
        }
        errors.add(new RowIssue(TravelerImportField.BIRTH_DATE.name(), INVALID_DATE_FORMAT));
        return null;
    }

    private UUID customer(Map<String, String> values, List<RowIssue> errors) {
        String value = value(values, TravelerImportField.CUSTOMER);
        if (value == null) {
            return null;
        }
        return switch (travelers.findCustomer(value)) {
            case TravelerImportApi.Found found -> found.id();
            case TravelerImportApi.Unknown unknown -> refuse(errors, UNKNOWN_CUSTOMER);
            case TravelerImportApi.Archived archived -> refuse(errors, CUSTOMER_ARCHIVED);
            case TravelerImportApi.Ambiguous ambiguous -> refuse(errors, AMBIGUOUS_CUSTOMER);
        };
    }

    private static UUID refuse(List<RowIssue> errors, String code) {
        errors.add(new RowIssue(TravelerImportField.CUSTOMER.name(), code));
        return null;
    }

    private Outcome create(TravelerImport traveler, boolean force) {
        return switch (travelers.create(traveler, force)) {
            case TravelerImportApi.Created created -> new Imported(created.id());
            case TravelerImportApi.Duplicate duplicate ->
                new Refused(List.of(new RowIssue(null, POSSIBLE_DUPLICATE)));
            case TravelerImportApi.Rejected rejected -> new Refused(rejected.errors().stream()
                    .map(error -> {
                        ImportField field = fieldOf(error.field());
                        return new RowIssue(field == null ? null : field.name(), error.code());
                    })
                    .toList());
        };
    }

    @Override
    public List<ExistingRecord> records(Collection<UUID> ids) {
        return travelers.findByIds(ids).stream().map(match -> new ExistingRecord(match.id(), match.name())).toList();
    }

    @Override
    public Map<ImportField, List<String>> dropDowns() {
        return Map.of(TravelerImportField.GENDER,
                TravelerCodes.GENDERS.stream().map(code -> "import.traveler.gender." + code).toList());
    }

    private static String value(Map<String, String> values, TravelerImportField field) {
        return RowValues.value(values, field);
    }

    private static TravelerImportField fieldOf(String crmField) {
        return crmField == null ? null : CRM_FIELDS.get(crmField);
    }
}
