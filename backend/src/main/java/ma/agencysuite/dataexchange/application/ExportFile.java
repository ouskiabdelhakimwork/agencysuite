package ma.agencysuite.dataexchange.application;

/**
 * Classeur d'un export, pret a envoyer. {@code fileName} ne contient aucune donnee personnelle ({@code clients-2026-12-17.xlsx}).
 */
public record ExportFile(String fileName, byte[] content) {
}
