package ma.agencysuite.files.api;

import java.net.URI;
import java.util.Locale;
import ma.agencysuite.files.application.FilesException;
import ma.agencysuite.shared.i18n.SupportedLocale;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Erreurs du module Fichiers au format RFC 9457 (meme forme que les autres modules), titres et details traduits
 * ({@code problem.<code>.title} et {@code .detail}, FR, AR, EN). Seules les exceptions metier dediees
 * ({@link FilesException}) sont traitees ici ; le conflit de version est traite dans shared. Aucun message ne reprend
 * un nom de fichier ni une valeur recue.
 */
@RestControllerAdvice
class FilesProblemHandler {

    static final String TYPE_PREFIX = "urn:agencysuite:problem:";

    private final MessageSource messages;

    FilesProblemHandler(MessageSource messages) {
        this.messages = messages;
    }

    @ExceptionHandler(FilesException.NotFound.class)
    ResponseEntity<ProblemDetail> notFound(FilesException.NotFound e, Locale locale) {
        return problem(HttpStatus.NOT_FOUND, "not-found", locale);
    }

    @ExceptionHandler(FilesException.WorkspaceArchived.class)
    ResponseEntity<ProblemDetail> workspaceArchived(FilesException.WorkspaceArchived e, Locale locale) {
        return problem(HttpStatus.CONFLICT, "workspace-archived", locale);
    }

    @ExceptionHandler(FilesException.InvalidFileName.class)
    ResponseEntity<ProblemDetail> invalidFileName(FilesException.InvalidFileName e, Locale locale) {
        return problem(HttpStatus.BAD_REQUEST, "invalid-file-name", locale);
    }

    @ExceptionHandler(FilesException.LengthRequired.class)
    ResponseEntity<ProblemDetail> lengthRequired(FilesException.LengthRequired e, Locale locale) {
        return problem(HttpStatus.LENGTH_REQUIRED, "length-required", locale);
    }

    /** La limite en octets est une donnee de configuration, pas une donnee personnelle : renvoyee en {@code maxBytes}. */
    @ExceptionHandler(FilesException.TooLarge.class)
    ResponseEntity<ProblemDetail> tooLarge(FilesException.TooLarge e, Locale locale) {
        ResponseEntity<ProblemDetail> response = problem(HttpStatus.CONTENT_TOO_LARGE, "file-too-large", locale);
        response.getBody().setProperty("maxBytes", e.getMaxBytes());
        return response;
    }

    @ExceptionHandler(FilesException.QuotaExceeded.class)
    ResponseEntity<ProblemDetail> quotaExceeded(FilesException.QuotaExceeded e, Locale locale) {
        return problem(HttpStatus.CONTENT_TOO_LARGE, "storage-quota-exceeded", locale);
    }

    /** La raison est un code technique ({@code NOT_ALLOWED}, {@code MACROS}, {@code EXTENSION_MISMATCH}), jamais le type recu. */
    @ExceptionHandler(FilesException.TypeRejected.class)
    ResponseEntity<ProblemDetail> typeRejected(FilesException.TypeRejected e, Locale locale) {
        ResponseEntity<ProblemDetail> response = problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "file-type-rejected",
                locale);
        response.getBody().setProperty("reason", e.getReason().name());
        return response;
    }

    @ExceptionHandler(FilesException.Quarantined.class)
    ResponseEntity<ProblemDetail> quarantined(FilesException.Quarantined e, Locale locale) {
        return problem(HttpStatus.CONFLICT, "file-quarantined", locale);
    }

    @ExceptionHandler(FilesException.Infected.class)
    ResponseEntity<ProblemDetail> infected(FilesException.Infected e, Locale locale) {
        return problem(HttpStatus.CONFLICT, "file-infected", locale);
    }

    @ExceptionHandler(FilesException.NotRescannable.class)
    ResponseEntity<ProblemDetail> notRescannable(FilesException.NotRescannable e, Locale locale) {
        return problem(HttpStatus.CONFLICT, "file-not-rescannable", locale);
    }

    @ExceptionHandler(FilesException.InvalidFolderName.class)
    ResponseEntity<ProblemDetail> invalidFolderName(FilesException.InvalidFolderName e, Locale locale) {
        return problem(HttpStatus.BAD_REQUEST, "invalid-folder-name", locale);
    }

    @ExceptionHandler(FilesException.FolderNameTaken.class)
    ResponseEntity<ProblemDetail> folderNameTaken(FilesException.FolderNameTaken e, Locale locale) {
        return problem(HttpStatus.CONFLICT, "folder-name-taken", locale);
    }

    @ExceptionHandler(FilesException.ReservedFolderName.class)
    ResponseEntity<ProblemDetail> reservedFolderName(FilesException.ReservedFolderName e, Locale locale) {
        return problem(HttpStatus.CONFLICT, "folder-name-reserved", locale);
    }

    @ExceptionHandler(FilesException.SystemFolderLocked.class)
    ResponseEntity<ProblemDetail> systemFolderLocked(FilesException.SystemFolderLocked e, Locale locale) {
        return problem(HttpStatus.CONFLICT, "system-folder-locked", locale);
    }

    @ExceptionHandler(FilesException.FolderNotEmpty.class)
    ResponseEntity<ProblemDetail> folderNotEmpty(FilesException.FolderNotEmpty e, Locale locale) {
        return problem(HttpStatus.CONFLICT, "folder-not-empty", locale);
    }

    @ExceptionHandler(FilesException.FolderTooDeep.class)
    ResponseEntity<ProblemDetail> folderTooDeep(FilesException.FolderTooDeep e, Locale locale) {
        return problem(HttpStatus.CONFLICT, "folder-too-deep", locale);
    }

    @ExceptionHandler(FilesException.FolderCycle.class)
    ResponseEntity<ProblemDetail> folderCycle(FilesException.FolderCycle e, Locale locale) {
        return problem(HttpStatus.CONFLICT, "folder-cycle", locale);
    }

    @ExceptionHandler(FilesException.SensitiveMoveRefused.class)
    ResponseEntity<ProblemDetail> sensitiveMoveRefused(FilesException.SensitiveMoveRefused e, Locale locale) {
        return problem(HttpStatus.CONFLICT, "sensitive-move-refused", locale);
    }

    @ExceptionHandler(FilesException.MoveToOtherWorkspace.class)
    ResponseEntity<ProblemDetail> moveToOtherWorkspace(FilesException.MoveToOtherWorkspace e, Locale locale) {
        return problem(HttpStatus.CONFLICT, "move-other-workspace", locale);
    }

    /** Meme forme que la garde @RequiresPermission (module iam) : code permission-denied et permission. */
    @ExceptionHandler(FilesException.PermissionRequired.class)
    ResponseEntity<ProblemDetail> permissionRequired(FilesException.PermissionRequired e, Locale locale) {
        String code = e.getPermission().code();
        ResponseEntity<ProblemDetail> response = problem(HttpStatus.FORBIDDEN, "permission-denied", locale, code);
        response.getBody().setProperty("permission", code);
        return response;
    }

    private ResponseEntity<ProblemDetail> problem(HttpStatus status, String code, Locale requested, Object... args) {
        Locale locale = SupportedLocale.from(requested).locale();
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setType(URI.create(TYPE_PREFIX + code));
        problem.setTitle(messages.getMessage("problem." + code + ".title", null, locale));
        problem.setDetail(messages.getMessage("problem." + code + ".detail", args, locale));
        return ResponseEntity.status(status).body(problem);
    }
}
