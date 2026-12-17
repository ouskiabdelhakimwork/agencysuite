package ma.agencysuite.dataexchange.application;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import ma.agencysuite.dataexchange.domain.ImportFormat;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.domain.ImportMapping;
import ma.agencysuite.dataexchange.domain.ImportStatus;
import ma.agencysuite.dataexchange.domain.RejectionReason;
import ma.agencysuite.dataexchange.infrastructure.CsvReader;
import ma.agencysuite.dataexchange.infrastructure.ImportJobRepository;
import ma.agencysuite.dataexchange.infrastructure.ImportMappingRepository;
import ma.agencysuite.dataexchange.infrastructure.RejectedContentException;
import ma.agencysuite.dataexchange.infrastructure.SheetConsumer;
import ma.agencysuite.dataexchange.infrastructure.XlsxReader;
import ma.agencysuite.shared.tasks.TaskContext;
import ma.agencysuite.shared.tasks.TaskHandler;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/**
 * Lecture du fichier sain : titres, au plus 3 valeurs d'exemple par colonne, nombre de lignes, correspondance
 * proposee. Les limites de lignes et de colonnes refusent l'import.
 */
@Component
class ImportAnalyzeHandler implements TaskHandler {

    private static final int MAX_SAMPLES = 3;
    private static final int MAX_TITLE_LENGTH = 200;
    private static final int MAX_SAMPLE_LENGTH = 100;

    private final ImportJobRepository jobs;
    private final ImportMappingRepository mappings;
    private final ImportFiles files;
    private final ImportOutcomes outcomes;
    private final XlsxReader xlsx;
    private final CsvReader csv;
    private final ColumnMatcher matcher;
    private final ApplicationEventPublisher events;

    ImportAnalyzeHandler(ImportJobRepository jobs, ImportMappingRepository mappings, ImportFiles files,
            ImportOutcomes outcomes, XlsxReader xlsx, CsvReader csv, ColumnMatcher matcher,
            ApplicationEventPublisher events) {
        this.jobs = jobs;
        this.mappings = mappings;
        this.files = files;
        this.outcomes = outcomes;
        this.xlsx = xlsx;
        this.csv = csv;
        this.matcher = matcher;
        this.events = events;
    }

    @Override
    public String type() {
        return ImportTasks.ANALYZE;
    }

    @Override
    public void handle(TaskContext context) {
        ImportJob job = jobs.findById(context.uuid(ImportTasks.JOB_ID)).orElse(null);
        if (job == null || job.getStatus() != ImportStatus.ANALYZING) {
            return;
        }
        byte[] content = files.read(job);
        Summary summary = new Summary();
        try {
            if (job.getFormat() == ImportFormat.XLSX) {
                xlsx.read(content, summary);
            } else {
                csv.read(content, summary);
            }
        } catch (RejectedContentException e) {
            job.reject(e.getReason());
            events.publishEvent(ImportTasks.audit("IMPORT_REJECTED", job, Map.of("reason", e.getReason().code())));
            files.deleteAfterCommit(job);
            return;
        }
        Map<String, String> remembered = mappings.findByEntityType(job.getEntityType())
                .map(ImportMapping::getMapping).orElse(Map.of());
        job.analyzed(summary.titles, summary.samples,
                matcher.propose(job.getEntityType(), summary.titles, remembered), summary.rows);
    }

    @Override
    public void onFailedForGood(TaskContext context) {
        jobs.findById(context.uuid(ImportTasks.JOB_ID))
                .filter(job -> job.getStatus() == ImportStatus.ANALYZING)
                .ifPresent(job -> outcomes.fail(job, RejectionReason.FILE_UNREADABLE));
    }

    private static final class Summary implements SheetConsumer {

        private final List<String> titles = new ArrayList<>();
        private final List<List<String>> samples = new ArrayList<>();
        private int rows;

        @Override
        public void header(List<String> cells) {
            for (String cell : cells) {
                titles.add(CellText.clean(cell, MAX_TITLE_LENGTH));
                samples.add(new ArrayList<>(MAX_SAMPLES));
            }
        }

        @Override
        public void row(int rowNumber, List<String> cells) {
            row(rowNumber, cells, Map.of());
        }

        @Override
        public void row(int rowNumber, List<String> cells, Map<Integer, LocalDate> dates) {
            rows++;
            for (int i = 0; i < Math.min(cells.size(), samples.size()); i++) {
                if (samples.get(i).size() < MAX_SAMPLES) {
                    // Une cellule au format date est montree comme une date, pas comme son numero de serie
                    String value = dates.containsKey(i) ? dates.get(i).toString()
                            : CellText.clean(cells.get(i), MAX_SAMPLE_LENGTH);
                    if (!value.isEmpty() && !samples.get(i).contains(value)) {
                        samples.get(i).add(value);
                    }
                }
            }
        }
    }
}
