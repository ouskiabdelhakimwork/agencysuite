package ma.agencysuite.dataexchange.application;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import ma.agencysuite.crm.CustomerExportApi;
import ma.agencysuite.crm.RequestExportApi;
import ma.agencysuite.crm.TravelerExportApi;
import ma.agencysuite.dataexchange.domain.CustomerImportField;
import ma.agencysuite.dataexchange.domain.ImportField;
import ma.agencysuite.dataexchange.domain.SupplierImportField;
import ma.agencysuite.dataexchange.domain.TravelerImportField;
import ma.agencysuite.dataexchange.infrastructure.ExportGate;
import ma.agencysuite.dataexchange.infrastructure.ExportProperties;
import ma.agencysuite.dataexchange.infrastructure.ListWorkbookWriter;
import ma.agencysuite.iam.IamApi;
import ma.agencysuite.iam.IamApi.Member;
import ma.agencysuite.shared.audit.AuditableEvent;
import ma.agencysuite.shared.export.ExportResult;
import ma.agencysuite.shared.i18n.SupportedLocale;
import ma.agencysuite.shared.tenant.TenantContext;
import ma.agencysuite.supplier.SupplierExportApi;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.MessageSource;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Export Excel des quatre listes (US-305). Les lignes sont celles de l'ecran : chaque module rappelle la requete de
 * sa liste (memes filtres, meme tri). Les titres sont ceux du modele d'import, dans la langue de l'utilisateur, pour
 * qu'un export de clients, de voyageurs ou de fournisseurs se reimporte.
 *
 * <p>Le classeur est construit en memoire sous {@link ExportGate} (un export a la fois) ; la place est rendue des que
 * les octets sont produits, avant l'envoi. Un export reussi est journalise ({@code DATA_EXPORTED}) : la liste, le
 * nombre de lignes, si une recherche etait active et si les colonnes d'identite sont incluses, jamais le texte cherche.
 * Un export refuse n'est pas trace.
 *
 * <p>Le responsable d'un client se lit dans la colonne « Responsable (e-mail) » du modele d'import, qui attend l'e-mail
 * d'un membre de l'equipe : l'export y met cet e-mail (pas le nom) pour que le fichier se reimporte. Dans les
 * demandes, qui n'ont pas de modele d'import, c'est le nom du membre.
 */
@Service
public class ListExporter {

    /** Fuseau de l'agence tant que le parametrage n'existe pas (date du nom de fichier, date de creation). */
    static final ZoneId AGENCY_ZONE = ZoneId.of("Africa/Casablanca");

    private final CustomerExportApi customers;
    private final TravelerExportApi travelers;
    private final RequestExportApi requests;
    private final SupplierExportApi suppliers;
    private final IamApi iam;
    private final MessageSource messages;
    private final ListWorkbookWriter writer;
    private final ExportGate gate;
    private final ExportProperties properties;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transaction;
    private final Clock clock;

    ListExporter(CustomerExportApi customers, TravelerExportApi travelers, RequestExportApi requests,
            SupplierExportApi suppliers, IamApi iam, MessageSource messages, ListWorkbookWriter writer,
            ExportGate gate, ExportProperties properties, ApplicationEventPublisher events,
            PlatformTransactionManager transactionManager, Clock clock) {
        this.customers = customers;
        this.travelers = travelers;
        this.requests = requests;
        this.suppliers = suppliers;
        this.iam = iam;
        this.messages = messages;
        this.writer = writer;
        this.gate = gate;
        this.properties = properties;
        this.events = events;
        this.transaction = new TransactionTemplate(transactionManager);
        this.clock = clock;
    }

    /** Classeur produit : octets, nombre de lignes de donnees et colonnes d'identite incluses ou non. */
    private record Built(byte[] content, int rows, boolean identityColumns) {
    }

    public ExportFile customers(CustomerExportApi.Filter filter, SupportedLocale language) {
        return run("customers", "clients", filter.q(), () -> {
            List<CustomerExportApi.Row> rows = rows(customers.export(filter, properties.maxRows()));
            Map<UUID, Member> owners = members(rows.stream().map(CustomerExportApi.Row::ownerUserId).toList());
            List<CustomerImportField> fields = List.of(CustomerImportField.values());
            return build("customers", "import.customer.column.", fields, language, false, rows,
                    (field, row) -> customerValue(field, row, owners, language.locale()));
        }, language);
    }

    public ExportFile travelers(TravelerExportApi.Filter filter, SupportedLocale language) {
        return run("travelers", "voyageurs", filter.q(), () -> {
            boolean identity = travelers.includesIdentity();
            List<TravelerExportApi.Row> rows = rows(travelers.export(filter, properties.maxRows()));
            List<TravelerImportField> fields = List.of(TravelerImportField.values()).stream()
                    .filter(field -> identity || !field.identity()).toList();
            return build("travelers", "import.traveler.column.", fields, language, identity, rows,
                    (field, row) -> travelerValue(field, row, language.locale()));
        }, language);
    }

    public ExportFile suppliers(SupplierExportApi.Filter filter, SupportedLocale language) {
        return run("suppliers", "fournisseurs", filter.q(), () -> {
            List<SupplierExportApi.Row> rows = rows(suppliers.export(filter, properties.maxRows()));
            List<SupplierImportField> fields = List.of(SupplierImportField.values());
            return build("suppliers", "import.supplier.column.", fields, language, false, rows,
                    (field, row) -> supplierValue(field, row, language.locale()));
        }, language);
    }

    public ExportFile requests(RequestExportApi.Filter filter, SupportedLocale language) {
        return run("requests", "demandes", filter.q(), () -> {
            List<RequestExportApi.Row> rows = rows(requests.export(filter, properties.maxRows()));
            Map<UUID, Member> owners = members(rows.stream().map(RequestExportApi.Row::ownerUserId).toList());
            Locale locale = language.locale();
            List<String> titles = new ArrayList<>();
            for (RequestColumn column : RequestColumn.values()) {
                titles.add(messages.getMessage("export.requests.column." + column.name(), null, locale));
            }
            List<Object[]> cells = new ArrayList<>(rows.size());
            for (RequestExportApi.Row row : rows) {
                Object[] values = new Object[titles.size()];
                for (RequestColumn column : RequestColumn.values()) {
                    values[column.ordinal()] = requestValue(column, row, owners, locale);
                }
                cells.add(values);
            }
            return write("requests", language, titles, cells, false);
        }, language);
    }

    /** Colonnes de l'export des demandes (pas de modele d'import), dans l'ordre de la feuille. */
    private enum RequestColumn {
        CUSTOMER, STATUS, CHANNEL, SOURCE, OWNER, DESTINATION, DEPARTURE_DATE, RETURN_DATE, DATES_NOTE, ADULTS,
        CHILDREN, BUDGET_AMOUNT, BUDGET_CURRENCY, DESCRIPTION, CREATED_AT
    }

    // ---- deroulement

    private ExportFile run(String list, String fileBase, String search, Supplier<Built> build,
            SupportedLocale language) {
        Built built;
        try (ExportGate.Permit permit = enter()) {
            built = build.get();
        }
        // Avant l'envoi : sans trace, rien ne part. La place est deja rendue, le classeur est ferme.
        boolean searchActive = search != null && !search.isBlank();
        transaction.executeWithoutResult(status -> events.publishEvent(new AuditableEvent(
                TenantContext.requireAgency(), "DATA_EXPORTED", "EXPORT", list,
                Map.of("list", list, "rows", built.rows(), "searchActive", searchActive,
                        "identityColumns", built.identityColumns()))));
        String day = LocalDate.now(clock.withZone(AGENCY_ZONE)).toString();
        return new ExportFile(fileBase + "-" + day + ".xlsx", built.content());
    }

    private ExportGate.Permit enter() {
        ExportGate.Permit permit;
        try {
            permit = gate.tryEnter();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ExportException.Busy(properties.retryAfter().toSeconds());
        }
        if (permit == null) {
            throw new ExportException.Busy(properties.retryAfter().toSeconds());
        }
        return permit;
    }

    private <R> List<R> rows(ExportResult<R> result) {
        return switch (result) {
            case ExportResult.Rows<R> found -> found.rows();
            case ExportResult.TooLarge<R> tooLarge -> throw new ExportException.TooLarge(tooLarge.total(),
                    properties.maxRows());
        };
    }

    private Map<UUID, Member> members(List<UUID> ids) {
        return iam.findListedMembers(new LinkedHashSet<>(ids.stream().filter(id -> id != null).toList()));
    }

    private <F extends ImportField, R> Built build(String list, String titlePrefix, List<F> fields,
            SupportedLocale language, boolean identityColumns, List<R> rows,
            BiFunction<F, R, Object> value) {
        Locale locale = language.locale();
        List<String> titles = fields.stream()
                .map(field -> messages.getMessage(titlePrefix + field.name(), null, locale)).toList();
        List<Object[]> cells = new ArrayList<>(rows.size());
        for (R row : rows) {
            Object[] values = new Object[fields.size()];
            for (int index = 0; index < values.length; index++) {
                values[index] = value.apply(fields.get(index), row);
            }
            cells.add(values);
        }
        return write(list, language, titles, cells, identityColumns);
    }

    private Built write(String list, SupportedLocale language, List<String> titles, List<Object[]> cells,
            boolean identityColumns) {
        String sheet = messages.getMessage("export." + list + ".sheet", null, language.locale());
        boolean rightToLeft = language.direction() == SupportedLocale.TextDirection.RTL;
        return new Built(writer.write(sheet, rightToLeft, titles, cells), cells.size(), identityColumns);
    }

    // ---- valeurs

    private Object customerValue(CustomerImportField field, CustomerExportApi.Row r, Map<UUID, Member> owners,
            Locale locale) {
        return switch (field) {
            case TYPE -> label("import.customer.type.", r.type(), locale);
            case NAME -> r.name();
            case ICE -> r.ice();
            case IF_NUMBER -> r.ifNumber();
            case RC -> r.rc();
            case EMAIL -> r.email();
            case PHONE -> r.phone();
            case ADDRESS -> r.addressLine();
            case CITY -> r.city();
            case COUNTRY -> country(r.country(), locale);
            case PREFERRED_LOCALE -> language(r.preferredLocale(), locale);
            case SECTOR -> r.sector();
            case SOURCE -> label("import.customer.source.", r.source(), locale);
            case OWNER_EMAIL -> owners.containsKey(r.ownerUserId()) ? owners.get(r.ownerUserId()).email() : null;
            case NOTES -> r.notes();
        };
    }

    private Object travelerValue(TravelerImportField field, TravelerExportApi.Row r, Locale locale) {
        return switch (field) {
            case LAST_NAME -> r.lastName();
            case FIRST_NAME -> r.firstName();
            case LAST_NAME_AR -> r.lastNameAr();
            case FIRST_NAME_AR -> r.firstNameAr();
            case GENDER -> label("import.traveler.gender.", r.gender(), locale);
            case BIRTH_DATE -> r.birthDate();
            case BIRTH_PLACE -> r.birthPlace();
            case NATIONALITY -> country(r.nationality(), locale);
            case EMAIL -> r.email();
            case PHONE -> r.phone();
            case DIETARY -> r.dietary();
            case EMERGENCY_CONTACT_NAME -> r.emergencyContactName();
            case EMERGENCY_CONTACT_PHONE -> r.emergencyContactPhone();
            case NOTES -> r.notes();
            case CUSTOMER -> r.customerRef();
        };
    }

    private Object supplierValue(SupplierImportField field, SupplierExportApi.Row r, Locale locale) {
        return switch (field) {
            case TYPE -> label("import.supplier.type.", r.type(), locale);
            case NAME -> r.name();
            case ICE -> r.ice();
            case EMAIL -> r.email();
            case PHONE -> r.phone();
            case CONTACT_NAME -> r.contactName();
            case ADDRESS -> r.addressLine();
            case CITY -> r.city();
            case COUNTRY -> country(r.country(), locale);
            case DEFAULT_CURRENCY -> r.defaultCurrency();
            case PAYMENT_TERMS -> r.paymentTerms();
            case NOTES -> r.notes();
        };
    }

    private Object requestValue(RequestColumn column, RequestExportApi.Row r, Map<UUID, Member> owners,
            Locale locale) {
        return switch (column) {
            case CUSTOMER -> r.customerName();
            case STATUS -> label("export.requests.status.", r.status(), locale);
            case CHANNEL -> label("export.requests.channel.", r.channel(), locale);
            case SOURCE -> label("import.customer.source.", r.source(), locale);
            case OWNER -> owners.containsKey(r.ownerUserId()) ? owners.get(r.ownerUserId()).fullName() : null;
            case DESTINATION -> r.destination();
            case DEPARTURE_DATE -> r.departureDate();
            case RETURN_DATE -> r.returnDate();
            case DATES_NOTE -> r.datesNote();
            case ADULTS -> r.adults();
            case CHILDREN -> r.children();
            case BUDGET_AMOUNT -> r.budgetAmount();
            case BUDGET_CURRENCY -> r.budgetCurrency();
            case DESCRIPTION -> r.description();
            case CREATED_AT -> day(r.createdAt());
        };
    }

    /** Libelle traduit d'un code de liste ; un code inconnu donne une cellule vide, jamais le code brut. */
    private String label(String prefix, String code, Locale locale) {
        return code == null ? null : messages.getMessage(prefix + code, null, null, locale);
    }

    private static String country(String code, Locale locale) {
        if (code == null) {
            return null;
        }
        String name = Locale.of("", code).getDisplayCountry(locale);
        return name.isBlank() || name.equals(code) ? null : name;
    }

    private static String language(String code, Locale locale) {
        if (code == null) {
            return null;
        }
        String name = Locale.of(code).getDisplayLanguage(locale);
        return name.isBlank() || name.equals(code) ? null : name;
    }

    private static LocalDate day(Instant instant) {
        return instant == null ? null : instant.atZone(AGENCY_ZONE).toLocalDate();
    }
}
