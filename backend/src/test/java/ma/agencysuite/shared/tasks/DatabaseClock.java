package ma.agencysuite.shared.tasks;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Heure de la base de données, référence des tests de la file : les fonctions SQL de prise en charge refusent une
 * horloge éloignée de plus de 5 minutes de celle de la base (V13). Se caler sur l'horloge de la base, et non sur celle
 * de la JVM, évite qu'un écart entre le poste et le conteneur (horloge de WSL après une mise en veille, par exemple)
 * ne rende les tests instables.
 */
final class DatabaseClock {

    private DatabaseClock() {
    }

    static Instant now(TransactionTemplate transaction, EntityManager entityManager) {
        Object value = transaction.execute(status -> entityManager.createNativeQuery("SELECT now()")
                .getSingleResult());
        return TaskQueueTest.toInstant(value);
    }
}
