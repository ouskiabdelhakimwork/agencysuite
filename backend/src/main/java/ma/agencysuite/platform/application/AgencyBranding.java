package ma.agencysuite.platform.application;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import ma.agencysuite.platform.application.BrandingException.ColorTooLight;
import ma.agencysuite.platform.domain.Agency;
import ma.agencysuite.platform.domain.ColorContrast;
import ma.agencysuite.platform.infrastructure.AgencyRepository;
import ma.agencysuite.shared.audit.AuditableEvent;
import ma.agencysuite.shared.crypto.EncryptedObjectStore;
import ma.agencysuite.shared.storage.ObjectKeys;
import ma.agencysuite.shared.storage.ObjectNotFoundException;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import ma.agencysuite.shared.tenant.TenantScope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Identité visuelle d'une agence (US-108) : couleurs (principale, secondaire) et logo.
 *
 * <p><b>Périmètre.</b> Ce service n'ouvre jamais de périmètre : il travaille dans celui de l'appelant. Lecture et
 * couleurs : l'agence courante (jamais une autre, 404) ou, en périmètre plateforme, n'importe quelle agence. Le logo
 * ne se lit, ne se dépose et ne se supprime qu'en <b>périmètre agence</b> (le chiffrement utilise la clé de l'agence
 * courante) : le back-office n'a aucun accès au logo.
 *
 * <p><b>Logo.</b> Le PNG produit par {@link LogoProcessor} est chiffré avec la clé de l'agence et écrit sous
 * {@code branding/<agence>/logo-<version>.png} <b>dans la transaction</b> qui met à jour la ligne {@code agency}
 * (verrouillée : deux dépôts se suivent). L'ancien objet est supprimé <b>après la fin de la transaction</b> ; si la
 * transaction est annulée, c'est le nouvel objet qui est supprimé.
 *
 * <p><b>Choix de la suppression</b> (directe plutôt qu'une tâche de la file {@code background_task}) : un logo pèse
 * au plus quelques centaines de Ko et change rarement ; en cas d'échec de la suppression, l'objet reste en
 * stockage, chiffré, sans que rien ne le serve jamais (la ligne {@code agency} ne désigne que le logo courant) ; un
 * avertissement est journalisé avec la clé technique, sans donnée personnelle. Une tâche de file aurait demandé un
 * type de tâche, son gestionnaire et sa charge utile pour un gain qui ne vaut pas ce coût.
 */
@Service
public class AgencyBranding {

    private static final Logger LOG = LoggerFactory.getLogger(AgencyBranding.class);

    /** Valeur journalisée à la place d'une couleur absente (thème du produit). */
    static final String DEFAULT_THEME = "DEFAULT";

    /**
     * Identité visuelle, telle que l'affichent les écrans.
     *
     * @param primary couleur principale {@code #RRGGBB}, nulle = thème du produit
     * @param primaryText couleur du texte posé sur la principale ({@code #FFFFFF} ou {@code #000000})
     * @param secondary couleur secondaire (fond du menu latéral), nulle = thème du produit
     * @param secondaryText couleur du texte posé sur la secondaire
     * @param logoVersion version du logo, nulle sans logo
     */
    public record View(String primary, String primaryText, String secondary, String secondaryText,
            Integer logoVersion) {
    }

    /** Contenu du logo (PNG déchiffré) et sa version. */
    public record Logo(int version, byte[] png) {
    }

    private record LogoReference(String key, int version) {
    }

    private final AgencyRepository agencies;
    private final EncryptedObjectStore store;
    private final LogoProcessor processor;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate readOnly;
    private final TransactionTemplate write;

    AgencyBranding(AgencyRepository agencies, EncryptedObjectStore store, LogoProcessor processor,
            ApplicationEventPublisher events, PlatformTransactionManager transactionManager) {
        this.agencies = agencies;
        this.store = store;
        this.processor = processor;
        this.events = events;
        this.readOnly = new TransactionTemplate(transactionManager);
        this.readOnly.setReadOnly(true);
        this.write = new TransactionTemplate(transactionManager);
    }

    // ---- lecture et couleurs : agence courante, ou toute agence en périmètre plateforme

    /** Identité visuelle de l'agence ; 404 si le périmètre ne permet pas de la voir ou si elle n'existe pas. */
    public View view(UUID agencyId) {
        requireMayAccess(agencyId);
        View view = readOnly.execute(status -> agencies.findById(agencyId).map(AgencyBranding::toView).orElse(null));
        if (view == null) {
            throw new AgencyNotFoundException(agencyId);
        }
        return view;
    }

    /** Idem, réservé au périmètre plateforme (back-office) : ailleurs, erreur de programmation. */
    public View viewForBackoffice(UUID agencyId) {
        TenantContext.requirePlatform();
        return view(agencyId);
    }

    /**
     * Fixe les deux couleurs, ou les remet toutes les deux au thème du produit (deux valeurs nulles).
     *
     * @param primary {@code #RRGGBB} (casse libre) ou nulle
     * @param secondary {@code #RRGGBB} (casse libre) ou nulle
     * @throws ColorTooLight si la principale est trop claire pour rester lisible sur fond blanc
     */
    public View updateColors(UUID agencyId, String primary, String secondary) {
        requireMayAccess(agencyId);
        String newPrimary = canonical(primary);
        String newSecondary = canonical(secondary);
        if ((newPrimary == null) != (newSecondary == null)) {
            throw new IllegalArgumentException("Les deux couleurs vont ensemble");
        }
        if (newPrimary != null && !ColorContrast.isReadableOnWhite(newPrimary)) {
            throw new ColorTooLight();
        }
        return write.execute(status -> {
            Agency agency = lock(agencyId);
            String oldPrimary = agency.getBrandPrimaryColor();
            String oldSecondary = agency.getBrandSecondaryColor();
            if (equal(oldPrimary, newPrimary) && equal(oldSecondary, newSecondary)) {
                return toView(agency);
            }
            agency.changeBrandColors(newPrimary, newSecondary);
            Map<String, Object> details = new LinkedHashMap<>();
            details.put("oldPrimary", orDefault(oldPrimary));
            details.put("oldSecondary", orDefault(oldSecondary));
            details.put("newPrimary", orDefault(newPrimary));
            details.put("newSecondary", orDefault(newSecondary));
            audit(agencyId, "AGENCY_BRANDING_UPDATED", details);
            return toView(agency);
        });
    }

    /** Idem, réservé au périmètre plateforme (back-office) : ailleurs, erreur de programmation. */
    public View updateColorsForBackoffice(UUID agencyId, String primary, String secondary) {
        TenantContext.requirePlatform();
        return updateColors(agencyId, primary, secondary);
    }

    // ---- logo : périmètre agence seulement

    /** Logo de l'agence courante, déchiffré. */
    public Logo logo() {
        AgencyId agency = TenantContext.requireAgency();
        LogoReference reference = readOnly.execute(status -> agencies.findById(agency.value())
                .filter(row -> row.getBrandLogoKey() != null)
                .map(row -> new LogoReference(row.getBrandLogoKey(), row.getBrandLogoVersion()))
                .orElse(null));
        if (reference == null) {
            throw new LogoNotFoundException();
        }
        try (InputStream stream = store.get(reference.key())) {
            return new Logo(reference.version(), stream.readAllBytes());
        } catch (ObjectNotFoundException e) {
            // La ligne désigne un objet qui n'existe plus : rien n'est servi
            LOG.warn("Objet du logo introuvable (version {})", reference.version());
            throw new LogoNotFoundException();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /**
     * Dépose un logo : le corps est transformé en PNG propre (voir {@link LogoProcessor}), chiffré, enregistré, et la
     * version augmente.
     *
     * @param declaredLength taille annoncée du corps ({@code Content-Length}), négative si absente
     * @param body corps de la requête, que l'appelant ferme
     * @throws BrandingException refus métier (taille, type, dimensions, image illisible)
     * @throws IOException si la lecture du corps de la requête échoue
     */
    public View uploadLogo(long declaredLength, InputStream body) throws IOException {
        AgencyId agencyId = TenantContext.requireAgency();
        // Le traitement de l'image (long, gourmand en mémoire) se fait avant de verrouiller la ligne de l'agence
        byte[] png = processor.process(body, declaredLength);
        return write.execute(status -> {
            Agency agency = lock(agencyId.value());
            String oldKey = agency.getBrandLogoKey();
            String newKey = ObjectKeys.brandingKey(agencyId, "logo-" + (agency.getBrandLogoVersion() + 1) + ".png");
            store.put(newKey, new ByteArrayInputStream(png), png.length);
            deleteAfterCompletion(oldKey, newKey);
            agency.replaceLogo(newKey);
            audit(agencyId.value(), "AGENCY_LOGO_UPDATED", Map.of("version", agency.getBrandLogoVersion()));
            return toView(agency);
        });
    }

    /** Retire le logo de l'agence courante (retour au logo du produit). Sans effet s'il n'y en a pas. */
    public void removeLogo() {
        AgencyId agencyId = TenantContext.requireAgency();
        write.executeWithoutResult(status -> {
            Agency agency = lock(agencyId.value());
            String oldKey = agency.getBrandLogoKey();
            if (oldKey == null) {
                return;
            }
            agency.removeLogo();
            deleteAfterCompletion(oldKey, null);
            audit(agencyId.value(), "AGENCY_LOGO_REMOVED", Map.of("version", agency.getBrandLogoVersion()));
        });
    }

    // ---- détails

    private Agency lock(UUID agencyId) {
        return agencies.findForUpdateById(agencyId).orElseThrow(() -> new AgencyNotFoundException(agencyId));
    }

    /**
     * Supprime un objet une fois la transaction terminée : {@code onCommit} si elle est validée (l'ancien logo),
     * {@code onRollback} si elle est annulée (le nouveau, jamais référencé). Une issue inconnue ne supprime rien :
     * un orphelin vaut mieux qu'un logo courant perdu.
     */
    private void deleteAfterCompletion(String onCommit, String onRollback) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCompletion(int status) {
                if (status == STATUS_COMMITTED) {
                    deleteQuietly(onCommit);
                } else if (status == STATUS_ROLLED_BACK) {
                    deleteQuietly(onRollback);
                }
            }
        });
    }

    private void deleteQuietly(String key) {
        if (key == null) {
            return;
        }
        try {
            store.delete(key);
        } catch (RuntimeException e) {
            // La clé est technique (identifiants seulement). L'objet reste chiffré et n'est jamais servi.
            LOG.warn("Suppression d'un objet de logo impossible, objet orphelin conservé : {} ({})", key,
                    e.getClass().getSimpleName());
        }
    }

    /** Dans la transaction de l'action : l'entrée du journal et l'action sont enregistrées ensemble, ou aucune. */
    private void audit(UUID agencyId, String action, Map<String, Object> details) {
        events.publishEvent(new AuditableEvent(new AgencyId(agencyId), action, "AGENCY", agencyId.toString(), details));
    }

    private static void requireMayAccess(UUID agencyId) {
        boolean allowed = TenantContext.current()
                .map(scope -> switch (scope) {
                    case TenantScope.Platform platform -> true;
                    case TenantScope.Agency agency -> agency.agencyId().value().equals(agencyId);
                })
                .orElse(false);
        if (!allowed) {
            throw new AgencyNotFoundException(agencyId);
        }
    }

    private static View toView(Agency agency) {
        String primary = agency.getBrandPrimaryColor();
        String secondary = agency.getBrandSecondaryColor();
        return new View(primary, primary == null ? null : ColorContrast.textColorOn(primary),
                secondary, secondary == null ? null : ColorContrast.textColorOn(secondary),
                agency.getBrandLogoKey() == null ? null : agency.getBrandLogoVersion());
    }

    /** Couleur en majuscules ; le format est contrôlé à l'entrée de l'API, un autre format est une erreur de code. */
    private static String canonical(String color) {
        if (color == null) {
            return null;
        }
        return ColorContrast.normalize(color)
                .orElseThrow(() -> new IllegalArgumentException("Couleur attendue au format #RRGGBB"));
    }

    private static String orDefault(String color) {
        return color == null ? DEFAULT_THEME : color;
    }

    private static boolean equal(String a, String b) {
        return a == null ? b == null : a.equals(b);
    }
}
