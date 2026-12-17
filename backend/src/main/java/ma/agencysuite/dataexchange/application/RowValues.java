package ma.agencysuite.dataexchange.application;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import ma.agencysuite.dataexchange.domain.ImportField;
import ma.agencysuite.dataexchange.domain.RowIssue;
import ma.agencysuite.shared.document.FileNames;
import ma.agencysuite.shared.i18n.SupportedLocale;
import org.springframework.context.MessageSource;

/** Traitement des valeurs d'une ligne, commun aux types de fiches. */
final class RowValues {

    static final String INVALID_CHARACTERS = "invalid-characters";
    static final String UNKNOWN_VALUE = "unknown-value";
    static final String PHONE_ZERO_RESTORED = "phone-leading-zero-restored";

    /** Numero marocain dont Excel a retire le zero : 9 chiffres commencant par 5, 6 ou 7. */
    private static final Pattern PHONE_WITHOUT_ZERO = Pattern.compile("[567][0-9]{8}");

    private RowValues() {
    }

    /**
     * Valeurs d'une ligne, par champ, telles qu'elles sont gardees pour l'apercu : texte nettoye, date ISO pour une
     * cellule au format date, quel que soit le champ (comme les exemples de colonnes). Les caracteres de controle et
     * d'inversion du sens du texte sont signales, puis retires.
     */
    static Map<String, String> clean(Map<ImportField, String> cells, Map<ImportField, LocalDate> dates,
            List<RowIssue> errors) {
        Map<String, String> values = new HashMap<>();
        cells.forEach((field, raw) -> {
            if (dates.containsKey(field)) {
                values.put(field.name(), dates.get(field).toString());
                return;
            }
            boolean multiline = field.multiline();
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

    static String value(Map<String, String> values, ImportField field) {
        return values.get(field.name());
    }

    /** Code d'une valeur a liste, ou erreur sur le champ. */
    static String code(Map<String, String> values, ImportField field, Map<String, String> known, String error,
            List<RowIssue> errors) {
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

    /** Telephone, avec son zero de tete rendu (avertissement). */
    static String phone(Map<String, String> values, ImportField field, List<RowIssue> warnings) {
        String phone = value(values, field);
        if (phone != null && PHONE_WITHOUT_ZERO.matcher(phone).matches()) {
            warnings.add(new RowIssue(field.name(), PHONE_ZERO_RESTORED));
            return "0" + phone;
        }
        return phone;
    }

    /** Ajoute un libelle reconnu ; la comparaison ignore accents, casse et ponctuation. */
    static void label(Map<String, String> known, String label, String code) {
        known.put(ColumnMatcher.key(label), code);
    }

    /** Pays par code alpha-2 ou par nom en francais, anglais ou arabe (noms fournis par Java). */
    static Map<String, String> countries() {
        Map<String, String> countries = new HashMap<>();
        for (SupportedLocale language : SupportedLocale.values()) {
            for (String code : Locale.getISOCountries()) {
                label(countries, Locale.of("", code).getDisplayCountry(language.locale()), code);
            }
        }
        for (String code : Locale.getISOCountries()) {
            label(countries, code, code);
        }
        return countries;
    }

    /** Libelles d'une liste dans les trois langues, et ses codes. */
    static Map<String, String> labels(MessageSource messages, String keyPrefix, List<String> codes) {
        Map<String, String> known = new HashMap<>();
        for (SupportedLocale language : SupportedLocale.values()) {
            for (String code : codes) {
                label(known, messages.getMessage(keyPrefix + code, null, language.locale()), code);
            }
        }
        codes.forEach(code -> label(known, code, code));
        return known;
    }

    /** Erreurs de saisie ajoutees a celles des cellules : une seule par champ, la premiere dit deja pourquoi. */
    static void add(List<RowIssue> errors, ImportField field, String code) {
        String name = field == null ? null : field.name();
        if (name == null || errors.stream().noneMatch(found -> name.equals(found.field()))) {
            errors.add(new RowIssue(name, code));
        }
    }

    static List<String> keys(String... namesAndValues) {
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < namesAndValues.length; i += 2) {
            if (namesAndValues[i + 1] != null) {
                keys.add(namesAndValues[i] + ':' + namesAndValues[i + 1]);
            }
        }
        return keys;
    }
}
