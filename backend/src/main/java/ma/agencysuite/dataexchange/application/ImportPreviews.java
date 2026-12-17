package ma.agencysuite.dataexchange.application;

import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ma.agencysuite.dataexchange.domain.ImportEntityType;
import ma.agencysuite.dataexchange.domain.ImportField;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.domain.ImportMapping;
import ma.agencysuite.dataexchange.domain.ImportRow;
import ma.agencysuite.dataexchange.domain.ImportRowStatus;
import ma.agencysuite.dataexchange.domain.ImportStatus;
import ma.agencysuite.dataexchange.infrastructure.ImportJobRepository;
import ma.agencysuite.dataexchange.infrastructure.ImportMappingRepository;
import ma.agencysuite.dataexchange.infrastructure.ImportRowRepository;
import ma.agencysuite.shared.security.PermissionCode;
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

    /**
     * Une ligne de l'apercu : les valeurs que l'utilisateur courant peut voir et, pour un doublon, les fiches
     * existantes.
     */
    public record PreviewRow(ImportRow row, Map<String, String> values, List<ExistingRecord> records) {
    }

    private final ImportJobRepository jobs;
    private final ImportRowRepository rows;
    private final ImportMappingRepository mappings;
    private final RecordImporters importers;
    private final TaskQueue queue;
    private final ColumnMatcher matcher;

    ImportPreviews(ImportJobRepository jobs, ImportRowRepository rows, ImportMappingRepository mappings,
            RecordImporters importers, TaskQueue queue, ColumnMatcher matcher) {
        this.matcher = matcher;
        this.jobs = jobs;
        this.rows = rows;
        this.mappings = mappings;
        this.importers = importers;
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
        ImportEntityType type = job.getEntityType();
        Set<String> taken = new HashSet<>();
        for (String field : chosen) {
            if (!ImportJob.IGNORED.equals(field) && (type.field(field).isEmpty() || !taken.add(field))) {
                throw new ImportException.InvalidMapping();
            }
        }
        if (!readsIdentity()) {
            List<String> forbidden = type.fields().stream()
                    .filter(field -> field.identity() && taken.contains(field.name()))
                    .map(ImportField::name)
                    .toList();
            if (!forbidden.isEmpty()) {
                throw new ImportException.FieldNotAllowed(forbidden);
            }
        }
        List<String> missing = type.fields().stream()
                .filter(field -> field.required() && !taken.contains(field.name()))
                .map(ImportField::name)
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
        RecordImporter records = importers.of(job.getEntityType());
        boolean identity = readsIdentity();
        return found.map(row -> new PreviewRow(row, visibleValues(job.getEntityType(), row, identity),
                matches(records, row)));
    }

    /** RG-14 : sans identity.read, les valeurs des champs d'identite ne sortent pas. */
    private static Map<String, String> visibleValues(ImportEntityType type, ImportRow row, boolean identity) {
        if (identity || row.getRowValues() == null) {
            return row.getRowValues();
        }
        Map<String, String> visible = new LinkedHashMap<>(row.getRowValues());
        type.fields().stream().filter(ImportField::identity).forEach(field -> visible.remove(field.name()));
        return visible;
    }

    private static boolean readsIdentity() {
        return UserContext.current().map(user -> user.has(PermissionCode.IDENTITY_READ)).orElse(false);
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

    /** Les noms ne sont pas gardes avec l'import : ils sont relus dans le module des fiches. */
    private static List<ExistingRecord> matches(RecordImporter records, ImportRow row) {
        if (row.getDuplicateOf() == null || row.getDuplicateOf().records().isEmpty() || row.getRowValues() == null) {
            return List.of();
        }
        return records.records(row.getDuplicateOf().records()).stream()
                .sorted(Comparator.comparing(ExistingRecord::id))
                .toList();
    }

    private void remember(ImportJob job) {
        boolean identity = readsIdentity();
        Map<String, String> previous = mappings.findByEntityType(job.getEntityType())
                .map(ImportMapping::getMapping)
                .orElse(Map.of());
        Map<String, String> columns = new LinkedHashMap<>();
        Set<String> forgotten = new HashSet<>();
        for (int i = 0; i < job.getHeader().size(); i++) {
            String title = ColumnMatcher.key(job.getHeader().get(i));
            String field = job.getMapping().get(i);
            // Sans identity.read, la colonne d'un champ d'identite est forcement ignoree : ce n'est pas un choix a
            // memoriser, il ferait perdre la date de naissance aux imports suivants de l'agence
            if (title.isEmpty() || !identity && ImportJob.IGNORED.equals(field)
                    && proposesIdentity(job.getEntityType(), title, previous)) {
                continue;
            }
            // Un titre inconnu et ignore n'est pas garde : sans ligne de titres, ce serait une valeur du fichier. Il
            // sera propose ignore de toute facon.
            if (!ImportJob.IGNORED.equals(field) || matcher.knows(job.getEntityType(), title)) {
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

    private boolean proposesIdentity(ImportEntityType type, String title, Map<String, String> remembered) {
        return type.field(matcher.propose(type, List.of(title), remembered).getFirst())
                .map(ImportField::identity)
                .orElse(false);
    }
}
