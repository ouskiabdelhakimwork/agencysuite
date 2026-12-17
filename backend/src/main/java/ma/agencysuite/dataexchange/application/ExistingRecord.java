package ma.agencysuite.dataexchange.application;

import java.util.UUID;

/** Fiche existante qu'une ligne double : identifiant et nom seulement (jamais de date de naissance). */
public record ExistingRecord(UUID id, String name) {
}
