package ma.agencysuite.shared.tasks;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import ma.agencysuite.shared.tenant.AgencyId;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Prise en charge par les fonctions SQL {@code claim_background_tasks} et {@code purge_background_tasks}
 * (migration V13 ; {@code claim_background_tasks} est remplacée par la V16, qui garantit que la liste rendue ne dépasse
 * jamais la limite), appelées par requête native Hibernate.
 *
 * <p><b>Aucun périmètre n'est ouvert</b> : ni plateforme (qui donnerait lecture et écriture sur toutes les tables de
 * toutes les agences), ni agence. La session s'ouvre « sans agence » (rien n'est visible par la RLS) ; seules les
 * deux fonctions, {@code SECURITY DEFINER} à contrat étroit, voient les tâches de toutes les agences, et ne rendent
 * que {@code id}, {@code agency_id}, {@code type} et {@code attempts}. Chaque appel est une transaction courte.
 */
@Component
class SqlFunctionTaskClaimer implements TaskClaimer {

    private static final String CLAIM = """
            SELECT task_id, task_agency_id, task_type, task_attempts
            FROM claim_background_tasks(CAST(:now AS timestamptz), CAST(:leaseUntil AS timestamptz),
                                        CAST(:worker AS varchar), CAST(:limit AS integer))
            """;
    private static final String PURGE = "SELECT purge_background_tasks(CAST(:before AS timestamptz))";

    private final EntityManager entityManager;
    private final TransactionTemplate transaction;

    SqlFunctionTaskClaimer(EntityManager entityManager, PlatformTransactionManager transactionManager) {
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    @Override
    @SuppressWarnings("unchecked")
    public List<ClaimedTask> claim(int limit, Instant now, Instant leaseUntil, String workerId) {
        if (limit < 1) {
            return List.of();
        }
        List<Object[]> rows = transaction.execute(status -> entityManager.createNativeQuery(CLAIM)
                .setParameter("now", now)
                .setParameter("leaseUntil", leaseUntil)
                .setParameter("worker", workerId)
                .setParameter("limit", limit)
                .getResultList());
        return rows.stream()
                .map(row -> new ClaimedTask((UUID) row[0], new AgencyId((UUID) row[1]), (String) row[2],
                        ((Number) row[3]).intValue()))
                .toList();
    }

    @Override
    public int purgeFinished(Instant before) {
        Number deleted = transaction.execute(status -> (Number) entityManager.createNativeQuery(PURGE)
                .setParameter("before", before)
                .getSingleResult());
        return deleted.intValue();
    }
}
