package ma.agencysuite.files.api;

import java.nio.charset.StandardCharsets;

/**
 * En-tete {@code Content-Disposition} d'un telechargement : toujours {@code attachment} (jamais affiche dans le
 * navigateur), avec le nom en deux formes (RFC 6266) : {@code filename} en ASCII pour les vieux clients, et
 * {@code filename*} en UTF-8 encode en pourcentage (RFC 5987) pour le nom exact. Aucun caractere du nom ne passe brut :
 * pas d'injection d'en-tete possible meme si le nom contenait un guillemet.
 */
final class ContentDispositions {

    private ContentDispositions() {
    }

    static String attachment(String name) {
        return "attachment; filename=\"" + asciiFallback(name) + "\"; filename*=UTF-8''" + percentEncode(name);
    }

    /** ASCII imprimable seulement ; guillemet, antislash et pourcent, ainsi que tout autre caractere, deviennent {@code _}. */
    private static String asciiFallback(String name) {
        StringBuilder out = new StringBuilder();
        name.codePoints().forEach(codePoint -> {
            boolean plain = codePoint >= 0x20 && codePoint < 0x7F && codePoint != '"' && codePoint != '\\'
                    && codePoint != '%';
            out.append(plain ? (char) codePoint : '_');
        });
        return out.toString();
    }

    /** Pourcentage-encodage RFC 5987 des octets UTF-8 : seuls les attr-char restent bruts. */
    private static String percentEncode(String name) {
        StringBuilder out = new StringBuilder();
        for (byte value : name.getBytes(StandardCharsets.UTF_8)) {
            int b = value & 0xFF;
            if (isAttrChar(b)) {
                out.append((char) b);
            } else {
                out.append('%').append(Character.toUpperCase(Character.forDigit(b >> 4, 16)))
                        .append(Character.toUpperCase(Character.forDigit(b & 0xF, 16)));
            }
        }
        return out.toString();
    }

    private static boolean isAttrChar(int b) {
        return (b >= 'A' && b <= 'Z') || (b >= 'a' && b <= 'z') || (b >= '0' && b <= '9')
                || "!#$&+-.^_`|~".indexOf(b) >= 0;
    }
}
