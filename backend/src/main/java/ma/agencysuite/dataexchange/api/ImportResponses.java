package ma.agencysuite.dataexchange.api;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import ma.agencysuite.dataexchange.domain.ImportEntityType;
import ma.agencysuite.dataexchange.domain.ImportFormat;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.domain.ImportStatus;
import org.springframework.data.domain.Page;

final class ImportResponses {

    private ImportResponses() {
    }

    /**
     * Colonne du fichier.
     *
     * @param field champ propose, ou {@code IGNORE}
     * @param samples au plus 3 valeurs d'exemple
     */
    record ColumnResponse(int index, String title, String field, List<String> samples) {
    }

    record ImportResponse(UUID id, ImportEntityType entityType, ImportStatus status, ImportFormat format,
            String originalName, long size, String rejectionCode, String rejectionMessage, Integer rowsTotal,
            Integer rowsValid, Integer rowsError, Integer rowsDuplicate, Integer rowsImported,
            List<ColumnResponse> columns, Instant createdAt, Instant expiresAt) {

        static ImportResponse from(ImportJob job, String rejectionMessage, boolean withColumns) {
            List<ColumnResponse> columns = new ArrayList<>();
            if (withColumns && job.getHeader() != null) {
                for (int i = 0; i < job.getHeader().size(); i++) {
                    columns.add(new ColumnResponse(i, job.getHeader().get(i), job.getMapping().get(i),
                            job.getSamples().get(i)));
                }
            }
            return new ImportResponse(job.getId(), job.getEntityType(), job.getStatus(), job.getFormat(),
                    job.getOriginalName(), job.getSize(), job.getRejectionCode(), rejectionMessage,
                    job.getRowsTotal(), job.getRowsValid(), job.getRowsError(), job.getRowsDuplicate(),
                    job.getRowsImported(), columns, job.getCreatedAt(), job.getExpiresAt());
        }
    }

    record ImportPage(List<ImportResponse> content, int page, int size, long totalElements, int totalPages) {

        static ImportPage from(Page<ImportJob> jobs, java.util.function.Function<ImportJob, ImportResponse> mapper) {
            return new ImportPage(jobs.getContent().stream().map(mapper).toList(), jobs.getNumber(), jobs.getSize(),
                    jobs.getTotalElements(), jobs.getTotalPages());
        }
    }
}
