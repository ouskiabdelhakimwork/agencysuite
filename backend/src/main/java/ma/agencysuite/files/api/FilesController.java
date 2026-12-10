package ma.agencysuite.files.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Pattern;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.util.UUID;
import ma.agencysuite.files.api.FileResponses.FilePage;
import ma.agencysuite.files.api.FileResponses.FileResponse;
import ma.agencysuite.files.application.FileCatalog;
import ma.agencysuite.files.application.FileCatalog.FileSort;
import ma.agencysuite.files.application.FileDownloads;
import ma.agencysuite.files.application.FileDownloads.FileContent;
import ma.agencysuite.files.application.FileScans;
import ma.agencysuite.files.application.FileUploads;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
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

    FilesController(FileUploads uploads, FileCatalog catalog, FileDownloads downloads, FileScans scans) {
        this.uploads = uploads;
        this.catalog = catalog;
        this.downloads = downloads;
        this.scans = scans;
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
}
