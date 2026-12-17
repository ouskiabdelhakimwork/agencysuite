package ma.agencysuite.dataexchange.application;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ma.agencysuite.crm.CustomerImportApi;
import ma.agencysuite.dataexchange.domain.CustomerImportField;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.domain.ImportMapping;
import ma.agencysuite.dataexchange.domain.ImportRow;
import ma.agencysuite.dataexchange.domain.ImportRowStatus;
import ma.agencysuite.dataexchange.domain.ImportStatus;
import ma.agencysuite.dataexchange.infrastructure.ImportJobRepository;
import ma.agencysuite.dataexchange.infrastructure.ImportMappingRepository;
import ma.agencysuite.dataexchange.infrastructure.ImportRowRepository;
import ma.agencysuite.shared.security.UserContext;
import ma.agencysuite.shared.tasks.TaskQueue;
import ma.agencysuite.shared.tenant.TenantContext;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Correspondance choisie, apercu des lignes et confirmation. */
@Service
public class ImportPreviews {

    /** Une ligne de l'apercu et, pour un doublon, les fiches existantes. */
    public record PreviewRow(ImportRow row, List<CustomerImportApi.Match> customers) {
    }

    private final ImportJobRepository jobs;
    private final ImportRowRepository rows;
    private final ImportMappingRepository mappings;
    private final CustomerRowMapper mapper;
    private final CustomerImportApi customers;
    private final TaskQueue queue;
    private final ColumnMatcher matcher;

    ImportPreviews(ImportJobRepository jobs, ImportRowRepository rows, ImportMappingRepository mappings,
            CustomerRowMapper mapper, CustomerImportApi customers, TaskQueue queue, ColumnMatcher matcher) {
        this.matcher = matcher;
        this.jobs = jobs;
        this.rows = rows;
        this.mappings = mappings;
        this.mapper = mapper;
        this.customers = customers;
        this.queue = queue;
    }

    /** Enregistre la correspondance et lance la validation ; un apercu deja pret peut etre refait. */
    @Transactional
    public ImportJob chooseMapping(UUID id, long version, List<String> chosen) {
        ImportJob job = findOwn(id, version);
        if (job.getStatus() != ImportStatus.MAPPING && job.getStatus() != ImportStatus.READY) {
            throw new ImportException.InvalidState();
        }
        if (chosen.size() != job.getHeader().size()) {
            throw new ImportException.InvalidMapping();
        }
        Set<String> taken = new HashSet<>();
        for (String field : chosen) {
            if (!ImportJob.IGNORED.equals(field) && (!isField(field) || !taken.add(field))) {
                throw new ImportException.InvalidMapping();
            }
        }
        List<String> missing = Arrays.stream(CustomerImportField.values())
                .filter(field -> field.required() && !taken.contains(field.name()))
                .map(Enum::name)
                .toList();
        if (!missing.isEmpty()) {
            throw new ImportException.MissingRequiredFields(missing);
        }
        job.validating(chosen);
        queue.enqueue(ImportTasks.VALIDATE, ImportTasks.payload(job));
        return jobs.saveAndFlush(job);
    }

    @Transactional(readOnly = true)
    public Page<PreviewRow> rows(UUID id, ImportRowStatus status, int page, int size) {
        ImportJob job = find(id);
        PageRequest request = PageRequest.of(page, size, Sort.by("rowNumber"));
        Page<ImportRow> found = status == null
                ? rows.findByJobId(job.getId(), request)
                : rows.findByJobIdAndStatus(job.getId(), status, request);
        return found.map(row -> new PreviewRow(row, matches(job, row)));
    }

    /**
     * Confirme l'apercu : les doublons de {@code forceRows} seront importes, les autres sautes ; la correspondance est
     * memorisee pour l'agence.
     */
    @Transactional
    public ImportJob confirm(UUID id, long version, List<Integer> forceRows) {
        ImportJob job = findOwn(id, version);
        if (job.getStatus() != ImportStatus.READY) {
            throw new ImportException.InvalidState();
        }
        Set<Integer> numbers = new HashSet<>(forceRows);
        if (!numbers.isEmpty()) {
            List<ImportRow> forced = rows.findByJobIdAndRowNumberIn(job.getId(), List.copyOf(numbers));
            if (forced.size() != numbers.size()
                    || forced.stream().anyMatch(row -> row.getStatus() != ImportRowStatus.DUPLICATE)) {
                throw new ImportException.InvalidForceRows();
            }
            forced.forEach(ImportRow::force);
        }
        rows.skipUnforcedDuplicates(job.getId());
        remember(job);
        job.applying();
        queue.enqueue(ImportTasks.APPLY, ImportTasks.payload(job));
        return jobs.saveAndFlush(job);
    }

    private ImportJob find(UUID id) {
        TenantContext.requireAgency();
        return jobs.findById(id).orElseThrow(ImportException.NotFound::new);
    }

    /**
     * Import que l'utilisateur courant a depose (403 sinon : l'import s'applique au nom de son auteur). 409
     * stale-version s'il a change depuis sa lecture : un apercu jamais vu ne peut pas etre confirme.
     */
    private ImportJob findOwn(UUID id, long version) {
        ImportJob job = find(id);
        if (!UserContext.require().userId().equals(job.getCreatedBy())) {
            throw new ImportException.NotOwner();
        }
        if (job.getVersion() != version) {
            throw new ObjectOptimisticLockingFailureException(ImportJob.class, id);
        }
        return job;
    }

    /** Les noms ne sont pas gardes avec l'import : ils sont relus dans crm, avec la regle des doublons. */
    private List<CustomerImportApi.Match> matches(ImportJob job, ImportRow row) {
        if (row.getDuplicateOf() == null || row.getDuplicateOf().customers().isEmpty() || row.getRowValues() == null) {
            return List.of();
        }
        CustomerImportApi.Identifiers identifiers = mapper
                .prepare(row.getRowValues(), job.getCreatedBy(), new ArrayList<>())
                .identifiers();
        return customers.findDuplicates(identifiers).stream()
                .filter(match -> row.getDuplicateOf().customers().contains(match.id()))
                .toList();
    }

    private void remember(ImportJob job) {
        Map<String, String> columns = new LinkedHashMap<>();
        Set<String> forgotten = new HashSet<>();
        for (int i = 0; i < job.getHeader().size(); i++) {
            String title = ColumnMatcher.key(job.getHeader().get(i));
            String field = job.getMapping().get(i);
            if (title.isEmpty()) {
                continue;
            }
            // Un titre inconnu et ignore n'est pas garde : sans ligne de titres, ce serait une valeur du fichier. Il
            // sera propose ignore de toute facon.
            if (!ImportJob.IGNORED.equals(field) || matcher.knows(title)) {
                // Deux titres identiques : la colonne reprise l'emporte sur la colonne ignoree
                if (!columns.containsKey(title) || !ImportJob.IGNORED.equals(field)) {
                    columns.put(title, field);
                }
            } else {
                forgotten.add(title);
            }
        }
        forgotten.removeAll(columns.keySet());
        mappings.findByEntityType(job.getEntityType()).ifPresentOrElse(
                mapping -> mapping.remember(columns, forgotten),
                () -> mappings.save(new ImportMapping(job.getEntityType(), columns)));
    }

    private static boolean isField(String name) {
        for (CustomerImportField field : CustomerImportField.values()) {
            if (field.name().equals(name)) {
                return true;
            }
        }
        return false;
    }
}
