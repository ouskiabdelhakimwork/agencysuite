package ma.agencysuite.dataexchange.application;

import static ma.agencysuite.dataexchange.domain.ImportEntityType.CUSTOMER;
import static ma.agencysuite.dataexchange.domain.ImportEntityType.TRAVELER;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import ma.agencysuite.dataexchange.domain.CustomerImportField;
import ma.agencysuite.dataexchange.domain.TravelerImportField;
import ma.agencysuite.shared.i18n.SupportedLocale;
import org.junit.jupiter.api.Test;
import org.springframework.context.support.ResourceBundleMessageSource;

/** Correspondance proposee des colonnes et nettoyage des textes affiches. */
class ColumnMatcherTest {

    private final ResourceBundleMessageSource messages = messages();
    private final ColumnMatcher matcher = new ColumnMatcher(messages);

    private static ResourceBundleMessageSource messages() {
        ResourceBundleMessageSource source = new ResourceBundleMessageSource();
        source.setBasename("i18n/messages");
        source.setDefaultEncoding("UTF-8");
        source.setFallbackToSystemLocale(false);
        return source;
    }

    @Test
    void theTitlesOfTheTemplateAreRecognizedInTheThreeLanguages() {
        List<String> fields = Arrays.stream(CustomerImportField.values()).map(Enum::name).toList();
        for (SupportedLocale language : SupportedLocale.values()) {
            List<String> titles = fields.stream()
                    .map(f -> messages.getMessage("import.customer.column." + f, null, language.locale()))
                    .toList();

            assertThat(matcher.propose(CUSTOMER, titles, Map.of())).isEqualTo(fields);
        }
    }

    @Test
    void theTitlesOfTheTravelerTemplateAreRecognizedInTheThreeLanguages() {
        List<String> fields = Arrays.stream(TravelerImportField.values()).map(Enum::name).toList();
        for (SupportedLocale language : SupportedLocale.values()) {
            List<String> titles = fields.stream()
                    .map(f -> messages.getMessage("import.traveler.column." + f, null, language.locale()))
                    .toList();

            assertThat(matcher.propose(TRAVELER, titles, Map.of())).isEqualTo(fields);
        }
    }

    @Test
    void accentsCaseAndPunctuationAreIgnoredAndAFieldIsTakenOnce() {
        assertThat(matcher.propose(CUSTOMER, List.of("  TÉLÉPHONE * ", "Gsm", "E mail", "inconnue"), Map.of()))
                .containsExactly("PHONE", "IGNORE", "EMAIL", "IGNORE");
    }

    @Test
    void theRememberedMappingWins() {
        Map<String, String> remembered = Map.of("nom", "SECTOR", "ville", "IGNORE");

        assertThat(matcher.propose(CUSTOMER, List.of("Nom", "Ville"), remembered))
                .containsExactly("SECTOR", "IGNORE");
    }

    @Test
    void displayedTextLosesControlAndDirectionCharacters() {
        assertThat(CellText.clean("  a‮b\t\n c\u0000  ", 100)).isEqualTo("ab c");
        assertThat(CellText.clean("abcdef", 3)).isEqualTo("abc");
    }
}
