package ma.agencysuite.dataexchange.domain;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import java.util.UUID;

/**
 * Ce qu'une ligne double : des fiches existantes (identifiants) ou des lignes precedentes du fichier (numeros). Aucune
 * donnee personnelle : reste apres la purge. La cle enregistree {@code customers} date du lot 7a2.
 */
public record DuplicateOf(@JsonProperty("customers") List<UUID> records, List<Integer> rows) {
}
