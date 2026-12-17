package ma.agencysuite.dataexchange.api;

import java.net.URI;
import java.util.Locale;
import ma.agencysuite.dataexchange.application.ImportException;
import ma.agencysuite.shared.i18n.SupportedLocale;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Erreurs du module au format RFC 9457 ; aucun message ne reprend un nom de fichier ni une valeur. */
@RestControllerAdvice
class ImportProblemHandler {

    private static final String TYPE_PREFIX = "urn:agencysuite:problem:";

    private final MessageSource messages;

    ImportProblemHandler(MessageSource messages) {
        this.messages = messages;
    }

    @ExceptionHandler(ImportException.NotFound.class)
    ResponseEntity<ProblemDetail> notFound(ImportException.NotFound e, Locale locale) {
        return problem(HttpStatus.NOT_FOUND, "not-found", locale);
    }

    @ExceptionHandler(ImportException.PermissionRequired.class)
    ResponseEntity<ProblemDetail> permissionRequired(ImportException.PermissionRequired e, Locale locale) {
        String code = e.getPermission().code();
        ResponseEntity<ProblemDetail> response = problem(HttpStatus.FORBIDDEN, "permission-denied", locale, code);
        response.getBody().setProperty("permission", code);
        return response;
    }

    @ExceptionHandler(ImportException.LengthRequired.class)
    ResponseEntity<ProblemDetail> lengthRequired(ImportException.LengthRequired e, Locale locale) {
        return problem(HttpStatus.LENGTH_REQUIRED, "length-required", locale);
    }

    @ExceptionHandler(ImportException.TooLarge.class)
    ResponseEntity<ProblemDetail> tooLarge(ImportException.TooLarge e, Locale locale) {
        ResponseEntity<ProblemDetail> response = problem(HttpStatus.CONTENT_TOO_LARGE, "file-too-large", locale);
        response.getBody().setProperty("maxBytes", e.getMaxBytes());
        return response;
    }

    @ExceptionHandler(ImportException.Rejected.class)
    ResponseEntity<ProblemDetail> rejected(ImportException.Rejected e, Locale locale) {
        return problem(HttpStatus.UNSUPPORTED_MEDIA_TYPE, e.getReason().code(), locale);
    }

    @ExceptionHandler(ImportException.NotCancellable.class)
    ResponseEntity<ProblemDetail> notCancellable(ImportException.NotCancellable e, Locale locale) {
        return problem(HttpStatus.CONFLICT, "import-not-cancellable", locale);
    }

    @ExceptionHandler(ImportException.InvalidState.class)
    ResponseEntity<ProblemDetail> invalidState(ImportException.InvalidState e, Locale locale) {
        return problem(HttpStatus.CONFLICT, "import-invalid-state", locale);
    }

    @ExceptionHandler(ImportException.InvalidMapping.class)
    ResponseEntity<ProblemDetail> invalidMapping(ImportException.InvalidMapping e, Locale locale) {
        return problem(HttpStatus.BAD_REQUEST, "import-invalid-mapping", locale);
    }

    @ExceptionHandler(ImportException.MissingRequiredFields.class)
    ResponseEntity<ProblemDetail> missingRequired(ImportException.MissingRequiredFields e, Locale locale) {
        ResponseEntity<ProblemDetail> response = problem(HttpStatus.BAD_REQUEST, "import-mapping-missing-required",
                locale);
        response.getBody().setProperty("missingFields", e.getFields());
        return response;
    }

    @ExceptionHandler(ImportException.FieldNotAllowed.class)
    ResponseEntity<ProblemDetail> fieldNotAllowed(ImportException.FieldNotAllowed e, Locale locale) {
        ResponseEntity<ProblemDetail> response = problem(HttpStatus.BAD_REQUEST, "import-field-not-allowed", locale);
        response.getBody().setProperty("fields", e.getFields());
        return response;
    }

    @ExceptionHandler(ImportException.NotOwner.class)
    ResponseEntity<ProblemDetail> notOwner(ImportException.NotOwner e, Locale locale) {
        return problem(HttpStatus.FORBIDDEN, "import-not-owner", locale);
    }

    @ExceptionHandler(ImportException.InvalidForceRows.class)
    ResponseEntity<ProblemDetail> invalidForceRows(ImportException.InvalidForceRows e, Locale locale) {
        return problem(HttpStatus.BAD_REQUEST, "import-invalid-force-rows", locale);
    }

    private ResponseEntity<ProblemDetail> problem(HttpStatus status, String code, Locale requested,
            Object... arguments) {
        Locale locale = SupportedLocale.from(requested).locale();
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setType(URI.create(TYPE_PREFIX + code));
        problem.setTitle(messages.getMessage("problem." + code + ".title", null, locale));
        problem.setDetail(messages.getMessage("problem." + code + ".detail",
                arguments.length == 0 ? null : arguments, locale));
        return ResponseEntity.status(status).body(problem);
    }
}
