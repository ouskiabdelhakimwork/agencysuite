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
 *
 * <p>Un dossier cree par un utilisateur ({@link #child}) peut etre renomme, deplace (dans le meme espace) et supprime ;
 * les regles qui demandent de connaitre l'arborescence (profondeur, cycles, doublons, sensibilite) sont dans
 * {@code FolderManagement}, pas ici.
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

    /**
     * Dossier cree par un utilisateur, dans l'espace donne ({@code parentId} nul : a la racine de l'espace). Il herite de
     * la sensibilite de son parent (a decider par l'appelant, qui connait le parent).
     */
    public static Folder child(FileWorkspaceType workspaceType, UUID workspaceId, UUID parentId, String name,
            boolean sensitive) {
        Folder folder = new Folder();
        folder.workspaceType = Objects.requireNonNull(workspaceType, "workspaceType");
        folder.workspaceId = workspaceId;
        folder.parentId = parentId;
        folder.name = Objects.requireNonNull(name, "name");
        folder.sensitive = sensitive;
        return folder;
    }

    /** Renomme un dossier de l'utilisateur (le nom est deja valide par l'appelant). */
    public void rename(String newName) {
        requireUserFolder();
        this.name = Objects.requireNonNull(newName, "newName");
    }

    /** Deplace un dossier de l'utilisateur sous {@code newParentId} ({@code null} : a la racine de l'espace). */
    public void moveTo(UUID newParentId) {
        requireUserFolder();
        if (getId().equals(newParentId)) {
            throw new IllegalArgumentException("Un dossier ne peut pas etre son propre parent");
        }
        this.parentId = newParentId;
    }

    /** Le dossier entre dans une arborescence sensible : il le devient. Sans retour (un dossier sensible reste sensible). */
    public void markSensitive() {
        this.sensitive = true;
    }

    private void requireUserFolder() {
        if (systemKey != null) {
            throw new IllegalStateException("Un dossier type ne se modifie pas");
        }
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
