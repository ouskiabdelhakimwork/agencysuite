package ma.agencysuite.shared.web;

import java.util.Locale;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Erreurs standard de Spring MVC au format RFC 9457 : remplace le gestionnaire que Spring Boot
 * enregistre avec {@code spring.mvc.problemdetails.enabled} (il n'est cree qu'en l'absence d'un
 * autre {@link ResponseEntityExceptionHandler}), avec le meme rang ({@code @Order(0)}) et le meme
 * comportement : types, titres et details restent ceux des cles {@code problemDetail.*} traduites.
 *
 * <p>Ajouts : la propriete {@code errors} des 400 {@code validation-failed} issus de la
 * validation d'un corps ({@code MethodArgumentNotValidException}) ou des parametres
 * ({@code HandlerMethodValidationException}) : chemin du champ et code stable, jamais la valeur
 * recue (voir {@link ValidationErrors}) ; pour les parametres, le detail traduit retabli (voir
 * {@link #handleHandlerMethodValidationException}). Rien n'est journalise ici.
 */
@ControllerAdvice
@Order(0)
class ApiProblemHandler extends ResponseEntityExceptionHandler {

    @Override
    protected ResponseEntity<Object> handleMethodArgumentNotValid(MethodArgumentNotValidException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ex.getBody().setProperty(ValidationErrors.PROPERTY, ValidationErrors.of(ex.getBindingResult()));
        return super.handleMethodArgumentNotValid(ex, headers, status, request);
    }

    /**
     * Depuis Spring Framework 7.0.10, {@code ResponseStatusException.updateAndGetBody} resout bien le
     * detail traduit ({@code problemDetail.<classe>}), puis le remplace par la raison codee en dur de
     * {@link HandlerMethodValidationException} (« Validation failure »), faute de cle portant ce texte.
     * Le detail traduit est donc resolu de nouveau, comme Spring le fait pour les autres exceptions :
     * meme {@code MessageSource}, locale de la requete, meme cle et memes arguments.
     */
    @Override
    protected ResponseEntity<Object> handleHandlerMethodValidationException(HandlerMethodValidationException ex,
            HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ex.getBody().setProperty(ValidationErrors.PROPERTY, ValidationErrors.of(ex));
        ResponseEntity<Object> response = super.handleHandlerMethodValidationException(ex, headers, status, request);
        MessageSource messages = getMessageSource();
        if (messages != null) {
            Locale locale = LocaleContextHolder.getLocale();
            String detail = messages.getMessage(ex.getDetailMessageCode(),
                    ex.getDetailMessageArguments(messages, locale), null, locale);
            if (detail != null) {
                ex.getBody().setDetail(detail);
            }
        }
        return response;
    }
}
