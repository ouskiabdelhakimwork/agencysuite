package ma.agencysuite.shared.tasks;

import java.time.Clock;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;
import ma.agencysuite.shared.tenant.TenantContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * File de tâches différées dans PostgreSQL (ADR-10) : point d'entrée des autres modules.
 *
 * <p><b>Enregistrement dans la transaction de l'appelant</b> ({@link Propagation#MANDATORY}) : la tâche existe si et
 * seulement si la donnée qui la déclenche est enregistrée. Une transaction annulée ne laisse aucune tâche ; un appel
 * hors transaction est refusé ({@code IllegalTransactionStateException}).
 *
 * <p>L'agence est <b>toujours</b> celle du périmètre courant ({@link TenantContext}), jamais un paramètre : hors
 * périmètre d'agence (périmètre plateforme ou aucun), l'appel est refusé ({@link IllegalStateException}), car toute
 * tâche appartient à une agence.
 *
 * <p>Le traitement est assuré par les {@link TaskHandler} (un par type), exécutés dans le périmètre de l'agence de
 * la tâche, avec l'acteur {@code SYSTEM}, par {@code TaskRunner}.
 */
@Service
public class TaskQueue {

    private static final Pattern TYPE = Pattern.compile("[A-Z][A-Z0-9_]{0,49}");

    private final BackgroundTaskRepository tasks;
    private final TaskProperties properties;
    private final Clock clock;

    TaskQueue(BackgroundTaskRepository tasks, TaskProperties properties, Clock clock) {
        this.tasks = tasks;
        this.properties = properties;
        this.clock = clock;
    }

    /**
     * Enregistre une tâche à exécuter dès que possible, dans la transaction de l'appelant.
     *
     * <p><b>Charge utile : des identifiants et des codes seulement</b> (par exemple {@code {"fileId": "…"}}). Jamais un
     * nom, un e-mail, un numéro, un téléphone, un nom de fichier : elle est stockée en clair. Le gestionnaire relit la
     * donnée à traiter par son identifiant, dans le périmètre de l'agence. Voir {@link TaskPayloads}.
     *
     * @param type code du type de tâche (majuscules, chiffres, soulignés, 50 au plus), par exemple {@code FILE_SCAN}
     * @return l'identifiant de la tâche
     * @throws InvalidTaskPayloadException si le type ou la charge utile est refusé
     * @throws IllegalStateException hors périmètre d'agence
     * @throws org.springframework.transaction.IllegalTransactionStateException sans transaction en cours
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID enqueue(String type, Map<String, Object> payload) {
        if (type == null || !TYPE.matcher(type).matches()) {
            throw new InvalidTaskPayloadException("type refuse (majuscules, chiffres et soulignes, 50 au plus)");
        }
        TaskPayloads.validate(payload);
        // Hibernate remplit agency_id depuis le perimetre ; en perimetre plateforme il y mettrait l'identifiant
        // fictif de la plateforme : on refuse avant.
        TenantContext.requireAgency();
        BackgroundTask task = new BackgroundTask(type, payload, properties.maxAttempts(), clock.instant());
        return tasks.save(task).getId();
    }
}
