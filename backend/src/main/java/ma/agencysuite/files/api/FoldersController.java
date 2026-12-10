package ma.agencysuite.files.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.List;
import java.util.UUID;
import ma.agencysuite.files.FileWorkspaceType;
import ma.agencysuite.files.api.FileResponses.FolderResponse;
import ma.agencysuite.files.application.FilesException;
import ma.agencysuite.files.application.WorkspaceFolders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Dossiers des espaces de fichiers (client, voyageur, interne). Ouvrir un espace cree son arborescence type a la
 * premiere ouverture (idempotent, sur par concurrence) : un {@code GET} dont l'effet de bord se limite a cette creation,
 * que tout utilisateur de l'agence peut declencher. L'agence vient du jeton ; un espace d'une autre agence donne 404.
 */
@RestController
@RequestMapping("/api/v1/files")
@Tag(name = "files", description = "Dossiers et fichiers des clients, des voyageurs et de l'agence. Les contenus sont "
        + "chiffres, analyses par l'antivirus avant tout telechargement, et comptes dans le quota du palier.")
class FoldersController {

    private final WorkspaceFolders workspaces;

    FoldersController(WorkspaceFolders workspaces) {
        this.workspaces = workspaces;
    }

    @GetMapping("/workspaces/{type}/{workspaceId}/folders")
    @Operation(summary = "Dossiers de l'espace d'un client ou d'un voyageur (cree l'arborescence type au besoin)",
            description = "Client : Identite (sensible), Contrats, Factures, Divers. Voyageur : Identite (sensible), "
                    + "Visas, Divers. Les noms des dossiers types sont des cles (systemKey) que l'interface traduit. "
                    + "Sans la permission identity.read, les dossiers sensibles ne sont pas listes. Une fiche archivee "
                    + "reste consultable.")
    @ApiResponse(responseCode = "200", description = "Dossiers de l'espace, types d'abord")
    @ApiResponse(responseCode = "404", description = "Type d'espace inconnu (customer ou traveler), ou fiche inconnue "
            + "dans l'agence")
    List<FolderResponse> workspace(
            @Parameter(description = "customer ou traveler") @PathVariable String type,
            @Parameter(description = "Identifiant du client ou du voyageur") @PathVariable UUID workspaceId) {
        FileWorkspaceType workspaceType = switch (type) {
            case "customer" -> FileWorkspaceType.CUSTOMER;
            case "traveler" -> FileWorkspaceType.TRAVELER;
            default -> throw new FilesException.NotFound();
        };
        return workspaces.open(workspaceType, workspaceId).stream().map(FolderResponse::from).toList();
    }

    @GetMapping("/workspaces/internal/folders")
    @Operation(summary = "Dossiers de l'espace interne de l'agence (cree l'arborescence type au besoin)",
            description = "Agence, Modeles, Divers. Les noms sont des cles (systemKey) que l'interface traduit.")
    @ApiResponse(responseCode = "200", description = "Dossiers de l'espace interne, types d'abord")
    List<FolderResponse> internal() {
        return workspaces.open(FileWorkspaceType.INTERNAL, null).stream().map(FolderResponse::from).toList();
    }
}
