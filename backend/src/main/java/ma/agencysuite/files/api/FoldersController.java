package ma.agencysuite.files.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import java.util.UUID;
import ma.agencysuite.files.FileWorkspaceType;
import ma.agencysuite.files.api.FileRequests.FolderNameRequest;
import ma.agencysuite.files.api.FileRequests.MoveFolderRequest;
import ma.agencysuite.files.api.FileResponses.FolderResponse;
import ma.agencysuite.files.application.FolderManagement;
import ma.agencysuite.files.application.WorkspaceFolders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Dossiers des espaces de fichiers (client, voyageur, interne) : ouverture d'un espace, creation, renommage, deplacement
 * et suppression des dossiers des utilisateurs. Aucune logique metier ici (voir {@link FolderManagement}). Ouvrir un
 * espace cree son arborescence type a la premiere ouverture (idempotent, sur par concurrence) : un {@code GET} dont
 * l'effet de bord se limite a cette creation, que tout utilisateur de l'agence peut declencher. L'agence vient du jeton ;
 * un espace ou un dossier d'une autre agence donne 404.
 */
@RestController
@RequestMapping("/api/v1/files")
@Tag(name = "files", description = "Dossiers et fichiers des clients, des voyageurs et de l'agence. Les contenus sont "
        + "chiffres, analyses par l'antivirus avant tout telechargement, et comptes dans le quota du palier.")
class FoldersController {

    private final WorkspaceFolders workspaces;
    private final FolderManagement management;

    FoldersController(WorkspaceFolders workspaces, FolderManagement management) {
        this.workspaces = workspaces;
        this.management = management;
    }

    // ---- ouvrir un espace

    @GetMapping("/workspaces/{type}/{workspaceId}/folders")
    @Operation(summary = "Dossiers de l'espace d'un client ou d'un voyageur (cree l'arborescence type au besoin)",
            description = "Client : Identite (sensible), Contrats, Factures, Divers. Voyageur : Identite (sensible), "
                    + "Visas, Divers. Les noms des dossiers types sont des cles (systemKey) que l'interface traduit. "
                    + "Les dossiers des utilisateurs suivent, avec leur parentId. Sans la permission identity.read, "
                    + "les dossiers sensibles ne sont pas listes. Une fiche archivee reste consultable.")
    @ApiResponse(responseCode = "200", description = "Dossiers de l'espace, types d'abord")
    @ApiResponse(responseCode = "404", description = "Type d'espace inconnu (customer ou traveler), ou fiche inconnue "
            + "dans l'agence")
    List<FolderResponse> workspace(
            @Parameter(description = "customer ou traveler") @PathVariable String type,
            @Parameter(description = "Identifiant du client ou du voyageur") @PathVariable UUID workspaceId) {
        return workspaces.open(WorkspacePaths.parse(type), workspaceId).stream().map(FolderResponse::from).toList();
    }

    @GetMapping("/workspaces/internal/folders")
    @Operation(summary = "Dossiers de l'espace interne de l'agence (cree l'arborescence type au besoin)",
            description = "Agence, Modeles, Divers. Les noms sont des cles (systemKey) que l'interface traduit.")
    @ApiResponse(responseCode = "200", description = "Dossiers de l'espace interne, types d'abord")
    List<FolderResponse> internal() {
        return workspaces.open(FileWorkspaceType.INTERNAL, null).stream().map(FolderResponse::from).toList();
    }

    // ---- creer

    @PostMapping("/workspaces/{type}/{workspaceId}/folders")
    @Operation(summary = "Creer un dossier a la racine de l'espace d'un client ou d'un voyageur",
            description = "Le nom suit les regles d'un nom de fichier (1 a 255 caracteres, sans caractere de controle ni "
                    + "separateur) ; il est unique parmi les dossiers de la racine et n'est jamais celui (casse "
                    + "ignoree) d'un dossier type de l'espace. L'arborescence type est creee d'abord si elle manque.")
    @ApiResponse(responseCode = "201", description = "Dossier cree ; en-tete Location")
    @ApiResponse(responseCode = "400", description = "Nom invalide (invalid-folder-name)")
    @ApiResponse(responseCode = "404", description = "Type d'espace inconnu, ou fiche inconnue dans l'agence")
    @ApiResponse(responseCode = "409", description = "Fiche archivee (workspace-archived), nom deja pris "
            + "(folder-name-taken) ou reserve a un dossier type (folder-name-reserved)")
    ResponseEntity<FolderResponse> createInWorkspace(@PathVariable String type, @PathVariable UUID workspaceId,
            @Valid @RequestBody FolderNameRequest request) {
        return created(FolderResponse.from(
                management.createInWorkspace(WorkspacePaths.parse(type), workspaceId, request.name())));
    }

    @PostMapping("/workspaces/internal/folders")
    @Operation(summary = "Creer un dossier a la racine de l'espace interne de l'agence",
            description = "Memes regles que pour un client ou un voyageur.")
    @ApiResponse(responseCode = "201", description = "Dossier cree ; en-tete Location")
    @ApiResponse(responseCode = "400", description = "Nom invalide (invalid-folder-name)")
    @ApiResponse(responseCode = "409", description = "Nom deja pris (folder-name-taken) ou reserve a un dossier type "
            + "(folder-name-reserved)")
    ResponseEntity<FolderResponse> createInternal(@Valid @RequestBody FolderNameRequest request) {
        return created(FolderResponse.from(
                management.createInWorkspace(FileWorkspaceType.INTERNAL, null, request.name())));
    }

    @PostMapping("/folders/{parentId}/folders")
    @Operation(summary = "Creer un sous-dossier",
            description = "Profondeur maximale 5 (un dossier type est a la profondeur 1). Un dossier cree dans un "
                    + "dossier sensible est sensible.")
    @ApiResponse(responseCode = "201", description = "Dossier cree ; en-tete Location")
    @ApiResponse(responseCode = "400", description = "Nom invalide (invalid-folder-name)")
    @ApiResponse(responseCode = "404", description = "Dossier parent inconnu, ou sensible sans identity.read")
    @ApiResponse(responseCode = "409", description = "Fiche archivee (workspace-archived), nom deja pris "
            + "(folder-name-taken) ou profondeur maximale atteinte (folder-too-deep)")
    ResponseEntity<FolderResponse> createInFolder(@PathVariable UUID parentId,
            @Valid @RequestBody FolderNameRequest request) {
        return created(FolderResponse.from(management.createInFolder(parentId, request.name())));
    }

    private static ResponseEntity<FolderResponse> created(FolderResponse folder) {
        return ResponseEntity.created(URI.create("/api/v1/files/folders/" + folder.id())).body(folder);
    }

    // ---- renommer, deplacer, supprimer

    @PatchMapping("/folders/{id}")
    @Operation(summary = "Renommer un dossier",
            description = "Un dossier type ne se renomme pas. Sans effet si le nom ne change pas.")
    @ApiResponse(responseCode = "200", description = "Dossier renomme")
    @ApiResponse(responseCode = "400", description = "Nom invalide (invalid-folder-name)")
    @ApiResponse(responseCode = "404", description = "Dossier inconnu, ou sensible sans identity.read")
    @ApiResponse(responseCode = "409", description = "Dossier type (system-folder-locked), fiche archivee, nom deja "
            + "pris (folder-name-taken) ou reserve (folder-name-reserved)")
    FolderResponse rename(@PathVariable UUID id, @Valid @RequestBody FolderNameRequest request) {
        return FolderResponse.from(management.rename(id, request.name()));
    }

    @PostMapping("/folders/{id}/move")
    @Operation(summary = "Deplacer un dossier dans le meme espace",
            description = "parentId : le dossier d'arrivee, ou absent / nul pour la racine de l'espace. Pas de cycle, "
                    + "profondeur maximale 5 pour tout le sous-arbre. Un dossier sensible ne sort pas de "
                    + "l'arborescence sensible ; un dossier qui entre dans une arborescence sensible le devient, avec "
                    + "tout ce qu'il contient (le dossier d'arrivee est introuvable sans identity.read).")
    @ApiResponse(responseCode = "200", description = "Dossier deplace")
    @ApiResponse(responseCode = "404", description = "Dossier ou dossier d'arrivee inconnu, ou sensible sans identity.read")
    @ApiResponse(responseCode = "409", description = "Dossier type (system-folder-locked), autre espace "
            + "(move-other-workspace), cycle (folder-cycle), profondeur (folder-too-deep), sortie de l'arborescence "
            + "sensible (sensitive-move-refused), nom deja pris (folder-name-taken), fiche archivee")
    FolderResponse move(@PathVariable UUID id, @Valid @RequestBody MoveFolderRequest request) {
        return FolderResponse.from(management.move(id, request.parentId()));
    }

    @DeleteMapping("/folders/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Supprimer un dossier vide",
            description = "Seulement s'il ne contient ni sous-dossier ni fichier hors corbeille. Ses fichiers de la "
                    + "corbeille sont rattaches au dossier Divers de l'espace (Identite s'il est sensible) ; l'audit "
                    + "garde leur nombre. Un dossier type ne se supprime pas.")
    @ApiResponse(responseCode = "204", description = "Dossier supprime")
    @ApiResponse(responseCode = "404", description = "Dossier inconnu, ou sensible sans identity.read")
    @ApiResponse(responseCode = "409", description = "Dossier type (system-folder-locked), dossier non vide "
            + "(folder-not-empty) ou fiche archivee (workspace-archived)")
    void delete(@PathVariable UUID id) {
        management.delete(id);
    }
}
