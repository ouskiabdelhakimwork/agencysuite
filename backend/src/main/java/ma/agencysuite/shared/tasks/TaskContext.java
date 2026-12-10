package ma.agencysuite.shared.tasks;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import ma.agencysuite.shared.tenant.AgencyId;

/**
 * Ce que reçoit un {@link TaskHandler}.
 *
 * @param taskId identifiant de la tâche
 * @param agencyId agence de la tâche (c'est aussi le périmètre courant pendant l'exécution)
 * @param type type de la tâche
 * @param payload charge utile : identifiants et codes seulement
 * @param attempt numéro de cette tentative, à partir de 1
 */
public record TaskContext(UUID taskId, AgencyId agencyId, String type, Map<String, Object> payload, int attempt) {

    public TaskContext {
        Objects.requireNonNull(taskId, "taskId");
        Objects.requireNonNull(agencyId, "agencyId");
        Objects.requireNonNull(type, "type");
        payload = Map.copyOf(Objects.requireNonNull(payload, "payload"));
    }

    /** Identifiant (UUID) lu dans la charge utile ; erreur si la clé est absente ou n'est pas un UUID. */
    public UUID uuid(String key) {
        Object value = payload.get(key);
        if (value instanceof String text) {
            return UUID.fromString(text);
        }
        throw new IllegalStateException("Charge utile sans identifiant \"" + key + "\"");
    }
}
