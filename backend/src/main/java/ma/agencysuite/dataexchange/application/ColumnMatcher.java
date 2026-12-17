package ma.agencysuite.dataexchange.application;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import ma.agencysuite.dataexchange.domain.ImportEntityType;
import ma.agencysuite.dataexchange.domain.ImportField;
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

    private final Map<ImportEntityType, Map<String, ImportField>> known = new EnumMap<>(ImportEntityType.class);

    ColumnMatcher(MessageSource messages) {
        for (ImportEntityType type : ImportEntityType.values()) {
            Map<String, ImportField> titles = new HashMap<>();
            for (ImportField field : type.fields()) {
                for (SupportedLocale language : SupportedLocale.values()) {
                    titles.put(key(messages.getMessage(type.messagePrefix() + "column." + field.name(), null,
                            language.locale())), field);
                }
                titles.put(key(field.name()), field);
                field.aliases().forEach(alias -> titles.put(key(alias), field));
            }
            known.put(type, titles);
        }
    }

    static String key(String title) {
        return NOT_ALPHANUMERIC.matcher(SearchKeys.normalize(title)).replaceAll("");
    }

    /** Vrai si ce titre normalise est un titre du modele ou une variante courante. */
    boolean knows(ImportEntityType type, String key) {
        return known.get(type).containsKey(key);
    }

    List<String> propose(ImportEntityType type, List<String> titles, Map<String, String> remembered) {
        Set<ImportField> taken = new HashSet<>();
        List<String> proposed = new ArrayList<>(titles.size());
        for (String title : titles) {
            String key = key(title);
            // Champ memorise : null si la colonne etait ignoree ou si le champ n'existe plus
            ImportField field = remembered.containsKey(key) ? type.field(remembered.get(key)).orElse(null)
                    : known.get(type).get(key);
            proposed.add(field != null && taken.add(field) ? field.name() : ImportJob.IGNORED);
        }
        return proposed;
    }
}
