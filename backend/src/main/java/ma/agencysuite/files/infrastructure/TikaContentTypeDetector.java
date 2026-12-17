package ma.agencysuite.files.infrastructure;

import java.io.IOException;
import java.io.InputStream;
import java.util.Set;
import ma.agencysuite.files.application.ContentTypeDetector;
import ma.agencysuite.shared.document.OoxmlClassifier;
import org.apache.tika.Tika;
import org.springframework.stereotype.Component;

/**
 * Detection du type sur le contenu avec Apache Tika ({@code tika-core} 3.4.0 seul : detection par signatures, aucun
 * analyseur de document, aucune dependance lourde). Le debut du flux (au plus {@value #HEAD_BYTES} octets) suffit aux
 * signatures ; pour une archive ZIP, la partie lue est etendue jusqu'a {@link OoxmlClassifier#MAX_PREFIX_BYTES} et
 * {@link OoxmlClassifier} distingue les documents Office sans macros des documents avec macros et des archives, que
 * Tika ne sait pas separer sans ses modules d'analyse (il rend {@code application/x-tika-ooxml} pour tous).
 *
 * <p>Tout en memoire. {@link Tika} est partage entre les requetes (la classe est sure pour un usage concurrent) ; ses
 * tables de types sont chargees a la construction du bean, pour que la premiere requete ne paie pas ce delai.
 */
@Component
class TikaContentTypeDetector implements ContentTypeDetector {

    /** Octets lus pour les signatures (la detection texte/binaire de Tika n'en examine que quelques centaines). */
    static final int HEAD_BYTES = 64 * 1024;

    private static final Set<String> ZIP_BASED = Set.of("application/zip", "application/x-tika-ooxml");

    private final Tika tika = new Tika();
    private final OoxmlClassifier ooxml = new OoxmlClassifier();

    @Override
    public Detection detect(InputStream body, long declaredLength) throws IOException {
        byte[] head = body.readNBytes((int) Math.min(HEAD_BYTES, declaredLength));
        String type = tika.detect(head);
        if (ZIP_BASED.contains(type)) {
            int wanted = (int) Math.min(OoxmlClassifier.MAX_PREFIX_BYTES, declaredLength);
            if (wanted > head.length) {
                byte[] more = body.readNBytes(wanted - head.length);
                byte[] all = new byte[head.length + more.length];
                System.arraycopy(head, 0, all, 0, head.length);
                System.arraycopy(more, 0, all, head.length, more.length);
                head = all;
            }
            type = ooxml.classify(head);
        }
        return new Detection(type, head);
    }
}
