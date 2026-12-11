package ma.agencysuite.files.api;

import ma.agencysuite.files.FileWorkspaceType;
import ma.agencysuite.files.application.FilesException;

/** Type d'espace tel qu'il s'ecrit dans l'adresse ({@code customer} ou {@code traveler}). L'espace interne a son adresse propre. */
final class WorkspacePaths {

    private WorkspacePaths() {
    }

    /**
     * @throws FilesException.NotFound pour tout autre texte (404, comme une fiche inconnue)
     */
    static FileWorkspaceType parse(String type) {
        return switch (type) {
            case "customer" -> FileWorkspaceType.CUSTOMER;
            case "traveler" -> FileWorkspaceType.TRAVELER;
            default -> throw new FilesException.NotFound();
        };
    }
}
