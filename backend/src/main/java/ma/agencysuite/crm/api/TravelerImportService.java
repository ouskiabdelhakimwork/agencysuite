package ma.agencysuite.crm.api;

import jakarta.validation.Validator;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.UUID;
import ma.agencysuite.crm.TravelerImportApi;
import ma.agencysuite.crm.api.TravelerRequests.CreateTravelerRequest;
import ma.agencysuite.crm.application.CustomerArchivedException;
import ma.agencysuite.crm.application.CustomerNotFoundException;
import ma.agencysuite.crm.application.CustomerRegistry;
import ma.agencysuite.crm.application.IdentityReadRequiredException;
import ma.agencysuite.crm.application.PossibleDuplicateException;
import ma.agencysuite.crm.application.PossibleDuplicateException.TravelerCandidate;
import ma.agencysuite.crm.application.TravelerRegistry;
import ma.agencysuite.crm.domain.Gender;
import ma.agencysuite.crm.domain.Traveler;
import ma.agencysuite.shared.contact.EmailAddresses;
import ma.agencysuite.shared.web.ValidationErrors;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Component;
import org.springframework.validation.BeanPropertyBindingResult;
import org.springframework.validation.beanvalidation.SpringValidatorAdapter;

/**
 * {@link TravelerImportApi}, place a cote de la requete de creation pour la reutiliser telle quelle : la validation est
 * celle de {@code @Valid} sur {@code POST /api/v1/travelers}, la creation celle de {@link TravelerRegistry}.
 */
@Component
class TravelerImportService implements TravelerImportApi {

    private static final String PERMISSION_DENIED = "permission-denied";
    private static final String INVALID = "INVALID";

    private final TravelerRegistry registry;
    private final CustomerRegistry customers;
    private final SpringValidatorAdapter validator;

    TravelerImportService(TravelerRegistry registry, CustomerRegistry customers, Validator validator) {
        this.registry = registry;
        this.customers = customers;
        this.validator = new SpringValidatorAdapter(validator);
    }

    @Override
    public Check validate(TravelerImport traveler) {
        CreateTravelerRequest request = request(traveler, false);
        List<FieldError> errors = errors(request);
        if (!errors.isEmpty()) {
            return new Check(errors, new Identifiers(null, null, null, null));
        }
        // Une fiche jamais enregistree : la normalisation est celle de l'entite, non recopiee
        Traveler draft = Traveler.create(request.toData(), true);
        return new Check(errors, new Identifiers(draft.getNameKey(), draft.getBirthDate(), draft.getEmail(),
                draft.getPhone()));
    }

    @Override
    public List<Match> findDuplicates(Identifiers identifiers) {
        return registry.duplicateCandidates(identifiers.nameKey(), identifiers.birthDate(), identifiers.email(),
                identifiers.phone(), null).stream().map(TravelerImportService::match).toList();
    }

    @Override
    public List<Match> findByIds(Collection<UUID> ids) {
        return registry.activeAmong(ids).stream()
                .map(traveler -> new Match(traveler.getId(), name(traveler.getLastName(), traveler.getFirstName())))
                .toList();
    }

    @Override
    public Creation create(TravelerImport traveler, boolean confirmDuplicate) {
        CreateTravelerRequest request = request(traveler, confirmDuplicate);
        List<FieldError> errors = errors(request);
        if (!errors.isEmpty()) {
            return new Rejected(errors);
        }
        try {
            return new Created(registry
                    .create(request.toData(), request.customerIdSet(), request.confirmDuplicate())
                    .traveler().getId());
        } catch (PossibleDuplicateException e) {
            return new Duplicate(e.getCandidates().stream()
                    .map(TravelerCandidate.class::cast)
                    .map(TravelerImportService::match)
                    .toList());
        } catch (IdentityReadRequiredException e) {
            return new Rejected(List.of(new FieldError("birthDate", PERMISSION_DENIED)));
        } catch (CustomerNotFoundException | CustomerArchivedException e) {
            return new Rejected(List.of(new FieldError("customerIds", INVALID)));
        } catch (DataIntegrityViolationException e) {
            return new Rejected(List.of(new FieldError(null, INVALID)));
        }
    }

    @Override
    public CustomerLookup findCustomer(String emailOrIce) {
        String value = emailOrIce.strip();
        CustomerRegistry.IdentifierMatch found = value.contains("@")
                ? customers.byEmail(EmailAddresses.normalize(value))
                : customers.byIce(value);
        if (found.active().size() == 1) {
            return new Found(found.active().getFirst());
        }
        if (!found.active().isEmpty()) {
            return new Ambiguous();
        }
        return found.anyArchived() ? new Archived() : new Unknown();
    }

    private static Match match(TravelerCandidate candidate) {
        return new Match(candidate.id(), name(candidate.lastName(), candidate.firstName()));
    }

    private static String name(String lastName, String firstName) {
        return lastName + " " + firstName;
    }

    private static CreateTravelerRequest request(TravelerImport traveler, boolean confirmDuplicate) {
        Gender gender = null;
        for (Gender candidate : Gender.values()) {
            if (candidate.name().equals(traveler.gender())) {
                gender = candidate;
            }
        }
        return new CreateTravelerRequest(traveler.lastName(), traveler.firstName(), traveler.lastNameAr(),
                traveler.firstNameAr(), gender, traveler.birthDate(), traveler.birthPlace(), traveler.nationality(),
                traveler.email(), traveler.phone(), traveler.dietary(), traveler.emergencyContactName(),
                traveler.emergencyContactPhone(), traveler.notes(),
                traveler.customerId() == null ? List.of() : List.of(traveler.customerId()), confirmDuplicate);
    }

    private List<FieldError> errors(CreateTravelerRequest request) {
        BeanPropertyBindingResult result = new BeanPropertyBindingResult(request, "traveler");
        validator.validate(request, result);
        List<FieldError> errors = new ArrayList<>();
        ValidationErrors.of(result).forEach(error -> errors.add(new FieldError(
                // La regle porte sur l'objet : l'erreur est rendue sur la date
                "birthDateAfterMinimum".equals(error.field()) ? "birthDate" : error.field(), error.code().name())));
        // Meme regle qu'a la creation, signalee des l'apercu
        if (!TravelerRegistry.canReadIdentity()) {
            if (request.birthDate() != null) {
                errors.add(new FieldError("birthDate", PERMISSION_DENIED));
            }
            if (request.birthPlace() != null) {
                errors.add(new FieldError("birthPlace", PERMISSION_DENIED));
            }
        }
        return errors;
    }
}
