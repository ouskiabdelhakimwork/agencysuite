package ma.agencysuite.dataexchange.infrastructure;

import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import org.springframework.stereotype.Component;

/**
 * Un seul export a la fois par instance : le classeur est construit en memoire (aucun fichier temporaire). Un export
 * qui trouve la place prise attend au plus {@link ExportProperties#waitTimeout()}, jamais sans fin ; la place est
 * rendue par le {@code close} du {@link Permit}, quoi qu'il arrive (erreur, coupure du client).
 */
@Component
public class ExportGate {

    private final Semaphore semaphore = new Semaphore(1, true);
    private final ExportProperties properties;

    ExportGate(ExportProperties properties) {
        this.properties = properties;
    }

    /** Place d'export, a utiliser dans un {@code try-with-resources}. */
    public final class Permit implements AutoCloseable {

        private boolean released;

        @Override
        public synchronized void close() {
            if (!released) {
                released = true;
                semaphore.release();
            }
        }
    }

    /**
     * @return la place, ou {@code null} si un autre export tient toujours la sienne apres l'attente maximale
     * @throws InterruptedException si le fil est interrompu pendant l'attente (la place n'est alors pas prise)
     */
    public Permit tryEnter() throws InterruptedException {
        return semaphore.tryAcquire(properties.waitTimeout().toMillis(), TimeUnit.MILLISECONDS) ? new Permit() : null;
    }

    /** Place libre ? Pour les tests. */
    public boolean isFree() {
        return semaphore.availablePermits() == 1;
    }
}
