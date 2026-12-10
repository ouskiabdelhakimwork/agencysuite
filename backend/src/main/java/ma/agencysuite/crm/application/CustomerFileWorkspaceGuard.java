package ma.agencysuite.crm.application;

import java.util.UUID;
import ma.agencysuite.crm.infrastructure.CustomerRepository;
import ma.agencysuite.files.FileWorkspaceGuard;
import ma.agencysuite.files.FileWorkspaceType;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Espace de fichiers d'un client (module files, etape 6, lot 2) : dit au module files si la fiche client existe dans
 * l'agence courante et si elle est archivee, sans que files lise la table {@code customer}. Lit dans le perimetre de
 * l'appelant (filtre d'agence + RLS) : un client d'une autre agence est {@code UNKNOWN}. N'ouvre aucun perimetre.
 */
@Component
class CustomerFileWorkspaceGuard implements FileWorkspaceGuard {

    private final CustomerRepository customers;

    CustomerFileWorkspaceGuard(CustomerRepository customers) {
        this.customers = customers;
    }

    @Override
    public FileWorkspaceType workspaceType() {
        return FileWorkspaceType.CUSTOMER;
    }

    @Override
    @Transactional(readOnly = true)
    public Status status(UUID workspaceId) {
        if (workspaceId == null) {
            return Status.UNKNOWN;
        }
        return customers.findById(workspaceId)
                .map(customer -> customer.isArchived() ? Status.ARCHIVED : Status.ACTIVE)
                .orElse(Status.UNKNOWN);
    }
}
