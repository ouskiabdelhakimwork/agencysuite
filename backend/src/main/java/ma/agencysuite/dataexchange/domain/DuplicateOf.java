package ma.agencysuite.dataexchange.domain;

import java.util.List;
import java.util.UUID;

/**
 * Ce qu'une ligne double : des fiches existantes (identifiants) ou des lignes precedentes du fichier (numeros). Aucune
 * donnee personnelle : reste apres la purge.
 */
public record DuplicateOf(List<UUID> customers, List<Integer> rows) {
}
