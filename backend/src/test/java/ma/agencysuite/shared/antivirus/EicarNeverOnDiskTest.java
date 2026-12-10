package ma.agencysuite.shared.antivirus;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Garde-fou : la chaîne EICAR complète n'est écrite dans aucun fichier du dépôt (sources, documentation,
 * déploiement, comptes rendus). L'antivirus du poste Windows mettrait le fichier en quarantaine, voire
 * bloquerait le build. Le test construit lui-même la chaîne en mémoire (jamais sur disque) pour la chercher.
 */
class EicarNeverOnDiskTest {

    @Test
    void noFileOfTheRepositoryContainsTheFullEicarString() throws IOException {
        String eicar = EicarTestContent.fullString();
        Path backend = Path.of("").toAbsolutePath();
        Path root = backend.getParent();
        List<Path> offenders = new ArrayList<>();

        // Dossiers versionnés ou de revue ; ni .git, ni node_modules, ni target
        for (Path folder : List.of(backend.resolve("src"), root.resolve("deploy"), root.resolve("docs"),
                root.resolve("revue"), root.resolve("tools"))) {
            if (!Files.isDirectory(folder)) {
                continue;
            }
            try (Stream<Path> files = Files.walk(folder)) {
                files.filter(Files::isRegularFile).filter(file -> isText(file) && !isGenerated(file)).forEach(file -> {
                    try {
                        if (Files.readString(file, StandardCharsets.ISO_8859_1).contains(eicar)) {
                            offenders.add(file);
                        }
                    } catch (IOException e) {
                        throw new IllegalStateException(e);
                    }
                });
            }
        }

        assertThat(offenders).as("fichiers contenant la chaine EICAR complete").isEmpty();
    }

    /** Dossiers de construction ou de dépendances : ni versionnés, ni écrits à la main. */
    private static boolean isGenerated(Path file) {
        for (Path part : file) {
            String name = part.toString();
            if (name.equals("target") || name.equals("node_modules") || name.equals(".git")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isText(Path file) {
        String name = file.getFileName().toString().toLowerCase();
        return !(name.endsWith(".png") || name.endsWith(".jpg") || name.endsWith(".pdf") || name.endsWith(".jar")
                || name.endsWith(".class") || name.endsWith(".woff2") || name.endsWith(".zip"));
    }
}
