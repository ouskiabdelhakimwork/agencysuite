package ma.agencysuite.files.infrastructure;

import jakarta.persistence.EntityManager;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import ma.agencysuite.shared.tenant.AgencyId;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Les agences qui ont du travail de maintenance de fichiers, par la fonction SQL {@code agencies_with_file_maintenance}
 * (migration V15), appelee par requete native Hibernate. Meme principe que la prise en charge des taches
 * ({@code SqlFunctionTaskClaimer}, V13) :
 *
 * <p><b>Aucun perimetre n'est ouvert</b> : ni plateforme (qui donnerait lecture et ecriture sur toutes les tables de
 * toutes les agences), ni agence. La session s'ouvre « sans agence » (rien n'est visible par la RLS) ; seule la fonction,
 * {@code SECURITY DEFINER} a contrat etroit, voit les fichiers de toutes les agences, ne les modifie pas et ne rend que
 * des <b>identifiants d'agences</b>. Chaque agence est ensuite traitee dans son propre perimetre.
 */
@Component
public class MaintenanceAgencies {

    /** Nombre maximal d'agences rendues par appel : la borne de la fonction SQL. */
    public static final int MAX_AGENCIES = 100;

    private static final String QUERY = """
            SELECT work_agency_id
            FROM agencies_with_file_maintenance(CAST(:now AS timestamptz), CAST(:uploadingBefore AS timestamptz),
                                                CAST(:pendingBefore AS timestamptz), CAST(:trashedBefore AS timestamptz),
                                                CAST(:limit AS integer))
            """;

    private final EntityManager entityManager;
    private final TransactionTemplate transaction;

    MaintenanceAgencies(EntityManager entityManager, PlatformTransactionManager transactionManager) {
        this.entityManager = entityManager;
        this.transaction = new TransactionTemplate(transactionManager);
        this.transaction.setReadOnly(true);
    }

    /**
     * Agences ayant au moins un envoi interrompu, une analyse perdue ou un fichier a purger, dans un ordre aleatoire, au
     * plus {@link #MAX_AGENCIES}.
     *
     * @param now l'instant courant (a moins de 5 minutes de l'horloge de la base, sinon la fonction refuse)
     * @param uploadingBefore fiches {@code UPLOADING} creees avant cet instant
     * @param pendingBefore fiches {@code PENDING} non modifiees depuis cet instant
     * @param trashedBefore fichiers supprimes avant cet instant
     */
    @SuppressWarnings("unchecked")
    public List<AgencyId> find(Instant now, Instant uploadingBefore, Instant pendingBefore, Instant trashedBefore) {
        List<UUID> ids = transaction.execute(status -> (List<UUID>) entityManager.createNativeQuery(QUERY)
                .setParameter("now", now)
                .setParameter("uploadingBefore", uploadingBefore)
                .setParameter("pendingBefore", pendingBefore)
                .setParameter("trashedBefore", trashedBefore)
                .setParameter("limit", MAX_AGENCIES)
                .getResultList());
        return ids.stream().map(AgencyId::new).toList();
    }
}
