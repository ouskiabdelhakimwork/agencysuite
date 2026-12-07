package ma.agencysuite.supplier.infrastructure;

import java.sql.SQLException;
import java.util.Locale;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;

/**
 * Reconnaissance des contraintes des tables du module (migrations V9 et V11) dans les erreurs de la base.
 * Seule une contrainte nommee est reconnue : toute autre violation reste une erreur imprevue.
 */
public final class SupplierConstraints {

    /**
     * Deux tarifs non archives de la meme prestation et de la meme base n'ont aucun jour commun
     * (contrainte d'exclusion, migration V11).
     */
    public static final String RATE_NO_OVERLAP = "ex_rate_no_overlap";

    /** SQLState PostgreSQL d'une violation de contrainte d'exclusion (exclusion_violation). */
    private static final String EXCLUSION_VIOLATION = "23P01";

    private SupplierConstraints() {
    }

    /**
     * Vrai si l'erreur est la violation de {@value #RATE_NO_OVERLAP} : une ecriture a echappe au
     * controle applicatif du chevauchement (verrou de la prestation) et la base l'a refusee.
     *
     * <p>Hibernate 7 ne releve pas le nom d'une contrainte d'exclusion (son extracteur pour PostgreSQL
     * ne connait pas le SQLState 23P01) : le nom est alors lu dans le message de PostgreSQL, qui le
     * cite quelle que soit la langue du serveur ; l'etat SQL doit etre celui d'une exclusion.
     */
    public static boolean isRateOverlap(DataIntegrityViolationException error) {
        for (Throwable cause = error; cause != null; cause = cause.getCause()) {
            if (cause instanceof ConstraintViolationException violation
                    && isRateOverlapName(violation.getConstraintName())) {
                return true;
            }
            if (cause instanceof SQLException sql && EXCLUSION_VIOLATION.equals(sql.getSQLState())
                    && sql.getMessage() != null && sql.getMessage().contains(RATE_NO_OVERLAP)) {
                return true;
            }
        }
        return false;
    }

    private static boolean isRateOverlapName(String name) {
        return name != null && RATE_NO_OVERLAP.equals(name.toLowerCase(Locale.ROOT));
    }
}
