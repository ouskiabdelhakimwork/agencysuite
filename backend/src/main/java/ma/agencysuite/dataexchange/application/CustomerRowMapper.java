package ma.agencysuite.dataexchange.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import ma.agencysuite.crm.CustomerImportApi;
import ma.agencysuite.crm.CustomerImportApi.CustomerImport;
import ma.agencysuite.crm.CustomerImportApi.Identifiers;
import ma.agencysuite.dataexchange.domain.CustomerCodes;
import ma.agencysuite.dataexchange.domain.CustomerImportField;
import ma.agencysuite.dataexchange.domain.RowIssue;
import ma.agencysuite.iam.IamApi;
import ma.agencysuite.shared.document.FileNames;
import ma.agencysuite.shared.i18n.SupportedLocale;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/**
 * Une ligne du fichier vers un client a creer : caracteres refuses, libelles des listes et noms de pays vers leurs
 * codes, zero de tete du telephone, responsable. Les regles des champs sont celles de crm.
 */
@Component
class CustomerRowMapper {

    static final String INVALID_CHARACTERS = "invalid-characters";
    static final String UNKNOWN_VALUE = "unknown-value";
    static final String UNKNOWN_OWNER = "unknown-owner";
    static final String PHONE_ZERO_RESTORED = "phone-leading-zero-restored";

    /** Numero marocain dont Excel a retire le zero : 9 chiffres commencant par 5, 6 ou 7. */
    private static final Pattern PHONE_WITHOUT_ZERO = Pattern.compile("[567][0-9]{8}");

    /** Champs de la requete de creation de crm vers les champs de l'import. */
    private static final Map<String, CustomerImportField> CRM_FIELDS = Map.ofEntries(
            Map.entry("type", CustomerImportField.TYPE), Map.entry("name", CustomerImportField.NAME),
            Map.entry("ice", CustomerImportField.ICE), Map.entry("ifNumber", CustomerImportField.IF_NUMBER),
            Map.entry("rc", CustomerImportField.RC), Map.entry("email", CustomerImportField.EMAIL),
            Map.entry("phone", CustomerImportField.PHONE), Map.entry("addressLine", CustomerImportField.ADDRESS),
            Map.entry("city", CustomerImportField.CITY), Map.entry("country", CustomerImportField.COUNTRY),
            Map.entry("preferredLocale", CustomerImportField.PREFERRED_LOCALE),
            Map.entry("sector", CustomerImportField.SECTOR), Map.entry("source", CustomerImportField.SOURCE),
            Map.entry("ownerUserId", CustomerImportField.OWNER_EMAIL), Map.entry("notes", CustomerImportField.NOTES));

    /** Ligne preparee : ce qui sera envoye a crm, les identifiants normalises, et ce qui ne va pas. */
    record Prepared(CustomerImport customer, Identifiers identifiers, List<RowIssue> errors,
            List<RowIssue> warnings) {
    }

    private final CustomerImportApi customers;
    private final IamApi iam;
    private final Map<String, String> types = new HashMap<>();
    private final Map<String, String> sources = new HashMap<>();
    private final Map<String, String> languages = new HashMap<>();
    private final Map<String, String> countries = new HashMap<>();

    CustomerRowMapper(CustomerImportApi customers, IamApi iam, MessageSource messages) {
        this.customers = customers;
        this.iam = iam;
        for (SupportedLocale language : SupportedLocale.values()) {
            Locale locale = language.locale();
            for (String code : CustomerCodes.TYPES) {
                add(types, messages.getMessage("import.customer.type." + code, null, locale), code);
            }
            for (String code : CustomerCodes.SOURCES) {
                add(sources, messages.getMessage("import.customer.source." + code, null, locale), code);
            }
            for (SupportedLocale named : SupportedLocale.values()) {
                String code = named.locale().getLanguage();
                add(languages, Locale.of(code).getDisplayLanguage(locale), code);
            }
            for (String code : Locale.getISOCountries()) {
                add(countries, Locale.of("", code).getDisplayCountry(locale), code);
            }
        }
        CustomerCodes.TYPES.forEach(code -> add(types, code, code));
        CustomerCodes.SOURCES.forEach(code -> add(sources, code, code));
        for (SupportedLocale language : SupportedLocale.values()) {
            add(languages, language.locale().getLanguage(), language.locale().getLanguage());
        }
        for (String code : Locale.getISOCountries()) {
            add(countries, code, code);
        }
    }

    private static void add(Map<String, String> target, String label, String code) {
        target.put(ColumnMatcher.key(label), code);
    }

    /**
     * Valeurs d'une ligne, par champ, telles qu'elles sont gardees pour l'apercu : texte nettoye. Les caracteres de
     * controle et d'inversion du sens du texte sont signales, puis retires.
     */
    Map<String, String> clean(Map<CustomerImportField, String> cells, List<RowIssue> errors) {
        Map<String, String> values = new HashMap<>();
        cells.forEach((field, raw) -> {
            boolean multiline = field == CustomerImportField.NOTES;
            if (raw.codePoints().anyMatch(c -> FileNames.isBidiSpoofing(c)
                    || Character.isISOControl(c) && !(multiline && (c == '\n' || c == '\r' || c == '\t')))) {
                errors.add(new RowIssue(field.name(), INVALID_CHARACTERS));
            }
            String value = multiline ? stripUnwanted(raw) : CellText.clean(raw, Integer.MAX_VALUE);
            if (!value.isEmpty()) {
                values.put(field.name(), value);
            }
        });
        return values;
    }

    private static String stripUnwanted(String raw) {
        StringBuilder out = new StringBuilder();
        raw.replace("\r\n", "\n").replace('\r', '\n').codePoints()
                .filter(c -> !FileNames.isBidiSpoofing(c) && (c == '\n' || c == '\t' || !Character.isISOControl(c)))
                .forEach(out::appendCodePoint);
        return out.toString().strip();
    }

    /**
     * @param values valeurs gardees ({@link #clean})
     * @param importer auteur de l'import, responsable si la cellule est vide
     * @param cellErrors erreurs deja trouvees sur les cellules
     */
    Prepared prepare(Map<String, String> values, UUID importer, List<RowIssue> cellErrors) {
        List<RowIssue> errors = new ArrayList<>(cellErrors);
        List<RowIssue> warnings = new ArrayList<>();
        String type = code(values, CustomerImportField.TYPE, types, UNKNOWN_VALUE, errors);
        String source = code(values, CustomerImportField.SOURCE, sources, UNKNOWN_VALUE, errors);
        String language = code(values, CustomerImportField.PREFERRED_LOCALE, languages, UNKNOWN_VALUE, errors);
        String country = code(values, CustomerImportField.COUNTRY, countries, "INVALID_COUNTRY", errors);

        String phone = value(values, CustomerImportField.PHONE);
        if (phone != null && PHONE_WITHOUT_ZERO.matcher(phone).matches()) {
            phone = "0" + phone;
            warnings.add(new RowIssue(CustomerImportField.PHONE.name(), PHONE_ZERO_RESTORED));
        }

        UUID owner = importer;
        String ownerEmail = value(values, CustomerImportField.OWNER_EMAIL);
        if (ownerEmail != null) {
            owner = iam.findAssignableMemberByEmail(ownerEmail).orElse(null);
            if (owner == null) {
                errors.add(new RowIssue(CustomerImportField.OWNER_EMAIL.name(), UNKNOWN_OWNER));
            }
        }

        CustomerImport customer = new CustomerImport(type, value(values, CustomerImportField.NAME),
                value(values, CustomerImportField.ICE), value(values, CustomerImportField.IF_NUMBER),
                value(values, CustomerImportField.RC), value(values, CustomerImportField.EMAIL), phone,
                value(values, CustomerImportField.ADDRESS), value(values, CustomerImportField.CITY), country,
                language, value(values, CustomerImportField.SECTOR), source, owner,
                value(values, CustomerImportField.NOTES));

        CustomerImportApi.Check check = customers.validate(customer);
        for (CustomerImportApi.FieldError error : check.errors()) {
            CustomerImportField field = fieldOf(error.field());
            String name = field == null ? null : field.name();
            // Une seule erreur par champ : la premiere dit deja pourquoi la valeur est refusee
            if (name == null || errors.stream().noneMatch(found -> name.equals(found.field()))) {
                errors.add(new RowIssue(name, error.code()));
            }
        }
        return new Prepared(customer, check.identifiers(), errors, warnings);
    }

    /** Champ de l'import correspondant a un champ de la requete de creation, ou {@code null}. */
    static CustomerImportField fieldOf(String crmField) {
        return crmField == null ? null : CRM_FIELDS.get(crmField);
    }

    private static String value(Map<String, String> values, CustomerImportField field) {
        return values.get(field.name());
    }

    private static String code(Map<String, String> values, CustomerImportField field, Map<String, String> known,
            String error, List<RowIssue> errors) {
        String value = value(values, field);
        if (value == null) {
            return null;
        }
        String code = known.get(ColumnMatcher.key(value));
        if (code == null) {
            errors.add(new RowIssue(field.name(), error));
        }
        return code;
    }
}
