package ma.agencysuite.dataexchange.application;

import ma.agencysuite.shared.document.FileNames;

/**
 * Nettoyage d'un texte du fichier avant de l'afficher : caracteres de controle et d'inversion du sens du texte
 * retires, espaces reunis, longueur bornee.
 */
final class CellText {

    private CellText() {
    }

    static String clean(String value, int maxLength) {
        StringBuilder out = new StringBuilder();
        boolean space = false;
        for (int i = 0; i < value.length() && out.length() < maxLength; ) {
            int codePoint = value.codePointAt(i);
            i += Character.charCount(codePoint);
            if (Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)
                    || Character.isISOControl(codePoint)) {
                space = !out.isEmpty();
            } else if (!FileNames.isBidiSpoofing(codePoint)) {
                if (space) {
                    out.append(' ');
                    space = false;
                }
                out.appendCodePoint(codePoint);
            }
        }
        return out.toString();
    }
}
