package ma.agencysuite.dataexchange.api;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import ma.agencysuite.dataexchange.application.ExportException;
import ma.agencysuite.shared.export.InvalidExportFilterException;
import ma.agencysuite.shared.i18n.SupportedLocale;
import ma.agencysuite.shared.web.ValidationError;
import ma.agencysuite.shared.web.ValidationErrorCode;
import ma.agencysuite.shared.web.ValidationErrors;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Refus d'un export au format RFC 9457 ; aucun message ne reprend une valeur de filtre. */
@RestControllerAdvice
class ExportProblemHandler {

    private static final String TYPE_PREFIX = "urn:agencysuite:problem:";

    private final MessageSource messages;

    ExportProblemHandler(MessageSource messages) {
        this.messages = messages;
    }

    @ExceptionHandler(ExportException.TooLarge.class)
    ResponseEntity<ProblemDetail> tooLarge(ExportException.TooLarge e, Locale locale) {
        ProblemDetail problem = problem(HttpStatus.UNPROCESSABLE_CONTENT, "export-too-large", locale, e.getRows(),
                e.getMaxRows());
        problem.setProperty("rows", e.getRows());
        problem.setProperty("maxRows", e.getMaxRows());
        return ResponseEntity.status(HttpStatus.UNPROCESSABLE_CONTENT).body(problem);
    }

    @ExceptionHandler(ExportException.Busy.class)
    ResponseEntity<ProblemDetail> busy(ExportException.Busy e, Locale locale) {
        ProblemDetail problem = problem(HttpStatus.SERVICE_UNAVAILABLE, "export-busy", locale);
        problem.setProperty("retryAfterSeconds", e.getRetryAfterSeconds());
        return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                .header(HttpHeaders.RETRY_AFTER, Long.toString(e.getRetryAfterSeconds()))
                .body(problem);
    }

    /**
     * Valeur de filtre inconnue transmise par un autre appelant que le contrôleur (qui filtre déjà par {@code @Pattern}) :
     * le même 400 {@code validation-failed} que les listes, avec le nom du paramètre et un code, jamais la valeur.
     */
    @ExceptionHandler(InvalidExportFilterException.class)
    ResponseEntity<ProblemDetail> invalidFilter(InvalidExportFilterException e, Locale requested) {
        Locale locale = SupportedLocale.from(requested).locale();
        ProblemDetail problem = ProblemDetail.forStatus(HttpStatus.BAD_REQUEST);
        problem.setType(URI.create(TYPE_PREFIX + "validation-failed"));
        problem.setTitle(messages.getMessage(
                "problemDetail.title.org.springframework.web.method.annotation.HandlerMethodValidationException", null,
                locale));
        problem.setDetail(messages.getMessage(
                "problemDetail.org.springframework.web.method.annotation.HandlerMethodValidationException", null,
                locale));
        problem.setProperty(ValidationErrors.PROPERTY,
                List.of(new ValidationError(e.getField(), ValidationErrorCode.INVALID_FORMAT)));
        return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(problem);
    }

    private ProblemDetail problem(HttpStatus status, String code, Locale requested, Object... arguments) {
        Locale locale = SupportedLocale.from(requested).locale();
        ProblemDetail problem = ProblemDetail.forStatus(status);
        problem.setType(URI.create(TYPE_PREFIX + code));
        problem.setTitle(messages.getMessage("problem." + code + ".title", null, locale));
        problem.setDetail(messages.getMessage("problem." + code + ".detail",
                arguments.length == 0 ? null : arguments, locale));
        return problem;
    }
}
