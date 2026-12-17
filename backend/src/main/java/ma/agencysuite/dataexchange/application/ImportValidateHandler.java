package ma.agencysuite.dataexchange.application;

import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import ma.agencysuite.dataexchange.domain.DuplicateOf;
import ma.agencysuite.dataexchange.domain.ImportField;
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
import ma.agencysuite.shared.security.CurrentUser;
import ma.agencysuite.shared.security.UserContext;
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
    private final RecordImporters importers;
    private final ImportOutcomes outcomes;
    private final EntityManager entityManager;

    ImportValidateHandler(ImportJobRepository jobs, ImportRowRepository rows, ImportFiles files, XlsxReader xlsx,
            CsvReader csv, RecordImporters importers, ImportOutcomes outcomes, EntityManager entityManager) {
        this.jobs = jobs;
        this.rows = rows;
        this.files = files;
        this.xlsx = xlsx;
        this.csv = csv;
        this.importers = importers;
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
        CurrentUser importer = outcomes.importer(job).orElse(null);
        if (importer == null) {
            outcomes.fail(job, RejectionReason.IMPORTER_NOT_ALLOWED);
            return;
        }
        rows.deleteByJob(job.getId());
        FileRows content = read(job);
        // Au nom de l'auteur : les regles de la saisie, dont identity.read, sont les siennes
        UserContext.runAs(importer, () -> preview(job, content, importer.userId()));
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

    private void preview(ImportJob job, FileRows content, UUID importer) {
        RecordImporter records = importers.of(job.getEntityType());
        List<ImportField> columns = job.getMapping().stream()
                .map(name -> job.getEntityType().field(name).orElse(null))
                .toList();
        Map<String, Integer> seen = new HashMap<>();
        List<ImportRow> pending = new ArrayList<>(FLUSH_SIZE);
        for (FileRow line : content.lines) {
            Map<ImportField, String> cells = new LinkedHashMap<>();
            Map<ImportField, LocalDate> dates = new HashMap<>();
            for (int i = 0; i < Math.min(columns.size(), line.cells().size()); i++) {
                if (columns.get(i) != null) {
                    cells.put(columns.get(i), line.cells().get(i));
                    if (line.dates().containsKey(i)) {
                        dates.put(columns.get(i), line.dates().get(i));
                    }
                }
            }
            List<RowIssue> cellErrors = new ArrayList<>();
            Map<String, String> values = RowValues.clean(cells, dates, cellErrors);
            RecordImporter.Prepared prepared = records.prepare(values, importer, cellErrors);
            DuplicateOf duplicate = prepared.errors().isEmpty() ? duplicateOf(prepared, line.number(), seen) : null;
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

    /** Fiches existantes et lignes precedentes qui partagent un critere ; {@code null} si aucune. */
    private static DuplicateOf duplicateOf(RecordImporter.Prepared prepared, int rowNumber,
            Map<String, Integer> seen) {
        // Ordre stable des fiches, quel que soit celui des recherches du module
        List<UUID> existing = prepared.existing().get().stream().sorted().toList();
        Set<Integer> earlier = new LinkedHashSet<>();
        for (String key : prepared.duplicateKeys()) {
            Integer first = seen.putIfAbsent(key, rowNumber);
            if (first != null) {
                earlier.add(first);
            }
        }
        return existing.isEmpty() && earlier.isEmpty() ? null : new DuplicateOf(existing, List.copyOf(earlier));
    }

    private record FileRow(int number, List<String> cells, Map<Integer, LocalDate> dates) {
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
            row(rowNumber, cells, Map.of());
        }

        @Override
        public void row(int rowNumber, List<String> cells, Map<Integer, LocalDate> dates) {
            lines.add(new FileRow(rowNumber, List.copyOf(cells), dates));
        }
    }
}
