package ma.agencysuite.files.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import ma.agencysuite.files.application.FilesException.TooLarge;
import org.junit.jupiter.api.Test;

/** Comptage du corps de la requete : jamais un octet au-dela de la taille annoncee. */
class DeclaredLengthInputStreamTest {

    @Test
    void aBodyOfExactlyTheDeclaredLengthIsDeliveredEntirely() throws IOException {
        DeclaredLengthInputStream in = new DeclaredLengthInputStream(new ByteArrayInputStream(new byte[100]), 100,
                1000);

        assertThat(in.readAllBytes()).hasSize(100);
        assertThat(in.delivered()).isEqualTo(100);
        assertThat(in.read()).isEqualTo(-1);
    }

    @Test
    void aBodyLongerThanDeclaredIsCutWithATooLargeError() {
        DeclaredLengthInputStream in = new DeclaredLengthInputStream(new ByteArrayInputStream(new byte[101]), 100,
                1000);

        assertThatThrownBy(in::readAllBytes).isInstanceOfSatisfying(TooLarge.class,
                e -> assertThat(e.getMaxBytes()).isEqualTo(1000));
    }

    @Test
    void aBodyLongerThanDeclaredIsCutWhateverTheReadMethod() {
        DeclaredLengthInputStream byteByByte = new DeclaredLengthInputStream(new ByteArrayInputStream(new byte[11]),
                10, 10);

        assertThatThrownBy(() -> {
            for (int i = 0; i < 11; i++) {
                byteByByte.read();
            }
        }).isInstanceOf(TooLarge.class);
    }

    @Test
    void neverMoreThanTheDeclaredLengthIsRequestedFromTheSource() throws IOException {
        int[] largestRequest = {0};
        InputStream source = new ByteArrayInputStream(new byte[50]) {
            @Override
            public synchronized int read(byte[] b, int off, int len) {
                largestRequest[0] = Math.max(largestRequest[0], len);
                return super.read(b, off, len);
            }
        };
        DeclaredLengthInputStream in = new DeclaredLengthInputStream(source, 20, 20);

        assertThatThrownBy(in::readAllBytes).isInstanceOf(TooLarge.class);
        assertThat(in.delivered()).isEqualTo(20);
        assertThat(largestRequest[0]).isLessThanOrEqualTo(20);
    }

    @Test
    void aShorterBodyIsNotDetectedHereButEndsEarly() throws IOException {
        DeclaredLengthInputStream in = new DeclaredLengthInputStream(new ByteArrayInputStream(new byte[60]), 100, 100);

        assertThat(in.readAllBytes()).hasSize(60);
        assertThat(in.delivered()).isEqualTo(60);
    }
}
