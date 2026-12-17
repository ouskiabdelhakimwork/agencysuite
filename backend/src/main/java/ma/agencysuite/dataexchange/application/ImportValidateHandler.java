package ma.agencysuite.dataexchange.application;

import jakarta.persistence.EntityManager;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ma.agencysuite.crm.CustomerImportApi;
import ma.agencysuite.crm.CustomerImportApi.Identifiers;
import ma.agencysuite.dataexchange.domain.CustomerImportField;
import ma.agencysuite.dataexchange.domain.DuplicateOf;
import ma.agencysuite.dataexchange.domain.ImportFormat;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.domain.ImportRow;
import ma.agencysuite.dataexchange.domain.ImportRowStatus;
import ma.agencysuite.dataexchange.domain.ImportStatus;
import ma.agencysuite.dataexchange.domain.RejectionReason;
import ma.agencysuite.dataexchange.domain.RowIssue;
import ma.agencysuite.dataexchange.infrastructure.CsvReader;
import ma.agencysuite.dataexchange.infrastructure.ImportJobRepository;
import ma.agencysuite.dataexchange.infrastructure.ImportRowRepository;
import ma.agencysuite.dataexchange.infrastructure.SheetConsumer;
import ma.agencysuite.dataexchange.infrastructure.XlsxReader;
import ma.agencysuite.shared.tasks.TaskContext;
import ma.agencysuite.shared.tasks.TaskHandler;
import org.springframework.stereotype.Component;

/**
 * Apercu : chaque ligne du fichier est preparee, validee par les regles de la saisie et comparee a la base et aux
 * lignes precedentes du fichier. Une seule transaction : rejouee, la tache reconstruit l'apercu en entier.
 */
@Component
class ImportValidateHandler implements TaskHandler {

    /** Lignes ecrites puis detachees ensemble, pour que le contexte de persistance reste petit. */
    private static final int FLUSH_SIZE = 50;

    private final ImportJobRepository jobs;
    private final ImportRowRepository rows;
    private final ImportFiles files;
    private final XlsxReader xlsx;
    private final CsvReader csv;
    private final CustomerRowMapper mapper;
    private final CustomerImportApi customers;
    private final ImportOutcomes outcomes;
    private final EntityManager entityManager;

    ImportValidateHandler(ImportJobRepository jobs, ImportRowRepository rows, ImportFiles files, XlsxReader xlsx,
            CsvReader csv, CustomerRowMapper mapper, CustomerImportApi customers, ImportOutcomes outcomes,
            EntityManager entityManager) {
        this.jobs = jobs;
        this.rows = rows;
        this.files = files;
        this.xlsx = xlsx;
        this.csv = csv;
        this.mapper = mapper;
        this.customers = customers;
        this.outcomes = outcomes;
        this.entityManager = entityManager;
    }

    @Override
    public String type() {
        return ImportTasks.VALIDATE;
    }

    @Override
    public void handle(TaskContext context) {
        ImportJob job = jobs.findById(context.uuid(ImportTasks.JOB_ID)).orElse(null);
        if (job == null || job.getStatus() != ImportStatus.VALIDATING) {
            return;
        }
        if (!outcomes.importerAllowed(job)) {
            outcomes.fail(job, RejectionReason.IMPORTER_NOT_ALLOWED);
            return;
        }
        rows.deleteByJob(job.getId());
        preview(job, read(job));
        rows.flush();
        int valid = count(job, ImportRowStatus.VALID) + count(job, ImportRowStatus.WARNING);
        job.validated(valid, count(job, ImportRowStatus.ERROR), count(job, ImportRowStatus.DUPLICATE));
    }

    @Override
    public void onFailedForGood(TaskContext context) {
        jobs.findById(context.uuid(ImportTasks.JOB_ID))
                .filter(job -> job.getStatus() == ImportStatus.VALIDATING)
                .ifPresent(job -> outcomes.fail(job, RejectionReason.VALIDATION_FAILED));
    }

    private int count(ImportJob job, ImportRowStatus status) {
        return Math.toIntExact(rows.countByJobIdAndStatus(job.getId(), status));
    }

    private FileRows read(ImportJob job) {
        FileRows content = new FileRows();
        if (job.getFormat() == ImportFormat.XLSX) {
            xlsx.read(files.read(job), content);
        } else {
            csv.read(files.read(job), content);
        }
        return content;
    }

    private void preview(ImportJob job, FileRows content) {
        List<CustomerImportField> columns = job.getMapping().stream()
                .map(name -> ImportJob.IGNORED.equals(name) ? null : CustomerImportField.valueOf(name))
                .toList();
        UUID importer = job.getCreatedBy();
        SeenIdentifiers seen = new SeenIdentifiers();
        List<ImportRow> pending = new ArrayList<>(FLUSH_SIZE);
        for (FileRow line : content.lines) {
            Map<CustomerImportField, String> cells = new EnumMap<>(CustomerImportField.class);
            for (int i = 0; i < Math.min(columns.size(), line.cells().size()); i++) {
                if (columns.get(i) != null) {
                    cells.put(columns.get(i), line.cells().get(i));
                }
            }
            List<RowIssue> cellErrors = new ArrayList<>();
            Map<String, String> values = mapper.clean(cells, cellErrors);
            CustomerRowMapper.Prepared prepared = mapper.prepare(values, importer, cellErrors);
            DuplicateOf duplicate = prepared.errors().isEmpty()
                    ? duplicateOf(prepared.identifiers(), line.number(), seen)
                    : null;
            pending.add(rows.save(new ImportRow(job.getId(), line.number(), values, prepared.errors(),
                    prepared.warnings(), duplicate)));
            if (pending.size() == FLUSH_SIZE) {
                flushAndDetach(pending);
            }
        }
        flushAndDetach(pending);
    }

    /** Detache seulement ces lignes : la tache en cours reste dans le contexte de persistance. */
    private void flushAndDetach(List<ImportRow> pending) {
        rows.flush();
        pending.forEach(entityManager::detach);
        pending.clear();
    }

    /** Fiches existantes et lignes precedentes qui partagent un identifiant ; {@code null} si aucune. */
    private DuplicateOf duplicateOf(Identifiers identifiers, int rowNumber, SeenIdentifiers seen) {
        List<UUID> existing = customers.findDuplicates(identifiers).stream().map(CustomerImportApi.Match::id).toList();
        Set<Integer> earlier = new LinkedHashSet<>();
        remember(seen.emails, identifiers.email(), rowNumber, earlier);
        remember(seen.phones, identifiers.phone(), rowNumber, earlier);
        remember(seen.ices, identifiers.ice(), rowNumber, earlier);
        return existing.isEmpty() && earlier.isEmpty() ? null : new DuplicateOf(existing, List.copyOf(earlier));
    }

    private static void remember(Map<String, Integer> seen, String value, int rowNumber, Set<Integer> earlier) {
        if (value != null) {
            Integer first = seen.putIfAbsent(value, rowNumber);
            if (first != null) {
                earlier.add(first);
            }
        }
    }

    private static final class SeenIdentifiers {
        private final Map<String, Integer> emails = new HashMap<>();
        private final Map<String, Integer> phones = new HashMap<>();
        private final Map<String, Integer> ices = new HashMap<>();
    }

    private record FileRow(int number, List<String> cells) {
    }

    /** Les lignes sont d'abord lues en entier : une erreur de traitement n'est pas prise pour un fichier illisible. */
    private static final class FileRows implements SheetConsumer {

        private final List<FileRow> lines = new ArrayList<>();

        @Override
        public void header(List<String> titles) {
            // Deja lus a l'analyse
        }

        @Override
        public void row(int rowNumber, List<String> cells) {
            lines.add(new FileRow(rowNumber, List.copyOf(cells)));
        }
    }
}
