package ma.agencysuite.shared.tasks;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import ma.agencysuite.shared.persistence.AgencyScopedEntity;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * Tâche différée d'une agence (file PostgreSQL, ADR-10). Hérite de {@link AgencyScopedEntity} : Hibernate remplit
 * et filtre {@code agency_id}, la Row Level Security est la seconde barrière (migration V13). Interne à
 * {@code shared.tasks} : les autres modules passent par {@link TaskQueue}.
 *
 * <p>La charge utile ne contient que des identifiants et des codes (voir {@link TaskPayloads}) ; {@code lastErrorCode}
 * un code court, jamais un message d'exception.
 */
@Entity
@Table(name = "background_task")
class BackgroundTask extends AgencyScopedEntity {

    @Column(nullable = false, updatable = false, length = 50)
    private String type;

    @JdbcTypeCode(SqlTypes.JSON)
    @Column(nullable = false, updatable = false, columnDefinition = "jsonb")
    private Map<String, Object> payload;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private TaskStatus status;

    @Column(nullable = false)
    private int attempts;

    @Column(name = "max_attempts", nullable = false, updatable = false)
    private int maxAttempts;

    @Column(name = "run_after", nullable = false)
    private Instant runAfter;

    @Column(name = "locked_until")
    private Instant lockedUntil;

    @Column(name = "locked_by", length = 64)
    private String lockedBy;

    @Column(name = "last_error_code", length = 100)
    private String lastErrorCode;

    @Column(name = "finished_at")
    private Instant finishedAt;

    protected BackgroundTask() {
        // pour JPA
    }

    BackgroundTask(String type, Map<String, Object> payload, int maxAttempts, Instant runAfter) {
        this.type = Objects.requireNonNull(type, "type");
        this.payload = Map.copyOf(Objects.requireNonNull(payload, "payload"));
        this.maxAttempts = maxAttempts;
        this.runAfter = Objects.requireNonNull(runAfter, "runAfter");
        this.status = TaskStatus.PENDING;
    }

    /** Vrai si la tâche est en cours sous le bail de cette instance. */
    boolean isRunningFor(String worker) {
        return status == TaskStatus.RUNNING && worker.equals(lockedBy);
    }

    /**
     * Rendue sans avoir été lancée (prise en trop, voir {@code TaskRunner}) : de nouveau {@code PENDING}, bail levé,
     * {@code run_after} inchangé donc prête tout de suite. Aucune tentative n'est comptée par cette méthode.
     */
    void giveBack() {
        status = TaskStatus.PENDING;
        releaseLease();
    }

    /** Succès : {@code DONE}, bail levé, date de fin. */
    void markDone(Instant now) {
        status = TaskStatus.DONE;
        finishedAt = now;
        releaseLease();
        lastErrorCode = null;
    }

    /**
     * Échec d'une tentative : une tentative de plus ; retour à {@code PENDING} avec la prochaine date si des
     * tentatives restent, sinon {@code FAILED}.
     */
    void markAttemptFailed(Instant now, String errorCode, Instant nextRun) {
        attempts++;
        lastErrorCode = errorCode;
        releaseLease();
        if (attempts >= maxAttempts) {
            status = TaskStatus.FAILED;
            finishedAt = now;
        } else {
            status = TaskStatus.PENDING;
            runAfter = Objects.requireNonNull(nextRun, "nextRun");
        }
    }

    /** Échec définitif immédiat (type inconnu) : pas de nouvelle tentative. */
    void markFailedForGood(Instant now, String errorCode) {
        attempts++;
        lastErrorCode = errorCode;
        releaseLease();
        status = TaskStatus.FAILED;
        finishedAt = now;
    }

    private void releaseLease() {
        lockedUntil = null;
        lockedBy = null;
    }

    String getType() {
        return type;
    }

    Map<String, Object> getPayload() {
        return payload;
    }

    TaskStatus getStatus() {
        return status;
    }

    int getAttempts() {
        return attempts;
    }

    int getMaxAttempts() {
        return maxAttempts;
    }

    Instant getRunAfter() {
        return runAfter;
    }

    Instant getLockedUntil() {
        return lockedUntil;
    }

    String getLockedBy() {
        return lockedBy;
    }

    String getLastErrorCode() {
        return lastErrorCode;
    }

    Instant getFinishedAt() {
        return finishedAt;
    }
}
