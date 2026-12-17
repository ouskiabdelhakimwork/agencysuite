package ma.agencysuite.shared.document;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import javax.xml.XMLConstants;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;
import org.xml.sax.Attributes;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.DefaultHandler;

/**
 * Distingue un document Office Open XML sans macros ({@code .docx}, {@code .xlsx}) d'un document avec macros
 * ({@code .docm}, {@code .xlsm}) ou d'une archive quelconque : Tika (tika-core seul) rend le meme
 * {@code application/x-tika-ooxml} pour tous. Le type se lit dans le {@code [Content_Types].xml} du document, qui
 * declare le type de la partie principale (par exemple {@code ...wordprocessingml.document.main+xml} contre
 * {@code ...ms-word.document.macroEnabled.main+xml}).
 *
 * <p><b>Tout en memoire, tout borne, ferme par defaut.</b> L'entree est la <b>partie lue</b> du debut du fichier
 * (jamais ecrite sur disque) ; le classificateur ne lit rien d'autre. Toute anomalie donne {@link #GENERIC_ZIP}, que la
 * liste blanche refuse :
 * <ul>
 *   <li>taille lue : au plus {@link #MAX_PREFIX_BYTES} octets sont examines ;</li>
 *   <li>nombre d'entrees : au plus {@link #MAX_ENTRIES} entrees parcourues avant {@code [Content_Types].xml} ;</li>
 *   <li>taille decompressee : au plus {@link #MAX_ENTRY_BYTES} octets par entree, {@code [Content_Types].xml}
 *       compris (contre les bombes zip : la decompression s'arrete des que la borne est depassee) ;</li>
 *   <li>{@code [Content_Types].xml} absent de la partie lue (par exemple range apres la limite) : refus ;</li>
 *   <li>XML : analyseur SAX <b>sans DTD ni entites externes</b> (protection XXE) : toute declaration {@code DOCTYPE}
 *       est refusee, aucune ressource externe n'est jamais chargee ; traitement securise du JDK active.</li>
 * </ul>
 *
 * <p>Un document dont les types declares contiennent un projet VBA ({@code application/vnd.ms-office.vbaProject}) est
 * refuse comme un document a macros, meme sous un type de partie principale sans macros.
 */
public final class OoxmlClassifier {

    /** Type rendu pour tout ce qui n'est pas reconnu : archive quelconque, anomalie, borne depassee. Jamais accepte. */
    public static final String GENERIC_ZIP = "application/zip";

    public static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    public static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    /** Document Word avec macros : reconnu pour etre refuse avec sa raison. */
    public static final String DOCM = "application/vnd.ms-word.document.macroenabled.12";
    /** Classeur Excel avec macros : reconnu pour etre refuse avec sa raison. */
    public static final String XLSM = "application/vnd.ms-excel.sheet.macroenabled.12";
    /** Document declarant un projet VBA : refuse comme un document a macros. */
    public static final String VBA_PROJECT = "application/vnd.ms-office.vbaproject";

    /** Taille lue : partie du debut du fichier examinee, en octets. */
    public static final int MAX_PREFIX_BYTES = 256 * 1024;
    /** Nombre d'entrees parcourues, {@code [Content_Types].xml} compris. */
    public static final int MAX_ENTRIES = 32;
    /** Taille decompressee maximale d'une entree, en octets. */
    public static final int MAX_ENTRY_BYTES = 256 * 1024;

    private static final String CONTENT_TYPES_ENTRY = "[Content_Types].xml";
    private static final String CONTENT_TYPES_NAMESPACE = "http://schemas.openxmlformats.org/package/2006/content-types";

    /** Types de partie principale (en minuscules) vers le type du document. */
    private static final Map<String, String> MAIN_PARTS = Map.of(
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml", DOCX,
            "application/vnd.ms-word.document.macroenabled.main+xml", DOCM,
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml", XLSX,
            "application/vnd.ms-excel.sheet.macroenabled.main+xml", XLSM);

    private final SAXParserFactory parsers;

    public OoxmlClassifier() {
        this.parsers = secureParserFactory();
    }

    /**
     * Type du document dont {@code prefix} est le debut (au plus {@link #MAX_PREFIX_BYTES} octets sont examines) :
     * {@link #DOCX}, {@link #XLSX}, {@link #DOCM}, {@link #XLSM}, {@link #VBA_PROJECT} ou {@link #GENERIC_ZIP}. Ne leve
     * jamais d'exception pour un contenu mal forme, tronque ou piege : le resultat est alors {@link #GENERIC_ZIP}.
     */
    public String classify(byte[] prefix) {
        int length = Math.min(prefix.length, MAX_PREFIX_BYTES);
        try (ZipInputStream zip = new ZipInputStream(new ByteArrayInputStream(prefix, 0, length))) {
            int entries = 0;
            for (ZipEntry entry = zip.getNextEntry(); entry != null; entry = zip.getNextEntry()) {
                if (++entries > MAX_ENTRIES) {
                    return GENERIC_ZIP;
                }
                if (entry.isDirectory()) {
                    continue;
                }
                byte[] content = readBounded(zip);
                if (content == null) {
                    return GENERIC_ZIP;
                }
                if (CONTENT_TYPES_ENTRY.equals(entry.getName())) {
                    return classifyContentTypes(content);
                }
            }
        } catch (IOException | RuntimeException e) {
            // Archive tronquee dans la partie lue, mal formee ou non prise en charge : refus
            return GENERIC_ZIP;
        }
        return GENERIC_ZIP;
    }

    /** Lit l'entree courante ; {@code null} si elle depasse {@link #MAX_ENTRY_BYTES} une fois decompressee. */
    private static byte[] readBounded(InputStream in) throws IOException {
        byte[] content = in.readNBytes(MAX_ENTRY_BYTES + 1);
        return content.length > MAX_ENTRY_BYTES ? null : content;
    }

    /**
     * Type d'un document dont {@code [Content_Types].xml} a deja ete extrait par un appelant qui borne lui-meme
     * l'archive (module dataexchange : l'entree peut suivre des feuilles volumineuses).
     */
    public String classifyContentTypes(byte[] xml) {
        ContentTypesHandler handler = new ContentTypesHandler();
        try {
            SAXParser parser;
            synchronized (parsers) {
                // SAXParserFactory n'est pas garanti sur pour un usage concurrent ; le parseur, lui, est a nous seul
                parser = parsers.newSAXParser();
            }
            parser.parse(new ByteArrayInputStream(xml), handler);
        } catch (SAXException | IOException | ParserConfigurationException | RuntimeException e) {
            // XML mal forme, DOCTYPE (refuse par l'analyseur), racine inattendue : refus
            return GENERIC_ZIP;
        }
        if (!handler.valid || handler.declaresVba) {
            return handler.valid ? VBA_PROJECT : GENERIC_ZIP;
        }
        Set<String> kinds = new HashSet<>();
        for (String type : handler.overrideTypes) {
            String kind = MAIN_PARTS.get(type);
            if (kind != null) {
                kinds.add(kind);
            }
        }
        // Une seule sorte de document : zero ou plusieurs (Word et Excel melanges) sont ambigus, donc refuses
        return kinds.size() == 1 ? kinds.iterator().next() : GENERIC_ZIP;
    }

    /**
     * Analyseur SAX securise : pas de DTD (toute declaration DOCTYPE leve une erreur), pas d'entites externes
     * generales ni parametres, pas de chargement de DTD externe, traitement securise du JDK. Un reglage que
     * l'analyseur ne reconnait pas fait echouer le demarrage : jamais d'analyseur moins sur sans le savoir.
     */
    private static SAXParserFactory secureParserFactory() {
        try {
            SAXParserFactory factory = SAXParserFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setXIncludeAware(false);
            factory.setValidating(false);
            factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            return factory;
        } catch (ParserConfigurationException | SAXException e) {
            throw new IllegalStateException("Analyseur XML sans DTD ni entites externes indisponible", e);
        }
    }

    /** Collecte les types declares par {@code [Content_Types].xml} (racine {@code Types} de l'espace de noms OPC). */
    private static final class ContentTypesHandler extends DefaultHandler {

        boolean valid;
        boolean declaresVba;
        final Set<String> overrideTypes = new HashSet<>();
        private int depth;

        @Override
        public void startElement(String uri, String localName, String qName, Attributes attributes)
                throws SAXException {
            depth++;
            if (depth == 1) {
                if (!CONTENT_TYPES_NAMESPACE.equals(uri) || !"Types".equals(localName)) {
                    throw new SAXException("Racine inattendue");
                }
                valid = true;
                return;
            }
            if (depth != 2 || !CONTENT_TYPES_NAMESPACE.equals(uri)) {
                return;
            }
            if ("Override".equals(localName) || "Default".equals(localName)) {
                String type = attributes.getValue("ContentType");
                if (type == null) {
                    return;
                }
                String normalized = type.strip().toLowerCase(Locale.ROOT);
                if (normalized.startsWith(VBA_PROJECT)) {
                    declaresVba = true;
                }
                if ("Override".equals(localName)) {
                    overrideTypes.add(normalized);
                }
            }
        }

        @Override
        public void endElement(String uri, String localName, String qName) {
            depth--;
        }
    }
}
