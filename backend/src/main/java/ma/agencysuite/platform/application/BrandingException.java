package ma.agencysuite.platform.application;

/**
 * Refus métier de l'identité visuelle (US-108), traduits en problem+json par le gestionnaire du module. Les messages
 * (en français, pour les journaux) ne contiennent jamais la couleur reçue ni un nom de fichier : le client reçoit le
 * texte traduit des clés {@code problem.<code>.title / .detail}.
 */
public abstract class BrandingException extends PlatformException {

    protected BrandingException(String message) {
        super(message);
    }

    /** Couleur principale trop claire pour rester lisible sur fond blanc : 422, type {@code brand-color-too-light}. */
    public static final class ColorTooLight extends BrandingException {

        public ColorTooLight() {
            super("Couleur principale trop claire (contraste sur fond blanc inférieur au seuil)");
        }
    }

    /** Taille du corps non annoncée (pas de Content-Length) : 411, type {@code length-required}. */
    public static final class LengthRequired extends BrandingException {

        public LengthRequired() {
            super("Content-Length absent pour le dépôt du logo");
        }
    }

    /** Logo de plus de {@code maxBytes} octets : 413, type {@code logo-too-large}. */
    public static final class LogoTooLarge extends BrandingException {

        private final long maxBytes;

        public LogoTooLarge(long maxBytes) {
            super("Logo plus gros que " + maxBytes + " octets");
            this.maxBytes = maxBytes;
        }

        public long getMaxBytes() {
            return maxBytes;
        }
    }

    /** Contenu qui n'est ni un PNG ni un JPEG (type reconnu sur le contenu) : 415, type {@code logo-type-rejected}. */
    public static final class LogoTypeRejected extends BrandingException {

        public LogoTypeRejected() {
            super("Le logo n'est ni un PNG ni un JPEG");
        }
    }

    /** Image trop petite ou trop grande, refusée avant tout décodage : 422, type {@code logo-dimensions-rejected}. */
    public static final class LogoDimensionsRejected extends BrandingException {

        public LogoDimensionsRejected() {
            super("Dimensions du logo hors des bornes autorisées");
        }
    }

    /** Image que Java ne sait pas décoder (JPEG CMYK, fichier tronqué...) : 422, type {@code logo-unreadable}. */
    public static final class LogoUnreadable extends BrandingException {

        public LogoUnreadable(Throwable cause) {
            super("Le logo n'a pas pu être décodé");
            initCause(cause);
        }
    }
}
