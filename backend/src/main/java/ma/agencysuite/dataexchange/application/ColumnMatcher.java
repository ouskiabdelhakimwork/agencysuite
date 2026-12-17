package ma.agencysuite.dataexchange.application;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import ma.agencysuite.dataexchange.domain.CustomerImportField;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.shared.i18n.SupportedLocale;
import ma.agencysuite.shared.text.SearchKeys;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Component;

/**
 * Correspondance proposee : d'abord celle memorisee par l'agence, sinon les titres du modele dans les trois langues et
 * des variantes courantes, compares sans accents, casse ni ponctuation. Colonne inconnue, ou champ deja pris : ignoree.
 */
@Component
class ColumnMatcher {

    private static final Pattern NOT_ALPHANUMERIC = Pattern.compile("[^\\p{L}\\p{N}]+");

    private final Map<String, CustomerImportField> known = new HashMap<>();

    ColumnMatcher(MessageSource messages) {
        for (CustomerImportField field : CustomerImportField.values()) {
            for (SupportedLocale language : SupportedLocale.values()) {
                known.put(key(messages.getMessage("import.customer.column." + field.name(), null, language.locale())),
                        field);
            }
            known.put(key(field.name()), field);
            field.aliases().forEach(alias -> known.put(key(alias), field));
        }
    }

    static String key(String title) {
        return NOT_ALPHANUMERIC.matcher(SearchKeys.normalize(title)).replaceAll("");
    }

    /** Vrai si ce titre normalise est un titre du modele ou une variante courante. */
    boolean knows(String key) {
        return known.containsKey(key);
    }

    List<String> propose(List<String> titles, Map<String, String> remembered) {
        Set<CustomerImportField> taken = EnumSet.noneOf(CustomerImportField.class);
        List<String> proposed = new ArrayList<>(titles.size());
        for (String title : titles) {
            String key = key(title);
            CustomerImportField field = remembered.containsKey(key) ? fieldNamed(remembered.get(key))
                    : known.get(key);
            proposed.add(field != null && taken.add(field) ? field.name() : ImportJob.IGNORED);
        }
        return proposed;
    }

    /** Champ memorise ; {@code null} si la colonne etait ignoree ou si le champ n'existe plus. */
    private static CustomerImportField fieldNamed(String name) {
        for (CustomerImportField field : CustomerImportField.values()) {
            if (field.name().equals(name)) {
                return field;
            }
        }
        return null;
    }
}
