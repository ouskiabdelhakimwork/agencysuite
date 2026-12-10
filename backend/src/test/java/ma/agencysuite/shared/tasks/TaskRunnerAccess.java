package ma.agencysuite.shared.tasks;

import org.springframework.stereotype.Component;

/**
 * Acces des tests d'autres paquets a l'executeur de taches (interne a shared.tasks) : execute a la main, dans le fil
 * de l'appelant, les taches pretes. L'executeur planifie est coupe pendant les tests
 * ({@code agencysuite.tasks.worker-enabled: false}). Tests uniquement.
 */
@Component
public class TaskRunnerAccess {

    private final TaskRunner runner;

    TaskRunnerAccess(TaskRunner runner) {
        this.runner = runner;
    }

    /** Prend en charge jusqu'a {@code limit} taches pretes (toutes agences) et les execute l'une apres l'autre. */
    public int runNow(int limit) {
        return runner.runNow(limit);
    }
}
