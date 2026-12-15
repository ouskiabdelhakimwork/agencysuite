package ma.agencysuite.platform.infrastructure;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import java.util.UUID;
import ma.agencysuite.platform.domain.Agency;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface AgencyRepository extends JpaRepository<Agency, UUID> {

    /**
     * Ligne de l'agence verrouillée en écriture jusqu'à la fin de la transaction : deux dépôts de logo ou deux
     * changements de couleurs de la même agence se suivent au lieu de se croiser (la clé de l'objet du logo
     * dépend de la version lue).
     *
     * <p>Avec PostgreSQL, Hibernate traduit {@code PESSIMISTIC_WRITE} en {@code FOR NO KEY UPDATE} (vérifié dans
     * {@code PostgreSQLDialect.getForUpdateString()}, Hibernate 7.4) : ce verrou ne bloque pas le contrôle de clé
     * étrangère de la transaction indépendante qui crée la clé de chiffrement de l'agence au premier dépôt
     * ({@code agency_encryption_key.agency_id}). Un {@code FOR UPDATE} complet la ferait attendre la transaction
     * appelante, qui l'attend : ne jamais passer à un verrou plus fort sans revoir ce point.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select a from Agency a where a.id = :id")
    Optional<Agency> findForUpdateById(@Param("id") UUID id);

    Optional<Agency> findBySubdomain(String subdomain);

    boolean existsBySubdomain(String subdomain);
}
