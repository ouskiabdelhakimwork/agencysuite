package ma.agencysuite.crm.infrastructure;

import java.util.List;
import java.util.UUID;
import ma.agencysuite.crm.domain.Customer;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

/** Clients de l'agence courante (filtre @TenantId + RLS). */
public interface CustomerRepository extends JpaRepository<Customer, UUID>, JpaSpecificationExecutor<Customer> {

    /** Clients non archives ayant cet e-mail (deja normalise), candidats au doublon probable. */
    List<CustomerIdentity> findTop10ByArchivedAtIsNullAndEmailOrderByNameAscIdAsc(String email);

    /** Clients non archives ayant ce telephone (E.164), candidats au doublon probable. */
    List<CustomerIdentity> findTop10ByArchivedAtIsNullAndPhoneOrderByNameAscIdAsc(String phone);

    /** Clients non archives ayant cet ICE, candidats au doublon probable. */
    List<CustomerIdentity> findTop10ByArchivedAtIsNullAndIceOrderByNameAscIdAsc(String ice);

    /** Un client de l'agence, archive ou non, a cet e-mail. */
    boolean existsByEmail(String email);

    /** Un client de l'agence, archive ou non, a cet ICE. */
    boolean existsByIce(String ice);
}
