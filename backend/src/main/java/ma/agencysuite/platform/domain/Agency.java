package ma.agencysuite.platform.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import ma.agencysuite.shared.persistence.BaseEntity;

/**
 * Agence cliente : le tenant du SaaS. Toutes les donnees metier lui sont rattachees
 * par agency_id ; elle-meme n'en porte pas.
 */
@Entity
@Table(name = "agency")
public class Agency extends BaseEntity {

    /** Lettres minuscules, chiffres et tirets ; 3 a 63 caracteres ; pas de tiret en debut ou fin. */
    private static final Pattern SUBDOMAIN = Pattern.compile("^[a-z0-9][a-z0-9-]{1,61}[a-z0-9]$");

    /** Sous-domaines reserves a la plateforme. */
    private static final Set<String> RESERVED_SUBDOMAINS =
            Set.of("www", "api", "app", "admin", "auth", "login", "platform", "static", "mail", "status", "demo");

    @Column(nullable = false, length = 200)
    private String name;

    @Column(name = "legal_name", length = 200)
    private String legalName;

    @Column(length = 15)
    private String ice;

    @Column(name = "if_number", length = 20)
    private String ifNumber;

    @Column(length = 30)
    private String rc;

    @Column(length = 30)
    private String patente;

    @Column(length = 500)
    private String address;

    /** Identite visuelle (US-108) : #RRGGBB en majuscules, nul = theme du produit. Les deux couleurs vont ensemble. */
    @Column(name = "brand_primary_color", length = 7)
    private String brandPrimaryColor;

    @Column(name = "brand_secondary_color", length = 7)
    private String brandSecondaryColor;

    /** Cle de l'objet S3 chiffre du logo ; nulle sans logo. */
    @Column(name = "brand_logo_key", length = 1024)
    private String brandLogoKey;

    /** Augmentee a chaque depot ou suppression du logo. */
    @Column(name = "brand_logo_version", nullable = false)
    private int brandLogoVersion;

    @Column(nullable = false, length = 63)
    private String subdomain;

    @Column(name = "default_locale", nullable = false, length = 5)
    private String defaultLocale = "fr";

    @Column(name = "default_currency", nullable = false, length = 3)
    private String defaultCurrency = "MAD";

    @Column(nullable = false, length = 50)
    private String timezone = "Africa/Casablanca";

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AgencyKind kind;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private AgencyStatus status;

    @Column(name = "demo_reset_at")
    private Instant demoResetAt;

    protected Agency() {
        // pour JPA
    }

    private Agency(String name, String subdomain, AgencyKind kind) {
        this.name = requireText(name, "name");
        this.subdomain = normalizeSubdomain(subdomain);
        this.kind = Objects.requireNonNull(kind, "kind");
        this.status = AgencyStatus.TRIAL;
    }

    /** Nouvelle agence cliente, en periode d'essai. */
    public static Agency createCustomer(String name, String subdomain) {
        return new Agency(name, subdomain, AgencyKind.CUSTOMER);
    }

    /** Agence de demonstration (donnees fictives uniquement, ADR-34). Active d'emblee. */
    public static Agency createDemo(String name, String subdomain) {
        Agency agency = new Agency(name, subdomain, AgencyKind.DEMO);
        agency.status = AgencyStatus.ACTIVE;
        return agency;
    }

    /** Identite legale imprimee sur les factures (mentions a confirmer, RG-03). */
    public void updateLegalIdentity(String legalName, String ice, String ifNumber, String rc, String patente,
            String address) {
        this.legalName = legalName;
        this.ice = ice;
        this.ifNumber = ifNumber;
        this.rc = rc;
        this.patente = patente;
        this.address = address;
    }

    /**
     * Couleurs de l'identité visuelle : les deux ensemble, au format {@code #RRGGBB} en majuscules, ou les deux
     * nulles (thème du produit). Les règles de lisibilité sont celles du cas d'usage ; ici seulement l'invariant.
     */
    public void changeBrandColors(String primary, String secondary) {
        if ((primary == null) != (secondary == null)) {
            throw new IllegalArgumentException("Les deux couleurs vont ensemble");
        }
        if (primary != null && !(primary.equals(ColorContrast.normalize(primary).orElse(null))
                && secondary.equals(ColorContrast.normalize(secondary).orElse(null)))) {
            throw new IllegalArgumentException("Couleurs attendues au format #RRGGBB en majuscules");
        }
        this.brandPrimaryColor = primary;
        this.brandSecondaryColor = secondary;
    }

    /** Nouveau logo : sa clé d'objet, et la version augmentée (sert à l'ETag et au cache du navigateur). */
    public void replaceLogo(String objectKey) {
        if (objectKey == null || objectKey.isBlank()) {
            throw new IllegalArgumentException("La clé du logo est obligatoire");
        }
        this.brandLogoKey = objectKey;
        this.brandLogoVersion++;
    }

    /** Retour au logo du produit ; la version augmente aussi. */
    public void removeLogo() {
        this.brandLogoKey = null;
        this.brandLogoVersion++;
    }

    public void activate() {
        if (status == AgencyStatus.CLOSING || status == AgencyStatus.CLOSED) {
            throw new IllegalStateException("Une agence en cloture ne peut pas etre reactivee");
        }
        status = AgencyStatus.ACTIVE;
    }

    public void suspend() {
        if (status == AgencyStatus.CLOSED) {
            throw new IllegalStateException("Une agence close ne peut pas etre suspendue");
        }
        status = AgencyStatus.SUSPENDED;
    }

    public boolean isOperational() {
        return status == AgencyStatus.TRIAL || status == AgencyStatus.ACTIVE;
    }

    /**
     * Regle du sous-domaine, consultable avant la creation : vide si le sous-domaine est
     * acceptable, sinon la regle non respectee. Les cas d'usage s'en servent pour refuser
     * proprement la demande ; la construction de l'agence la verifie aussi (invariant).
     */
    public static Optional<SubdomainViolation> checkSubdomain(String subdomain) {
        if (subdomain == null || subdomain.isBlank()) {
            return Optional.of(SubdomainViolation.INVALID_FORMAT);
        }
        String value = subdomain.strip().toLowerCase(Locale.ROOT);
        if (!SUBDOMAIN.matcher(value).matches()) {
            return Optional.of(SubdomainViolation.INVALID_FORMAT);
        }
        if (RESERVED_SUBDOMAINS.contains(value)) {
            return Optional.of(SubdomainViolation.RESERVED);
        }
        return Optional.empty();
    }

    static String normalizeSubdomain(String subdomain) {
        String value = requireText(subdomain, "subdomain").toLowerCase(Locale.ROOT);
        Optional<SubdomainViolation> violation = checkSubdomain(value);
        if (violation.isPresent()) {
            throw new IllegalArgumentException("Sous-domaine refuse (" + violation.get() + ")");
        }
        return value;
    }

    private static String requireText(String value, String field) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(field + " est obligatoire");
        }
        return value.strip();
    }

    public String getName() {
        return name;
    }

    public String getLegalName() {
        return legalName;
    }

    public String getIce() {
        return ice;
    }

    public String getIfNumber() {
        return ifNumber;
    }

    public String getRc() {
        return rc;
    }

    public String getPatente() {
        return patente;
    }

    public String getAddress() {
        return address;
    }

    public String getBrandPrimaryColor() {
        return brandPrimaryColor;
    }

    public String getBrandSecondaryColor() {
        return brandSecondaryColor;
    }

    public String getBrandLogoKey() {
        return brandLogoKey;
    }

    public int getBrandLogoVersion() {
        return brandLogoVersion;
    }

    public String getSubdomain() {
        return subdomain;
    }

    public String getDefaultLocale() {
        return defaultLocale;
    }

    public String getDefaultCurrency() {
        return defaultCurrency;
    }

    public String getTimezone() {
        return timezone;
    }

    public AgencyKind getKind() {
        return kind;
    }

    public AgencyStatus getStatus() {
        return status;
    }

    public Instant getDemoResetAt() {
        return demoResetAt;
    }
}
