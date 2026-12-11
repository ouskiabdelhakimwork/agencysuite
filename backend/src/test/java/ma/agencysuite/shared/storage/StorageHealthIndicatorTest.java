package ma.agencysuite.shared.storage;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.InputStream;
import org.junit.jupiter.api.Test;
import org.springframework.boot.health.contributor.Health;
import org.springframework.boot.health.contributor.Status;

/** Indicateur de sante du stockage : {@code UP} si le compartiment repond, {@code DOWN} sinon, sans aucun detail. */
class StorageHealthIndicatorTest {

    /** Stockage de test : seule la disponibilite compte. */
    private record StubStorage(boolean available) implements ObjectStorage {

        @Override
        public void put(String key, InputStream content, long contentLength) {
            throw new UnsupportedOperationException();
        }

        @Override
        public InputStream get(String key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public void delete(String key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean exists(String key) {
            throw new UnsupportedOperationException();
        }

        @Override
        public boolean isAvailable() {
            return available;
        }
    }

    @Test
    void aStorageThatRespondsIsUp() {
        Health health = new StorageHealthIndicator(new StubStorage(true)).health();

        assertThat(health.getStatus()).isEqualTo(Status.UP);
        assertThat(health.getDetails()).isEmpty();
    }

    @Test
    void aStorageThatDoesNotRespondIsDownWithNoDetail() {
        Health health = new StorageHealthIndicator(new StubStorage(false)).health();

        assertThat(health.getStatus()).isEqualTo(Status.DOWN);
        assertThat(health.getDetails()).isEmpty();
    }
}
