package ma.agencysuite.dataexchange.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.io.IOException;
import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import ma.agencysuite.dataexchange.api.ImportResponses.ConfirmRequest;
import ma.agencysuite.dataexchange.api.ImportResponses.ImportPage;
import ma.agencysuite.dataexchange.api.ImportResponses.ImportResponse;
import ma.agencysuite.dataexchange.api.ImportResponses.MappingRequest;
import ma.agencysuite.dataexchange.api.ImportResponses.RowPage;
import ma.agencysuite.dataexchange.application.ImportJobs;
import ma.agencysuite.dataexchange.application.ImportPreviews;
import ma.agencysuite.dataexchange.application.ImportTemplates;
import ma.agencysuite.dataexchange.application.ImportUploads;
import ma.agencysuite.dataexchange.domain.ImportEntityType;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.domain.ImportRowStatus;
import ma.agencysuite.shared.i18n.SupportedLocale;
import ma.agencysuite.shared.security.PermissionCode;
import ma.agencysuite.shared.security.RequiresPermission;
import org.springframework.context.MessageSource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Imports de l'agence courante. Toutes les routes exigent {@code data.import}. */
@RestController
@RequestMapping("/api/v1/imports")
@RequiresPermission(PermissionCode.DATA_IMPORT)
@Tag(name = "imports", description = "Import de fiches depuis Excel ou CSV")
class ImportsController {

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private final ImportUploads uploads;
    private final ImportJobs jobs;
    private final ImportTemplates templates;
    private final ImportPreviews previews;
    private final MessageSource messages;

    ImportsController(ImportUploads uploads, ImportJobs jobs, ImportTemplates templates, ImportPreviews previews,
            MessageSource messages) {
        this.uploads = uploads;
        this.jobs = jobs;
        this.previews = previews;
        this.templates = templates;
        this.messages = messages;
    }

    @GetMapping("/templates/customers")
    @Operation(summary = "Modele .xlsx d'import des clients, dans la langue de l'utilisateur",
            description = "Titres traduits, feuille d'instructions, listes deroulantes pour le type et la source. "
                    + "Aucune donnee.")
    @ApiResponse(responseCode = "200", description = "Classeur",
            content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "403", description = "Permission data.import absente")
    ResponseEntity<byte[]> customerTemplate(Locale locale) {
        return template(ImportEntityType.CUSTOMER, "modele-clients.xlsx", locale);
    }

    @GetMapping("/templates/travelers")
    @Operation(summary = "Modele .xlsx d'import des voyageurs, dans la langue de l'utilisateur",
            description = "Titres traduits, feuille d'instructions, liste deroulante pour le sexe. Aucune donnee.")
    @ApiResponse(responseCode = "200", description = "Classeur",
            content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "403", description = "Permission data.import absente")
    ResponseEntity<byte[]> travelerTemplate(Locale locale) {
        return template(ImportEntityType.TRAVELER, "modele-voyageurs.xlsx", locale);
    }

    @GetMapping("/templates/suppliers")
    @Operation(summary = "Modele .xlsx d'import des fournisseurs, dans la langue de l'utilisateur",
            description = "Titres traduits, feuille d'instructions, liste deroulante pour le type. Aucune donnee.")
    @ApiResponse(responseCode = "200", description = "Classeur",
            content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "403", description = "Permission data.import absente")
    ResponseEntity<byte[]> supplierTemplate(Locale locale) {
        return template(ImportEntityType.SUPPLIER, "modele-fournisseurs.xlsx", locale);
    }

    private ResponseEntity<byte[]> template(ImportEntityType type, String fileName, Locale locale) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(XLSX))
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(fileName).build().toString())
                .body(templates.template(type, SupportedLocale.from(locale)));
    }

    @PostMapping(consumes = MediaType.APPLICATION_OCTET_STREAM_VALUE)
    @Operation(summary = "Deposer un fichier a importer (corps brut, sans multipart)",
            description = "Corps = le contenu (.xlsx sans macros, ou CSV en UTF-8, 5 Mio au plus). Nom dans "
                    + "X-File-Name (RFC 5987), Content-Length obligatoire. L'antivirus puis la lecture sont faits en "
                    + "tache de fond : suivre l'etat par GET /api/v1/imports/{id}.")
    @ApiResponse(responseCode = "202", description = "Depose ; en-tete Location")
    @ApiResponse(responseCode = "400", description = "Nom invalide ou entityType inconnu")
    @ApiResponse(responseCode = "403", description = "Permission data.import absente, ou identity.read absente pour "
            + "un import de voyageurs (permission-denied, propriete permission)")
    @ApiResponse(responseCode = "411", description = "Content-Length absent")
    @ApiResponse(responseCode = "413", description = "Plus de 5 Mio")
    @ApiResponse(responseCode = "415", description = "Fichier refuse (voir le type du probleme)")
    ResponseEntity<ImportResponse> upload(@RequestParam ImportEntityType entityType,
            @Parameter(description = "Nom du fichier, RFC 5987 : UTF-8''<pourcentage-encode>")
            @RequestHeader(name = "X-File-Name", required = false) String fileName,
            HttpServletRequest request, Locale locale) throws IOException {
        ImportJob job = uploads.upload(entityType, fileName, request.getContentLengthLong(), request.getInputStream());
        return ResponseEntity.accepted()
                .location(URI.create("/api/v1/imports/" + job.getId()))
                .body(response(job, locale, true));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Etat d'un import : statut, colonnes detectees, correspondance proposee")
    @ApiResponse(responseCode = "200", description = "Import")
    @ApiResponse(responseCode = "404", description = "Import inconnu dans l'agence")
    ImportResponse get(@PathVariable UUID id, Locale locale) {
        return response(jobs.get(id), locale, true);
    }

    @GetMapping
    @Operation(summary = "Historique des imports de l'agence, du plus recent au plus ancien")
    @ApiResponse(responseCode = "200", description = "Page d'imports")
    ImportPage history(@RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(ImportJobs.MAX_PAGE_SIZE) int size, Locale locale) {
        return ImportPage.from(jobs.history(page, size), job -> response(job, locale, false));
    }

    @PutMapping("/{id}/mapping")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Choisir la correspondance des colonnes : la validation est faite en tache de fond")
    @ApiResponse(responseCode = "202", description = "Validation demandee")
    @ApiResponse(responseCode = "400", description = "Correspondance invalide, ou champ obligatoire sans colonne "
            + "(import-mapping-missing-required, propriete missingFields), ou champ d'identite sans identity.read "
            + "(import-field-not-allowed, propriete fields)")
    @ApiResponse(responseCode = "403", description = "Import depose par un autre utilisateur (import-not-owner)")
    @ApiResponse(responseCode = "404", description = "Import inconnu dans l'agence")
    @ApiResponse(responseCode = "409", description = "Etat incompatible (import-invalid-state)")
    ImportResponse chooseMapping(@PathVariable UUID id, @Valid @RequestBody MappingRequest request, Locale locale) {
        return response(previews.chooseMapping(id, request.version(), request.mapping()), locale, true);
    }

    @GetMapping("/{id}/rows")
    @Operation(summary = "Lignes de l'apercu, par numero de ligne du fichier")
    @ApiResponse(responseCode = "200", description = "Page de lignes")
    @ApiResponse(responseCode = "404", description = "Import inconnu dans l'agence")
    RowPage rows(@PathVariable UUID id, @RequestParam(required = false) ImportRowStatus status,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "25") @Min(1) @Max(ImportJobs.MAX_PAGE_SIZE) int size) {
        return RowPage.from(previews.rows(id, status, page, size));
    }

    @PostMapping("/{id}/confirm")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Confirmer l'apercu : les lignes sont importees en tache de fond",
            description = "Les doublons ne sont importes que s'ils sont dans forceRows.")
    @ApiResponse(responseCode = "202", description = "Application demandee")
    @ApiResponse(responseCode = "400", description = "forceRows contient une ligne qui n'est pas un doublon")
    @ApiResponse(responseCode = "403", description = "Import depose par un autre utilisateur (import-not-owner)")
    @ApiResponse(responseCode = "404", description = "Import inconnu dans l'agence")
    @ApiResponse(responseCode = "409", description = "Etat incompatible (import-invalid-state)")
    ImportResponse confirm(@PathVariable UUID id, @Valid @RequestBody ConfirmRequest request, Locale locale) {
        List<Integer> forced = request.forceRows() == null ? List.of() : request.forceRows();
        return response(previews.confirm(id, request.version(), forced), locale, false);
    }

    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(summary = "Abandonner un import avant son application : le fichier est efface tout de suite")
    @ApiResponse(responseCode = "204", description = "Abandonne")
    @ApiResponse(responseCode = "404", description = "Import inconnu dans l'agence")
    @ApiResponse(responseCode = "409", description = "Plus abandonnable (import-not-cancellable)")
    void cancel(@PathVariable UUID id) {
        jobs.cancel(id);
    }

    private ImportResponse response(ImportJob job, Locale requested, boolean withColumns) {
        String code = job.getRejectionCode();
        String message = code == null ? null : messages.getMessage("problem." + code + ".detail", null,
                SupportedLocale.from(requested).locale());
        return ImportResponse.from(job, message, withColumns, jobs.showsSamples(job));
    }
}
