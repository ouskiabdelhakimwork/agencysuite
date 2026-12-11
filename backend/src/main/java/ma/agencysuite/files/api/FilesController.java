package ma.agencysuite.files.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.util.UUID;
import ma.agencysuite.files.FileWorkspaceType;
import ma.agencysuite.files.api.FileRequests.FileNameRequest;
import ma.agencysuite.files.api.FileRequests.MoveFileRequest;
import ma.agencysuite.files.api.FileResponses.FilePage;
import ma.agencysuite.files.api.FileResponses.FileResponse;
import ma.agencysuite.files.api.FileResponses.RestoredFileResponse;
import ma.agencysuite.files.api.FileResponses.UsageResponse;
import ma.agencysuite.files.application.FileCatalog;
import ma.agencysuite.files.application.FileCatalog.FileSort;
import ma.agencysuite.files.application.FileDownloads;
import ma.agencysuite.files.application.FileDownloads.FileContent;
import ma.agencysuite.files.application.FileManagement;
import ma.agencysuite.files.application.FileScans;
import ma.agencysuite.files.application.FileUploads;
import ma.agencysuite.files.application.FileUsages;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * Fichiers : depot en corps brut, liste, fiche, telechargement, relance d'analyse. Aucune logique metier ici : le
 * module {@code application} decide, ce controleur lit la requete et ecrit la reponse. Tout utilisateur de l'agence
 * depose et telecharge ; les dossiers sensibles demandent {@code identity.read} (404 sinon) ; l'agence vient du
 * jeton, jamais d'une donnee envoyee.
 */
@RestController
@RequestMapping("/api/v1/files")
class FilesController {

    /** Taille du tampon de copie du telechargement, et de la premiere lecture qui valide le debut du contenu. */
    private static final int FIRST_CHUNK = 16 * 1024;

    private final FileUploads uploads;
    private final FileCatalog catalog;
    private final FileDownloads downloads;
    private final FileScans scans;
    private final FileManagement management;
    private final FileUsages usages;

    FilesController(FileUploads uploads, FileCatalog catalog, FileDownloads downloads, FileScans scans,
            FileManagement management, FileUsages usages) {
        this.uploads = uploads;
        this.catalog = catalog;
        this.downloads = downloads;
        this.scans = scans;
        this.management = management;
        this.usages = usages;
    }

    @PostMapping(path = "/folders/{folderId}/files", consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @Operation(summary = "Deposer un fichier dans un dossier (corps brut, sans multipart)",
            description = "Corps de la requete = le contenu du fichier, Content-Type: application/octet-stream. "
                    + "Le nom est dans l'en-tete X-File-Name au format RFC 5987 (UTF-8''<pourcentage-encode>), la "
                    + "taille dans Content-Length (obligatoire). Le flux est chiffre au passage et ne touche jamais le "
                    + "disque en clair (le multipart de Spring ecrit les gros fichiers en clair). Le type est detecte "
                    + "sur le CONTENU (jamais d'apres le type annonce) : PDF, JPEG, PNG, HEIC/HEIF, Word .docx, "
                    + "Excel .xlsx, CSV et texte ; l'extension du nom doit correspondre. Le fichier est cree en "
                    + "quarantaine (status PENDING) puis analyse par l'antivirus : il n'est telechargeable qu'une fois "
                    + "CLEAN.")
    @ApiResponse(responseCode = "201", description = "Fichier depose (status PENDING) ; en-tete Location")
    @ApiResponse(responseCode = "400", description = "Nom invalide (invalid-file-name)")
    @ApiResponse(responseCode = "404", description = "Dossier inconnu, ou sensible sans la permission identity.read")
    @ApiResponse(responseCode = "409", description = "Fiche du client ou du voyageur archivee (workspace-archived)")
    @ApiResponse(responseCode = "411", description = "Content-Length absent (length-required)")
    @ApiResponse(responseCode = "413", description = "Fichier trop gros (file-too-large) ou quota du palier atteint "
            + "(storage-quota-exceeded)")
    @ApiResponse(responseCode = "415", description = "Type refuse (file-type-rejected, raison dans reason) ou "
            + "Content-Type de la requete autre que application/octet-stream")
    ResponseEntity<FileResponse> upload(@PathVariable UUID folderId,
            @Parameter(description = "Nom du fichier, RFC 5987 : UTF-8''<pourcentage-encode>")
            @RequestHeader(name = "X-File-Name", required = false) String fileName,
            HttpServletRequest request) throws IOException {
        // Aucun @RequestBody ni multipart : le flux de la requete va tel quel au chiffrement
        FileResponse created = FileResponse.from(
                uploads.upload(folderId, fileName, request.getContentLengthLong(), request.getInputStream()));
        URI location = URI.create("/api/v1/files/" + created.id());
        return ResponseEntity.created(location).body(created);
    }

    @GetMapping("/folders/{folderId}/files")
    @Operation(summary = "Lister les fichiers d'un dossier (hors corbeille)",
            description = "Les fichiers en quarantaine ou infectes sont listes avec leur statut ; seuls les fichiers "
                    + "CLEAN sont telechargeables. Les envois en cours ne sont pas listes.")
    @ApiResponse(responseCode = "200", description = "Page de fichiers")
    @ApiResponse(responseCode = "400", description = "Parametre invalide (taille de 1 a 100, tri inconnu)")
    @ApiResponse(responseCode = "404", description = "Dossier inconnu, ou sensible sans la permission identity.read")
    FilePage list(@PathVariable UUID folderId,
            @Parameter(description = "Numero de page, a partir de 0") @RequestParam(defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Taille de la page (1 a 100)")
            @RequestParam(defaultValue = "25") @Min(1) @Max(FileCatalog.MAX_PAGE_SIZE) int size,
            @Parameter(description = "name (defaut) ou -createdAt (les plus recents d'abord)")
            @RequestParam(defaultValue = "name") @Pattern(regexp = "name|-createdAt") String sort) {
        return FilePage.from(catalog.list(folderId, "name".equals(sort) ? FileSort.NAME : FileSort.NEWEST, page, size));
    }

    @GetMapping("/files/{id}")
    @Operation(summary = "Fiche d'un fichier")
    @ApiResponse(responseCode = "200", description = "Fiche du fichier (status, motif si infecte)")
    @ApiResponse(responseCode = "404", description = "Fichier inconnu, supprime, ou sensible sans identity.read")
    FileResponse get(@PathVariable UUID id) {
        return FileResponse.from(catalog.get(id));
    }

    @GetMapping("/files/{id}/content")
    @Operation(summary = "Telecharger le contenu d'un fichier (CLEAN seulement)",
            description = "Contenu dechiffre en flux. En-tetes : Content-Type = type detecte, Content-Disposition: "
                    + "attachment (nom encode RFC 6266/5987), X-Content-Type-Options: nosniff, Cache-Control: "
                    + "no-store, Content-Security-Policy: sandbox, Content-Length = taille du fichier. Si le contenu "
                    + "stocke est altere, la connexion est COUPEE en cours de route (jamais terminee proprement) : le "
                    + "client voit une erreur, pas un fichier tronque. Chaque telechargement est inscrit au journal "
                    + "d'audit.")
    @ApiResponse(responseCode = "200", description = "Contenu du fichier",
            content = @Content(mediaType = "*/*", schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "404", description = "Fichier inconnu, supprime, ou sensible sans identity.read")
    @ApiResponse(responseCode = "409", description = "Fichier en quarantaine (file-quarantined) ou infecte "
            + "(file-infected) : jamais telechargeable")
    void content(@PathVariable UUID id, HttpServletResponse response) throws IOException {
        FileContent file = downloads.open(id);
        try (InputStream content = file.content()) {
            // Premiere lecture AVANT de valider les en-tetes : un contenu altere des le premier segment donne une
            // vraie erreur 500 (reponse non commencee), pas une reponse a moitie envoyee
            byte[] first = content.readNBytes(FIRST_CHUNK);
            response.setContentType(file.contentType());
            response.setContentLengthLong(file.size());
            response.setHeader(HttpHeaders.CONTENT_DISPOSITION, ContentDispositions.attachment(file.name()));
            response.setHeader("X-Content-Type-Options", "nosniff");
            response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
            response.setHeader("Content-Security-Policy", "sandbox");
            OutputStream out = response.getOutputStream();
            out.write(first);
            // Si le dechiffrement echoue ici, l'exception remonte au conteneur : la reponse est deja commencee, la
            // connexion est coupee et le client, qui attend Content-Length octets, voit une erreur (jamais un fichier
            // tronque presente comme complet)
            content.transferTo(out);
            out.flush();
        }
    }

    @PostMapping("/files/{id}/rescan")
    @Operation(summary = "Relancer l'analyse antivirus d'un fichier dont l'analyse a echoue (SCAN_FAILED)",
            description = "Reserve a l'auteur du fichier ou a la permission files.manage. Le fichier repasse en "
                    + "PENDING avec une nouvelle tache d'analyse.")
    @ApiResponse(responseCode = "200", description = "Fichier repasse en PENDING")
    @ApiResponse(responseCode = "403", description = "Ni l'auteur du fichier, ni la permission files.manage")
    @ApiResponse(responseCode = "404", description = "Fichier inconnu, supprime, ou sensible sans identity.read")
    @ApiResponse(responseCode = "409", description = "Le fichier n'est pas en SCAN_FAILED (file-not-rescannable)")
    FileResponse rescan(@PathVariable UUID id) {
        return FileResponse.from(scans.rescan(id));
    }

    // ---- gestion : renommer, deplacer, corbeille (lot 2b)

    @PatchMapping("/files/{id}")
    @Operation(summary = "Renommer un fichier",
            description = "Memes regles de nom qu'au depot ; l'extension doit rester coherente avec le type detecte "
                    + "sur le contenu. Tout utilisateur qui voit le fichier peut le renommer. Sans effet si le nom ne "
                    + "change pas.")
    @ApiResponse(responseCode = "200", description = "Fichier renomme")
    @ApiResponse(responseCode = "400", description = "Nom invalide (invalid-file-name)")
    @ApiResponse(responseCode = "404", description = "Fichier inconnu, supprime, ou sensible sans identity.read")
    @ApiResponse(responseCode = "409", description = "Fiche du client ou du voyageur archivee (workspace-archived)")
    @ApiResponse(responseCode = "415", description = "Extension incoherente avec le type detecte "
            + "(file-type-rejected, reason EXTENSION_MISMATCH)")
    FileResponse rename(@PathVariable UUID id, @Valid @RequestBody FileNameRequest request) {
        return FileResponse.from(management.rename(id, request.name()));
    }

    @PostMapping("/files/{id}/move")
    @Operation(summary = "Deplacer un fichier dans un autre dossier du meme espace",
            description = "Un fichier sensible ne sort pas d'un dossier sensible ; un fichier qui entre dans un dossier "
                    + "sensible le devient (le dossier d'arrivee est introuvable sans identity.read). Tout utilisateur "
                    + "qui voit le fichier peut le deplacer.")
    @ApiResponse(responseCode = "200", description = "Fichier deplace")
    @ApiResponse(responseCode = "404", description = "Fichier ou dossier d'arrivee inconnu, ou sensible sans identity.read")
    @ApiResponse(responseCode = "409", description = "Autre espace (move-other-workspace), sortie de l'arborescence "
            + "sensible (sensitive-move-refused) ou fiche archivee (workspace-archived)")
    FileResponse move(@PathVariable UUID id, @Valid @RequestBody MoveFileRequest request) {
        return FileResponse.from(management.move(id, request.folderId()));
    }

    @DeleteMapping("/files/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Mettre un fichier a la corbeille",
            description = "Reserve a l'auteur du fichier ou a la permission files.manage. Le fichier disparait des listes, "
                    + "n'est plus telechargeable ni analysable, et compte dans le quota jusqu'a sa purge (30 jours par "
                    + "defaut).")
    @ApiResponse(responseCode = "204", description = "Fichier a la corbeille")
    @ApiResponse(responseCode = "403", description = "Ni l'auteur du fichier, ni la permission files.manage")
    @ApiResponse(responseCode = "404", description = "Fichier inconnu, deja supprime, ou sensible sans identity.read")
    @ApiResponse(responseCode = "409", description = "Fiche du client ou du voyageur archivee (workspace-archived)")
    void delete(@PathVariable UUID id) {
        management.delete(id);
    }

    @PostMapping("/files/{id}/restore")
    @Operation(summary = "Restaurer un fichier de la corbeille",
            description = "Reserve a l'auteur du fichier ou a la permission files.manage. Le fichier est remis dans son "
                    + "dossier d'origine ; si ce dossier a ete supprime, dans le dossier Divers de l'espace (Identite "
                    + "pour un fichier sensible). La reponse donne ce dossier. Si le nom y est deja pris, un suffixe "
                    + "\" (2)\", \" (3)\"... est ajoute avant l'extension (renamed vrai).")
    @ApiResponse(responseCode = "200", description = "Fichier restaure, avec le dossier ou il a ete remis")
    @ApiResponse(responseCode = "403", description = "Ni l'auteur du fichier, ni la permission files.manage")
    @ApiResponse(responseCode = "404", description = "Fichier inconnu, pas a la corbeille, ou sensible sans identity.read")
    @ApiResponse(responseCode = "409", description = "Fiche du client ou du voyageur archivee (workspace-archived)")
    RestoredFileResponse restore(@PathVariable UUID id) {
        return RestoredFileResponse.from(management.restore(id));
    }

    @GetMapping("/workspaces/{type}/{workspaceId}/trash")
    @Operation(summary = "Corbeille de l'espace d'un client ou d'un voyageur",
            description = "Fichiers supprimes, les plus recents d'abord. Sans identity.read, les fichiers sensibles n'y "
                    + "figurent pas. Une fiche archivee reste consultable.")
    @ApiResponse(responseCode = "200", description = "Page de fichiers de la corbeille (deletedAt, deletedBy)")
    @ApiResponse(responseCode = "400", description = "Parametre de pagination invalide")
    @ApiResponse(responseCode = "404", description = "Type d'espace inconnu, ou fiche inconnue dans l'agence")
    FilePage trash(@PathVariable String type, @PathVariable UUID workspaceId,
            @Parameter(description = "Numero de page, a partir de 0") @RequestParam(defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Taille de la page (1 a 100)")
            @RequestParam(defaultValue = "25") @Min(1) @Max(FileCatalog.MAX_PAGE_SIZE) int size) {
        return FilePage.from(catalog.trash(WorkspacePaths.parse(type), workspaceId, page, size));
    }

    @GetMapping("/workspaces/internal/trash")
    @Operation(summary = "Corbeille de l'espace interne de l'agence",
            description = "Memes regles que pour un client ou un voyageur.")
    @ApiResponse(responseCode = "200", description = "Page de fichiers de la corbeille (deletedAt, deletedBy)")
    @ApiResponse(responseCode = "400", description = "Parametre de pagination invalide")
    FilePage internalTrash(
            @Parameter(description = "Numero de page, a partir de 0") @RequestParam(defaultValue = "0") @Min(0) int page,
            @Parameter(description = "Taille de la page (1 a 100)")
            @RequestParam(defaultValue = "25") @Min(1) @Max(FileCatalog.MAX_PAGE_SIZE) int size) {
        return FilePage.from(catalog.trash(FileWorkspaceType.INTERNAL, null, page, size));
    }

    @GetMapping("/usage")
    @Operation(summary = "Espace de stockage utilise et quota du palier",
            description = "Octets utilises par l'agence, corbeille comprise jusqu'a sa purge, quota du palier (zero sans "
                    + "abonnement actif) et taille maximale d'un fichier.")
    @ApiResponse(responseCode = "200", description = "Espace utilise, quota et taille maximale d'un fichier")
    UsageResponse usage() {
        return UsageResponse.from(usages.current());
    }
}
