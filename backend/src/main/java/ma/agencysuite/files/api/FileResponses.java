package ma.agencysuite.files.api;

import io.swagger.v3.oas.annotations.media.Schema;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import ma.agencysuite.files.application.FileManagement;
import ma.agencysuite.files.application.FileUsages;
import ma.agencysuite.files.domain.FileStatus;
import ma.agencysuite.files.domain.Folder;
import ma.agencysuite.files.domain.StoredFile;
import org.springframework.data.domain.Page;

/** Reponses de l'API des fichiers. Jamais de cle d'objet ni de donnee interne du stockage. */
final class FileResponses {

    private FileResponses() {
    }

    /**
     * Dossier d'un espace. {@code systemKey} non nul : dossier type, dont l'interface affiche la traduction de la cle
     * (le nom est alors la cle elle-meme) ; il ne peut etre ni renomme, ni deplace, ni supprime.
     */
    record FolderResponse(UUID id, UUID parentId, String name, String systemKey, boolean sensitive, long version) {

        static FolderResponse from(Folder folder) {
            return new FolderResponse(folder.getId(), folder.getParentId(), folder.getName(), folder.getSystemKey(),
                    folder.isSensitive(), folder.getVersion());
        }
    }

    /**
     * Fiche d'un fichier. Seul {@code CLEAN} est telechargeable. {@code scanSignature} : nom technique de la menace
     * pour un fichier {@code INFECTED} (nul sinon). {@code deletedAt} et {@code deletedBy} : renseignes seulement pour un
     * fichier de la corbeille.
     */
    record FileResponse(UUID id, UUID folderId, String name, String contentType, long size, FileStatus status,
            @Schema(nullable = true) String scanSignature, @Schema(nullable = true) Instant scannedAt,
            boolean sensitive, @Schema(nullable = true) String sha256, Instant createdAt, UUID createdBy, long version,
            @Schema(nullable = true) Instant deletedAt, @Schema(nullable = true) UUID deletedBy) {

        static FileResponse from(StoredFile file) {
            return new FileResponse(file.getId(), file.getFolderId(), file.getName(), file.getContentType(),
                    file.getSize(), file.getStatus(), file.getScanSignature(), file.getScannedAt(), file.isSensitive(),
                    file.getSha256(), file.getCreatedAt(), file.getCreatedBy(), file.getVersion(), file.getDeletedAt(),
                    file.getDeletedBy());
        }
    }

    /**
     * Fichier restaure de la corbeille : sa fiche, le <b>dossier ou il a ete remis</b> (pour que l'interface le dise a
     * l'utilisateur : c'est le dossier d'origine, ou Divers / Identite si celui-ci a ete supprime) et {@code renamed},
     * vrai si le nom a recu un suffixe {@code " (2)"}... parce que le dossier avait deja un fichier de ce nom.
     */
    record RestoredFileResponse(FileResponse file, FolderResponse folder, boolean renamed) {

        static RestoredFileResponse from(FileManagement.Restored restored) {
            return new RestoredFileResponse(FileResponse.from(restored.file()), FolderResponse.from(restored.folder()),
                    restored.renamed());
        }
    }

    /**
     * Espace utilise par l'agence et son quota, en octets. {@code usedBytes} compte la corbeille jusqu'a sa purge ;
     * {@code maxFileBytes} est la taille maximale d'un fichier.
     */
    record UsageResponse(long usedBytes, long quotaBytes, long maxFileBytes) {

        static UsageResponse from(FileUsages.Usage usage) {
            return new UsageResponse(usage.usedBytes(), usage.quotaBytes(), usage.maxFileBytes());
        }
    }

    /** Page de fichiers. */
    record FilePage(List<FileResponse> items, int page, int size, long totalElements, int totalPages) {

        static FilePage from(Page<StoredFile> result) {
            return new FilePage(result.map(FileResponse::from).getContent(), result.getNumber(), result.getSize(),
                    result.getTotalElements(), result.getTotalPages());
        }
    }
}
