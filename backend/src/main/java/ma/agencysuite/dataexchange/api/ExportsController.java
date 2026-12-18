package ma.agencysuite.dataexchange.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.time.LocalDate;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import ma.agencysuite.crm.CustomerExportApi;
import ma.agencysuite.crm.RequestExportApi;
import ma.agencysuite.crm.TravelerExportApi;
import ma.agencysuite.dataexchange.application.ExportFile;
import ma.agencysuite.dataexchange.application.ListExporter;
import ma.agencysuite.shared.i18n.SupportedLocale;
import ma.agencysuite.supplier.SupplierExportApi;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Export Excel des listes (US-305). Chaque route prend les memes parametres, avec les memes valeurs par defaut, que la
 * liste de l'ecran, sans la pagination : elle exporte toutes les lignes de la liste filtree (10 000 au plus). Pas de
 * permission propre : quiconque voit la liste peut l'exporter, avec les memes droits (la date et le lieu de naissance
 * des voyageurs demandent {@code identity.read}). L'agence vient du jeton.
 */
@RestController
@RequestMapping("/api/v1/exports")
@Tag(name = "exports", description = "Export Excel des listes (clients, voyageurs, fournisseurs, demandes)")
class ExportsController {

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final String SORT_NAMED = "name|-createdAt|-updatedAt";
    private static final String SORT_REQUESTS = "-createdAt|-statusChangedAt|departureDate";
    private static final String CUSTOMER_TYPES = "INDIVIDUAL|COMPANY";
    private static final String SUPPLIER_TYPES = "HOTEL|RIAD|TRANSPORT|AIRLINE|DMC|RESTAURANT|VENUE|GUIDE|ACTIVITY|"
            + "TECHNICAL|INSURER|OTHER";
    private static final String REQUEST_STATUSES = "NEW|QUOTING|QUOTE_SENT|WON|LOST";
    private static final String REQUEST_CHANNELS = "FORM|EMAIL|WHATSAPP|PHONE|WALK_IN";

    private final ListExporter exporter;

    ExportsController(ListExporter exporter) {
        this.exporter = exporter;
    }

    @GetMapping("/customers")
    @Operation(summary = "Exporter la liste des clients en .xlsx",
            description = "Memes filtres et meme tri que GET /api/v1/customers, sans pagination. Titres du modele "
                    + "d'import, dans la langue de l'utilisateur. 10 000 lignes au plus.")
    @ApiResponse(responseCode = "200", description = "Classeur",
            content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "400", description = "Parametre invalide")
    @ApiResponse(responseCode = "422", description = "export-too-large : plus de 10 000 lignes, filtrer")
    @ApiResponse(responseCode = "503", description = "export-busy : un autre export est en cours (Retry-After)")
    ResponseEntity<byte[]> customers(
            @Parameter(description = "Texte recherche") @RequestParam(required = false) @Size(max = 200) String q,
            @Parameter(description = "INDIVIDUAL ou COMPANY")
            @RequestParam(required = false) @Pattern(regexp = CUSTOMER_TYPES) String type,
            @Parameter(description = "Responsable") @RequestParam(required = false) UUID ownerUserId,
            @Parameter(description = "Vrai : seulement les clients archives")
            @RequestParam(defaultValue = "false") boolean archived,
            @Parameter(description = "name (defaut), -createdAt ou -updatedAt")
            @RequestParam(defaultValue = "name") @Pattern(regexp = SORT_NAMED) String sort, Locale locale) {
        return send(exporter.customers(new CustomerExportApi.Filter(q, type, ownerUserId, archived, sort),
                SupportedLocale.from(locale)));
    }

    @GetMapping("/travelers")
    @Operation(summary = "Exporter la liste des voyageurs en .xlsx",
            description = "Memes filtres et meme tri que GET /api/v1/travelers, sans pagination. Les colonnes date et "
                    + "lieu de naissance n'existent que pour qui a identity.read. 10 000 lignes au plus.")
    @ApiResponse(responseCode = "200", description = "Classeur",
            content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "400", description = "Parametre invalide")
    @ApiResponse(responseCode = "422", description = "export-too-large : plus de 10 000 lignes, filtrer")
    @ApiResponse(responseCode = "503", description = "export-busy : un autre export est en cours (Retry-After)")
    ResponseEntity<byte[]> travelers(
            @Parameter(description = "Texte recherche") @RequestParam(required = false) @Size(max = 200) String q,
            @Parameter(description = "Seulement les voyageurs rattaches a ce client")
            @RequestParam(required = false) UUID customerId,
            @Parameter(description = "Vrai : seulement les voyageurs archives")
            @RequestParam(defaultValue = "false") boolean archived,
            @Parameter(description = "name (defaut), -createdAt ou -updatedAt")
            @RequestParam(defaultValue = "name") @Pattern(regexp = SORT_NAMED) String sort, Locale locale) {
        return send(exporter.travelers(new TravelerExportApi.Filter(q, customerId, archived, sort),
                SupportedLocale.from(locale)));
    }

    @GetMapping("/suppliers")
    @Operation(summary = "Exporter la liste des fournisseurs en .xlsx",
            description = "Memes filtres et meme tri que GET /api/v1/suppliers, sans pagination. 10 000 lignes au plus.")
    @ApiResponse(responseCode = "200", description = "Classeur",
            content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "400", description = "Parametre invalide")
    @ApiResponse(responseCode = "422", description = "export-too-large : plus de 10 000 lignes, filtrer")
    @ApiResponse(responseCode = "503", description = "export-busy : un autre export est en cours (Retry-After)")
    ResponseEntity<byte[]> suppliers(
            @Parameter(description = "Texte recherche") @RequestParam(required = false) @Size(max = 200) String q,
            @Parameter(description = "Type de fournisseur")
            @RequestParam(required = false) @Pattern(regexp = SUPPLIER_TYPES) String type,
            @Parameter(description = "Ville (egalite, sans tenir compte de la casse)")
            @RequestParam(required = false) @Size(max = 100) String city,
            @Parameter(description = "Vrai : seulement les fournisseurs archives")
            @RequestParam(defaultValue = "false") boolean archived,
            @Parameter(description = "name (defaut), -createdAt ou -updatedAt")
            @RequestParam(defaultValue = "name") @Pattern(regexp = SORT_NAMED) String sort, Locale locale) {
        return send(exporter.suppliers(new SupplierExportApi.Filter(q, type, city, archived, sort),
                SupportedLocale.from(locale)));
    }

    @GetMapping("/requests")
    @Operation(summary = "Exporter la liste des demandes en .xlsx",
            description = "Memes filtres et meme tri que GET /api/v1/requests, sans pagination. Montant et devise du "
                    + "budget dans deux colonnes. 10 000 lignes au plus.")
    @ApiResponse(responseCode = "200", description = "Classeur",
            content = @Content(mediaType = XLSX, schema = @Schema(type = "string", format = "binary")))
    @ApiResponse(responseCode = "400", description = "Parametre invalide")
    @ApiResponse(responseCode = "422", description = "export-too-large : plus de 10 000 lignes, filtrer")
    @ApiResponse(responseCode = "503", description = "export-busy : un autre export est en cours (Retry-After)")
    ResponseEntity<byte[]> requests(
            @Parameter(description = "Statut ; repetable (?status=NEW&status=QUOTING)")
            @RequestParam(required = false) Set<@Pattern(regexp = REQUEST_STATUSES) String> status,
            @Parameter(description = "Responsable") @RequestParam(required = false) UUID ownerUserId,
            @Parameter(description = "Client") @RequestParam(required = false) UUID customerId,
            @Parameter(description = "Canal")
            @RequestParam(required = false) @Pattern(regexp = REQUEST_CHANNELS) String channel,
            @Parameter(description = "Creees a partir de ce jour (inclus, UTC)")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdFrom,
            @Parameter(description = "Creees jusqu'a ce jour (inclus, UTC)")
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate createdTo,
            @Parameter(description = "Texte recherche") @RequestParam(required = false) @Size(max = 200) String q,
            @Parameter(description = "-createdAt (defaut), -statusChangedAt ou departureDate")
            @RequestParam(defaultValue = "-createdAt") @Pattern(regexp = SORT_REQUESTS) String sort, Locale locale) {
        return send(exporter.requests(new RequestExportApi.Filter(status, ownerUserId, customerId, channel,
                createdFrom, createdTo, q, sort), SupportedLocale.from(locale)));
    }

    /** Les octets sont deja produits et le classeur ferme : l'envoi ne retient plus la place d'export. */
    private static ResponseEntity<byte[]> send(ExportFile file) {
        return ResponseEntity.ok()
                .contentType(MediaType.parseMediaType(XLSX))
                .cacheControl(CacheControl.noStore())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName()).build().toString())
                .body(file.content());
    }
}
