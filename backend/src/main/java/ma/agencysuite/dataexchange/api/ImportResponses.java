package ma.agencysuite.dataexchange.api;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ma.agencysuite.dataexchange.application.ExistingRecord;
import ma.agencysuite.dataexchange.application.ImportPreviews;
import ma.agencysuite.dataexchange.domain.ImportEntityType;
import ma.agencysuite.dataexchange.domain.ImportFormat;
import ma.agencysuite.dataexchange.domain.ImportJob;
import ma.agencysuite.dataexchange.domain.ImportRow;
import ma.agencysuite.dataexchange.domain.ImportRowStatus;
import ma.agencysuite.dataexchange.domain.ImportStatus;
import ma.agencysuite.dataexchange.domain.RowIssue;
import org.springframework.data.domain.Page;

final class ImportResponses {

    private ImportResponses() {
    }

    /**
     * Colonne du fichier.
     *
     * @param field champ propose, ou {@code IGNORE}
     * @param samples au plus 3 valeurs d'exemple ; vide sans identity.read pour un import de voyageurs
     */
    record ColumnResponse(int index, String title, String field, List<String> samples) {
    }

    /** @param createdBy auteur du depot, seul a pouvoir choisir les colonnes et confirmer */
    record ImportResponse(UUID id, ImportEntityType entityType, ImportStatus status, ImportFormat format,
            UUID createdBy, String originalName, long size, String rejectionCode, String rejectionMessage,
            Integer rowsTotal, Integer rowsValid, Integer rowsError, Integer rowsDuplicate, Integer rowsImported,
            List<ColumnResponse> columns, Instant createdAt, Instant expiresAt, long version) {

        static ImportResponse from(ImportJob job, String rejectionMessage, boolean withColumns,
                boolean withSamples) {
            List<ColumnResponse> columns = new ArrayList<>();
            if (withColumns && job.getHeader() != null) {
                for (int i = 0; i < job.getHeader().size(); i++) {
                    columns.add(new ColumnResponse(i, job.getHeader().get(i), job.getMapping().get(i),
                            withSamples ? job.getSamples().get(i) : List.of()));
                }
            }
            return new ImportResponse(job.getId(), job.getEntityType(), job.getStatus(), job.getFormat(),
                    job.getCreatedBy(), job.getOriginalName(), job.getSize(), job.getRejectionCode(), rejectionMessage,
                    job.getRowsTotal(), job.getRowsValid(), job.getRowsError(), job.getRowsDuplicate(),
                    job.getRowsImported(), columns, job.getCreatedAt(), job.getExpiresAt(), job.getVersion());
        }
    }

    /** Correspondance choisie : un champ, ou {@code IGNORE}, par colonne du fichier. */
    record MappingRequest(@NotNull Long version, @NotNull @Size(max = 50) List<@NotNull String> mapping) {
    }

    /**
     * @param version version de l'import dont l'apercu a ete lu
     * @param forceRows numeros des lignes en doublon a importer quand meme
     */
    record ConfirmRequest(@NotNull Long version, @Size(max = 10_000) List<@NotNull Integer> forceRows) {
    }

    /** Fiches existantes et lignes precedentes du fichier qu'une ligne double. */
    record DuplicateResponse(List<ExistingRecord> records, List<Integer> rows) {
    }

    /**
     * @param values valeurs lues, par champ ; {@code null} apres l'effacement
     * @param createdId fiche creee par cette ligne
     */
    record RowResponse(int rowNumber, ImportRowStatus status, Map<String, String> values, List<RowIssue> errors,
            List<RowIssue> warnings, DuplicateResponse duplicate, boolean force, UUID createdId) {

        static RowResponse from(ImportPreviews.PreviewRow preview) {
            ImportRow row = preview.row();
            DuplicateResponse duplicate = row.getDuplicateOf() == null ? null
                    : new DuplicateResponse(preview.records(), row.getDuplicateOf().rows());
            return new RowResponse(row.getRowNumber(), row.getStatus(), preview.values(), row.getErrors(),
                    row.getWarnings(), duplicate, row.isForce(), row.getCreatedEntityId());
        }
    }

    record RowPage(List<RowResponse> content, int page, int size, long totalElements, int totalPages) {

        static RowPage from(Page<ImportPreviews.PreviewRow> rows) {
            return new RowPage(rows.getContent().stream().map(RowResponse::from).toList(), rows.getNumber(),
                    rows.getSize(), rows.getTotalElements(), rows.getTotalPages());
        }
    }

    record ImportPage(List<ImportResponse> content, int page, int size, long totalElements, int totalPages) {

        static ImportPage from(Page<ImportJob> jobs, java.util.function.Function<ImportJob, ImportResponse> mapper) {
            return new ImportPage(jobs.getContent().stream().map(mapper).toList(), jobs.getNumber(), jobs.getSize(),
                    jobs.getTotalElements(), jobs.getTotalPages());
        }
    }
}
