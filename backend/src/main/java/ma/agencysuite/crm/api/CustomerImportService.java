package ma.agencysuite.crm.api;

import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import ma.agencysuite.crm.CustomerImportApi;
import ma.agencysuite.crm.api.CustomerRequests.CreateCustomerRequest;
import ma.agencysuite.crm.application.CustomerRegistry;
import ma.agencysuite.crm.application.InvalidOwnerException;
import ma.agencysuite.crm.application.PossibleDuplicateException;
import ma.agencysuite.crm.application.PossibleDuplicateException.Candidate;
import ma.agencysuite.crm.domain.Customer;
import ma.agencysuite.crm.domain.CustomerSource;
import ma.agencysuite.crm.domain.CustomerType;
import ma.agencysuite.shared.web.ValidationErrors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;

/**
 * {@link CustomerImportApi}, place a cote de la requete de creation pour la reutiliser telle quelle : la validation est
 * celle de {@code @Valid} sur {@code POST /api/v1/customers}.
 */
@Component
class CustomerImportService implements CustomerImportApi {

    private static final String LEGAL_IDENTIFIERS = "legalIdentifiersOnlyForCompany";

    private final CustomerRegistry registry;
    private final SpringValidatorAdapter validator;

    CustomerImportService(CustomerRegistry registry, Validator validator) {
        this.registry = registry;
        this.validator = new SpringValidatorAdapter(validator);
    }

    @Override
    public Check validate(CustomerImport customer) {
        CreateCustomerRequest request = request(customer, false);
        List<FieldError> errors = errors(customer, request);
        if (!errors.isEmpty()) {
            return new Check(errors, new Identifiers(null, null, null));
        }
        // Une fiche jamais enregistree : la normalisation est celle de l'entite, non recopiee
        Customer draft = Customer.create(request.toData());
        return new Check(errors, new Identifiers(draft.getEmail(), draft.getPhone(), draft.getIce()));
    }

    @Override
    public List<Match> findDuplicates(Identifiers identifiers) {
        return registry.duplicateCandidates(identifiers.email(), identifiers.phone(), identifiers.ice(), null).stream()
                .map(candidate -> new Match(candidate.id(), candidate.name()))
                .toList();
    }

    @Override
    public List<Match> findByIds(Collection<UUID> ids) {
        return registry.activeAmong(ids).stream()
                .map(customer -> new Match(customer.getId(), customer.getName()))
                .toList();
    }

    @Override
    public Creation create(CustomerImport customer, boolean confirmDuplicate) {
        CreateCustomerRequest request = request(customer, confirmDuplicate);
        List<FieldError> errors = errors(customer, request);
        if (!errors.isEmpty()) {
            return new Rejected(errors);
        }
        try {
            return new Created(registry.create(request.toData(), request.confirmDuplicate()).customer().getId());
        } catch (PossibleDuplicateException e) {
            return new Duplicate(e.getCandidates().stream()
                    .map(Candidate.class::cast)
                    .map(candidate -> new Match(candidate.id(), candidate.name()))
                    .toList());
        } catch (InvalidOwnerException e) {
            return new Rejected(List.of(new FieldError("ownerUserId", "INVALID")));
        } catch (DataIntegrityViolationException e) {
            return new Rejected(List.of(new FieldError(null, "INVALID")));
        }
    }

    private static CreateCustomerRequest request(CustomerImport customer, boolean confirmDuplicate) {
        return new CreateCustomerRequest(constant(CustomerType.class, customer.type()), customer.name(), customer.ice(),
                customer.ifNumber(), customer.rc(), customer.email(), customer.phone(), customer.addressLine(),
                customer.city(), customer.country(), customer.preferredLocale(), customer.sector(),
                constant(CustomerSource.class, customer.source()), customer.ownerUserId(), customer.notes(),
                confirmDuplicate);
    }

    private List<FieldError> errors(CustomerImport customer, CreateCustomerRequest request) {
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(request, "customer");
        validator.validate(request, result);
        List<FieldError> errors = new ArrayList<>();
        ValidationErrors.of(result).forEach(error -> {
            if (LEGAL_IDENTIFIERS.equals(error.field())) {
                // La regle porte sur l'objet : l'erreur est rendue sur les colonnes en cause
                addIfPresent(errors, "ice", request.ice(), error.code().name());
                addIfPresent(errors, "ifNumber", request.ifNumber(), error.code().name());
                addIfPresent(errors, "rc", request.rc(), error.code().name());
            } else {
                errors.add(new FieldError(error.field(), error.code().name()));
            }
        });
        // Un code de liste inconnu ne peut pas entrer dans la requete
        if (request.source() == null && customer.source() != null && !customer.source().isBlank()) {
            errors.add(new FieldError("source", "INVALID"));
        }
        return errors;
    }

    private static void addIfPresent(List<FieldError> errors, String field, String value, String code) {
        if (value != null) {
            errors.add(new FieldError(field, code));
        }
    }

    private static <E extends Enum<E>> E constant(Class<E> type, String code) {
        for (E constant : type.getEnumConstants()) {
            if (constant.name().equals(code)) {
                return constant;
            }
        }
        return null;
    }
}
