package ma.agencysuite.shared.tasks;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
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
     * Durée maximale, <b>au pire</b>, d'une tâche enregistrée avec {@code maxAttempts} tentatives, de son enregistrement à
     * son échec définitif : les délais de reprise ({@link RetryPolicy}, part aléatoire au maximum), plus pour chaque
     * tentative un bail entier ({@code agencysuite.tasks.lease}, cas d'une instance arrêtée en cours de route) et un
     * intervalle de prise en charge. Au-delà de cette durée, une tâche est forcément terminée ({@code DONE} ou
     * {@code FAILED}) : un enregistrement qu'elle devait faire aboutir et qui n'a pas abouti est perdu (maintenance des
     * fichiers : analyses perdues).
     *
     * @throws IllegalArgumentException si {@code maxAttempts} est hors de 1 à 100
     */
    public Duration maxDuration(int maxAttempts) {
        if (maxAttempts < TaskProperties.MIN_ATTEMPTS || maxAttempts > TaskProperties.MAX_ATTEMPTS) {
            throw new IllegalArgumentException("Le nombre de tentatives doit etre de " + TaskProperties.MIN_ATTEMPTS
                    + " a " + TaskProperties.MAX_ATTEMPTS);
        }
        return RetryPolicy.longestTotalDelay(RetryPolicy.DEFAULT_DELAYS, RetryPolicy.DEFAULT_JITTER, maxAttempts)
                .plus(properties.lease().plus(properties.pollInterval()).multipliedBy(maxAttempts));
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
        return enqueue(type, payload, properties.maxAttempts());
    }

    /**
     * Comme {@link #enqueue(String, Map)}, avec un nombre de tentatives propre à ce type de tâche (par exemple une
     * analyse antivirus, qui doit survivre à une indisponibilité de plusieurs heures de l'antivirus) au lieu de la
     * valeur générale {@code agencysuite.tasks.max-attempts}. Les délais entre tentatives sont ceux de la file
     * ({@link RetryPolicy}) : à partir de la cinquième reprise, 2 heures chacune.
     *
     * @param maxAttempts nombre de tentatives avant {@code FAILED}, de 1 à 100 (mêmes bornes que le réglage général)
     * @throws IllegalArgumentException si {@code maxAttempts} est hors de 1 à 100
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID enqueue(String type, Map<String, Object> payload, int maxAttempts) {
        return enqueueAt(type, payload, maxAttempts, clock.instant());
    }

    /**
     * Comme {@link #enqueue(String, Map, int)}, pour une tâche <b>programmée</b> : elle n'est pas prise en charge avant
     * {@code runAfter} (colonne {@code run_after}, déjà respectée par la prise en charge). Un instant passé vaut « dès
     * que possible ». Mêmes règles de transaction, de périmètre et de charge utile.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public UUID enqueueAt(String type, Map<String, Object> payload, int maxAttempts, Instant runAfter) {
        Objects.requireNonNull(runAfter, "runAfter");
        if (type == null || !TYPE.matcher(type).matches()) {
            throw new InvalidTaskPayloadException("type refuse (majuscules, chiffres et soulignes, 50 au plus)");
        }
        TaskPayloads.validate(payload);
        if (maxAttempts < TaskProperties.MIN_ATTEMPTS || maxAttempts > TaskProperties.MAX_ATTEMPTS) {
            throw new IllegalArgumentException("Le nombre de tentatives doit etre de " + TaskProperties.MIN_ATTEMPTS
                    + " a " + TaskProperties.MAX_ATTEMPTS);
        }
        // Hibernate remplit agency_id depuis le perimetre ; en perimetre plateforme il y mettrait l'identifiant
        // fictif de la plateforme : on refuse avant.
        TenantContext.requireAgency();
        BackgroundTask task = new BackgroundTask(type, payload, maxAttempts, runAfter);
        return tasks.save(task).getId();
    }
}
