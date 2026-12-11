package ma.agencysuite.files.api;

import io.swagger.v3.oas.annotations.media.Schema;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.util.UUID;

/**
 * Corps des requetes de gestion des dossiers et des fichiers. Le <b>contenu</b> d'un nom (longueur, caracteres) est juge
 * par le module {@code application} (400 {@code invalid-folder-name} ou {@code invalid-file-name}) ; ici seulement la
 * presence et un plafond qui evite de charger un corps demesure.
 */
final class FileRequests {

    private FileRequests() {
    }

    /** POST /folders/{id}/folders, POST /workspaces/.../folders, PATCH /folders/{id}. */
    record FolderNameRequest(@NotNull @Size(max = 1000) String name) {
    }

    /** PATCH /files/{id}. */
    record FileNameRequest(@NotNull @Size(max = 1000) String name) {
    }

    /** POST /folders/{id}/move. */
    record MoveFolderRequest(
            @Schema(nullable = true, description = "Dossier d'arrivee ; absent ou nul : a la racine de l'espace")
            UUID parentId) {
    }

    /** POST /files/{id}/move. */
    record MoveFileRequest(@NotNull UUID folderId) {
    }
}
