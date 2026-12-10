package ma.agencysuite.files.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;
import java.util.Objects;
import java.util.UUID;
import ma.agencysuite.files.FileWorkspaceType;
import ma.agencysuite.shared.persistence.AuthoredAgencyEntity;

/**
 * Dossier d'un espace de fichiers (migration V14). Appartient a une agence ({@code agency_id} rempli et filtre par
 * Hibernate, RLS en seconde barriere).
 *
 * <p>Un <b>dossier type</b> ({@link #getSystemKey()} non nul) est a la racine, porte sa cle pour nom et est intouchable ;
 * son nom affiche est la traduction de la cle, faite par l'interface. Un dossier <b>sensible</b> (Identite, et tout ce
 * qu'il contient) n'est visible qu'avec la permission {@code identity.read}.
 */
@Entity
@Table(name = "folder")
public class Folder extends AuthoredAgencyEntity {

    @Enumerated(EnumType.STRING)
    @Column(name = "workspace_type", nullable = false, updatable = false, length = 20)
    private FileWorkspaceType workspaceType;

    /** Client ou voyageur ; {@code null} pour l'espace interne. Jamais modifie : un dossier ne change pas d'espace. */
    @Column(name = "workspace_id", updatable = false)
    private UUID workspaceId;

    @Column(name = "parent_id")
    private UUID parentId;

    @Column(nullable = false, length = 255)
    private String name;

    @Column(name = "system_key", updatable = false, length = 50)
    private String systemKey;

    @Column(nullable = false)
    private boolean sensitive;

    protected Folder() {
        // pour JPA
    }

    /** Dossier type a la racine de l'espace : son nom est sa cle. */
    public static Folder system(FileWorkspaceType workspaceType, UUID workspaceId, String systemKey,
            boolean sensitive) {
        Folder folder = new Folder();
        folder.workspaceType = Objects.requireNonNull(workspaceType, "workspaceType");
        folder.workspaceId = workspaceId;
        folder.systemKey = Objects.requireNonNull(systemKey, "systemKey");
        folder.name = systemKey;
        folder.sensitive = sensitive;
        return folder;
    }

    public FileWorkspaceType getWorkspaceType() {
        return workspaceType;
    }

    public UUID getWorkspaceId() {
        return workspaceId;
    }

    public UUID getParentId() {
        return parentId;
    }

    public String getName() {
        return name;
    }

    /** Cle du dossier type ; {@code null} pour un dossier cree par un utilisateur. */
    public String getSystemKey() {
        return systemKey;
    }

    public boolean isSensitive() {
        return sensitive;
    }

    public boolean isSystem() {
        return systemKey != null;
    }
}
