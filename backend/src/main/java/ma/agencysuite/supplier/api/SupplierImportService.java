package ma.agencysuite.supplier.api;

import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import ma.agencysuite.shared.web.ValidationErrors;
import ma.agencysuite.supplier.SupplierImportApi;
import ma.agencysuite.supplier.api.SupplierRequests.CreateSupplierRequest;
import ma.agencysuite.supplier.application.PossibleDuplicateException;
import ma.agencysuite.supplier.application.SupplierRegistry;
import ma.agencysuite.supplier.domain.Supplier;
import ma.agencysuite.supplier.domain.SupplierType;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;

/**
 * {@link SupplierImportApi}, place a cote de la requete de creation pour la reutiliser telle quelle : la validation est
 * celle de {@code @Valid} sur {@code POST /api/v1/suppliers}.
 */
@Component
class SupplierImportService implements SupplierImportApi {

    private final SupplierRegistry registry;
    private final SpringValidatorAdapter validator;

    SupplierImportService(SupplierRegistry registry, Validator validator) {
        this.registry = registry;
        this.validator = new SpringValidatorAdapter(validator);
    }

    @Override
    public Check validate(SupplierImport supplier) {
        CreateSupplierRequest request = request(supplier, false);
        List<FieldError> errors = errors(request);
        if (!errors.isEmpty()) {
            return new Check(errors, new Identifiers(null, null, null));
        }
        // Une fiche jamais enregistree : la normalisation est celle de l'entite, non recopiee
        Supplier draft = Supplier.create(request.toData());
        return new Check(errors, new Identifiers(draft.getEmail(), draft.getPhone(), draft.getIce()));
    }

    @Override
    public List<Match> findDuplicates(Identifiers identifiers) {
        return registry.duplicateCandidates(identifiers.ice(), identifiers.email(), identifiers.phone(), null).stream()
                .map(candidate -> new Match(candidate.id(), candidate.name()))
                .toList();
    }

    @Override
    public List<Match> findByIds(Collection<UUID> ids) {
        return registry.activeAmong(ids).stream()
                .map(supplier -> new Match(supplier.getId(), supplier.getName()))
                .toList();
    }

    @Override
    public Creation create(SupplierImport supplier, boolean confirmDuplicate) {
        CreateSupplierRequest request = request(supplier, confirmDuplicate);
        List<FieldError> errors = errors(request);
        if (!errors.isEmpty()) {
            return new Rejected(errors);
        }
        try {
            return new Created(registry.create(request.toData(), request.confirmDuplicate()).getId());
        } catch (PossibleDuplicateException e) {
            return new Duplicate(e.getCandidates().stream()
                    .map(candidate -> new Match(candidate.id(), candidate.name()))
                    .toList());
        } catch (DataIntegrityViolationException e) {
            return new Rejected(List.of(new FieldError(null, "INVALID")));
        }
    }

    private static CreateSupplierRequest request(SupplierImport supplier, boolean confirmDuplicate) {
        return new CreateSupplierRequest(type(supplier.type()), supplier.name(), supplier.ice(), supplier.email(),
                supplier.phone(), supplier.contactName(), supplier.addressLine(), supplier.city(), supplier.country(),
                supplier.defaultCurrency(), supplier.paymentTerms(), supplier.notes(), confirmDuplicate);
    }

    private List<FieldError> errors(CreateSupplierRequest request) {
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(request, "supplier");
        validator.validate(request, result);
        List<FieldError> errors = new ArrayList<>();
        ValidationErrors.of(result)
                .forEach(error -> errors.add(new FieldError(error.field(), error.code().name())));
        return errors;
    }

    /** Un code inconnu donne {@code null}, refuse comme un type absent. */
    private static SupplierType type(String code) {
        for (SupplierType type : SupplierType.values()) {
            if (type.name().equals(code)) {
                return type;
            }
        }
        return null;
    }
}
