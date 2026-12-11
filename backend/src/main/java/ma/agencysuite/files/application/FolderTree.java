package ma.agencysuite.files.application;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import ma.agencysuite.files.domain.Folder;

/**
 * Arborescence des dossiers d'UN espace, chargee en memoire (quelques dizaines de dossiers) pour verifier les regles qui
 * demandent de la voir en entier : profondeur, cycles, sous-arbre d'un dossier deplace. Les dossiers racines (type ou
 * crees par un utilisateur) ont {@code parentId} nul ; un dossier racine est a la profondeur 1.
 *
 * <p>Tolerante aux donnees incoherentes (un cycle ne peut pas exister, la base et les regles l'interdisent) : les
 * parcours sont bornes pour ne jamais boucler.
 */
final class FolderTree {

    /** Profondeur maximale d'un dossier (la racine de l'espace n'est pas comptee ; un dossier type est a la profondeur 1). */
    static final int MAX_DEPTH = 5;

    private final Map<UUID, Folder> byId = new HashMap<>();
    private final Map<UUID, List<Folder>> childrenOf = new HashMap<>();

    FolderTree(List<Folder> folders) {
        for (Folder folder : folders) {
            byId.put(folder.getId(), folder);
        }
        for (Folder folder : folders) {
            if (folder.getParentId() != null) {
                childrenOf.computeIfAbsent(folder.getParentId(), key -> new ArrayList<>()).add(folder);
            }
        }
    }

    /** Profondeur du dossier : 1 pour un dossier racine, 2 pour son enfant... */
    int depth(Folder folder) {
        int depth = 1;
        Folder current = folder;
        while (current.getParentId() != null && depth <= byId.size()) {
            current = byId.get(current.getParentId());
            if (current == null) {
                break;
            }
            depth++;
        }
        return depth;
    }

    /** Hauteur du sous-arbre : 1 pour un dossier sans sous-dossier, 2 s'il en a, etc. */
    int height(Folder folder) {
        return height(folder, 0);
    }

    private int height(Folder folder, int level) {
        if (level > byId.size()) {
            return 1;
        }
        int tallest = 0;
        for (Folder child : childrenOf.getOrDefault(folder.getId(), List.of())) {
            tallest = Math.max(tallest, height(child, level + 1));
        }
        return 1 + tallest;
    }

    /** Vrai si {@code candidate} est {@code ancestor} lui-meme ou l'un de ses descendants. */
    boolean isSelfOrDescendant(Folder candidate, Folder ancestor) {
        Folder current = candidate;
        for (int steps = 0; current != null && steps <= byId.size(); steps++) {
            if (current.getId().equals(ancestor.getId())) {
                return true;
            }
            current = current.getParentId() == null ? null : byId.get(current.getParentId());
        }
        return false;
    }

    /** Le dossier et tous ses descendants. */
    List<Folder> subtree(Folder root) {
        List<Folder> result = new ArrayList<>();
        collect(root, result, 0);
        return result;
    }

    private void collect(Folder folder, List<Folder> into, int level) {
        into.add(folder);
        if (level > byId.size()) {
            return;
        }
        for (Folder child : childrenOf.getOrDefault(folder.getId(), List.of())) {
            collect(child, into, level + 1);
        }
    }
}
