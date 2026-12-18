package ma.agencysuite.crm.application;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.IntFunction;
import java.util.stream.Collectors;
import ma.agencysuite.crm.CustomerExportApi;
import ma.agencysuite.crm.RequestExportApi;
import ma.agencysuite.crm.TravelerExportApi;
import ma.agencysuite.crm.application.CustomerRequestRegistry.RequestView;
import ma.agencysuite.crm.domain.Customer;
import ma.agencysuite.crm.domain.CustomerRequest;
import ma.agencysuite.crm.domain.CustomerType;
import ma.agencysuite.crm.domain.RequestChannel;
import ma.agencysuite.crm.domain.RequestStatus;
import ma.agencysuite.crm.domain.Traveler;
import ma.agencysuite.shared.export.ExportResult;
import ma.agencysuite.shared.export.InvalidExportFilterException;
import ma.agencysuite.shared.money.Money;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;

/**
 * Exports des listes du module (US-305). Chaque export rappelle {@code search} du registre de la liste, avec les
 * memes filtres et le meme tri, page apres page : la requete n'existe qu'a un endroit. Le total vient de la premiere
 * page ; au-dela de la limite, rien d'autre n'est lu.
 */
@Service
class ListExports implements CustomerExportApi, TravelerExportApi, RequestExportApi {

    private final CustomerRegistry customers;
    private final TravelerRegistry travelers;
    private final CustomerRequestRegistry requests;

    ListExports(CustomerRegistry customers, TravelerRegistry travelers, CustomerRequestRegistry requests) {
        this.customers = customers;
        this.travelers = travelers;
        this.requests = requests;
    }

    @Override
    public ExportResult<CustomerExportApi.Row> export(CustomerExportApi.Filter filter, int maxRows) {
        CustomerType type = parse(CustomerType::valueOf, filter.type(), "type");
        CustomerSort sort = CustomerSort.fromParameter(filter.sort());
        return collect(maxRows, page -> customers.search(filter.q(), type, filter.ownerUserId(), filter.archived(),
                sort, page, CustomerRegistry.MAX_PAGE_SIZE), found -> found.stream().map(ListExports::row).toList());
    }

    @Override
    public boolean includesIdentity() {
        return TravelerRegistry.canReadIdentity();
    }

    @Override
    public ExportResult<TravelerExportApi.Row> export(TravelerExportApi.Filter filter, int maxRows) {
        TravelerSort sort = TravelerSort.fromParameter(filter.sort());
        boolean identity = includesIdentity();
        return collect(maxRows, page -> travelers.search(filter.q(), filter.customerId(), filter.archived(), sort,
                page, TravelerRegistry.MAX_PAGE_SIZE), found -> {
                    Map<UUID, String> references = travelers.customerReferences(
                            found.stream().map(Traveler::getId).toList());
                    return found.stream().map(t -> row(t, identity, references.get(t.getId()))).toList();
                });
    }

    @Override
    public ExportResult<RequestExportApi.Row> export(RequestExportApi.Filter filter, int maxRows) {
        Set<RequestStatus> statuses = filter.statuses() == null ? null : filter.statuses().stream()
                .map(status -> parse(RequestStatus::valueOf, status, "status"))
                .collect(Collectors.toSet());
        RequestChannel channel = parse(RequestChannel::valueOf, filter.channel(), "channel");
        RequestCriteria criteria = new RequestCriteria(statuses, filter.ownerUserId(), filter.customerId(), channel,
                filter.createdFrom(), filter.createdTo(), filter.q());
        RequestSort sort = RequestSort.fromParameter(filter.sort());
        return collect(maxRows, page -> requests.search(criteria, sort, page, CustomerRequestRegistry.MAX_PAGE_SIZE),
                found -> found.stream().map(ListExports::row).toList());
    }

    /** Premiere page pour le total, puis les suivantes ; la limite est verifiee avant de lire plus. */
    private static <P, R> ExportResult<R> collect(int maxRows, IntFunction<Page<P>> pages,
            Function<List<P>, List<R>> map) {
        Page<P> first = pages.apply(0);
        if (first.getTotalElements() > maxRows) {
            return new ExportResult.TooLarge<>(first.getTotalElements());
        }
        List<R> rows = new ArrayList<>(Math.toIntExact(first.getTotalElements()));
        rows.addAll(map.apply(first.getContent()));
        for (int page = 1; page < first.getTotalPages(); page++) {
            Page<P> next = pages.apply(page);
            if (rows.size() + next.getNumberOfElements() > maxRows) {
                // Des fiches sont apparues pendant la lecture : la liste a depasse la limite entre-temps
                return new ExportResult.TooLarge<>(next.getTotalElements());
            }
            rows.addAll(map.apply(next.getContent()));
        }
        return new ExportResult.Rows<>(rows);
    }

    private static <E> E parse(Function<String, E> valueOf, String code, String field) {
        if (code == null) {
            return null;
        }
        try {
            return valueOf.apply(code);
        } catch (IllegalArgumentException e) {
            throw new InvalidExportFilterException(field);
        }
    }

    private static CustomerExportApi.Row row(Customer c) {
        return new CustomerExportApi.Row(c.getType().name(), c.getName(), c.getIce(), c.getIfNumber(), c.getRc(),
                c.getEmail(), c.getPhone(), c.getAddressLine(), c.getCity(), c.getCountry(), c.getPreferredLocale(),
                c.getSector(), c.getSource() == null ? null : c.getSource().name(), c.getOwnerUserId(), c.getNotes());
    }

    private static TravelerExportApi.Row row(Traveler t, boolean identity, String customerRef) {
        return new TravelerExportApi.Row(t.getLastName(), t.getFirstName(), t.getLastNameAr(), t.getFirstNameAr(),
                t.getGender() == null ? null : t.getGender().name(), identity ? t.getBirthDate() : null,
                identity ? t.getBirthPlace() : null, t.getNationality(), t.getEmail(), t.getPhone(), t.getDietary(),
                t.getEmergencyContactName(), t.getEmergencyContactPhone(), t.getNotes(), customerRef);
    }

    private static RequestExportApi.Row row(RequestView view) {
        CustomerRequest r = view.request();
        Money budget = r.getBudget();
        return new RequestExportApi.Row(view.customer() == null ? null : view.customer().getName(),
                r.getStatus().name(), r.getChannel().name(), r.getSource() == null ? null : r.getSource().name(),
                r.getOwnerUserId(), r.getDestination(), r.getDepartureDate(), r.getReturnDate(), r.getDatesNote(),
                r.getAdults(), r.getChildren(), budget == null ? null : budget.amount(),
                budget == null ? null : budget.currency().getCurrencyCode(), r.getDescription(), r.getCreatedAt());
    }
}
