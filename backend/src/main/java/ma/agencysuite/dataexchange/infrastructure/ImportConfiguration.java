package ma.agencysuite.dataexchange.infrastructure;

import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.util.IOUtils;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/**
 * Reglages de securite d'Apache POI, seconde barriere apres {@link ArchiveInspector}. Ils sont globaux a la JVM :
 * {@code dataexchange} est le seul utilisateur de POI. Les fichiers temporaires de POI ne sont jamais actives (leur
 * seuil reste a sa valeur par defaut, -1) : rien du fichier importe n'est ecrit sur le disque.
 */
@Configuration(proxyBeanMethods = false)
@EnableConfigurationProperties(ImportProperties.class)
class ImportConfiguration {

    static {
        ZipSecureFile.setMinInflateRatio(ArchiveInspector.MIN_INFLATE_RATIO);
        ZipSecureFile.setMaxEntrySize(ArchiveInspector.MAX_ENTRY_BYTES);
        ZipSecureFile.setMaxFileCount(ArchiveInspector.MAX_ENTRIES);
        IOUtils.setByteArrayMaxOverride(Math.toIntExact(ArchiveInspector.MAX_ENTRY_BYTES));
    }
}
