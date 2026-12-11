package ma.agencysuite.files.application;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import ma.agencysuite.files.application.AgencyMaintenance.Outcome;
import ma.agencysuite.files.infrastructure.FilesProperties;
import ma.agencysuite.files.infrastructure.MaintenanceAgencies;
import ma.agencysuite.shared.security.Actor;
import ma.agencysuite.shared.security.ActorContext;
import ma.agencysuite.shared.tasks.TaskQueue;
import ma.agencysuite.shared.tenant.AgencyId;
import ma.agencysuite.shared.tenant.TenantContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Maintenance periodique des fichiers de <b>toutes les agences</b> (lot 2b) : envois interrompus, analyses perdues, purge
 * de la corbeille (voir {@link AgencyMaintenance}). Lancee par {@code FileMaintenanceScheduler} toutes les
 * {@code agencysuite.files.maintenance-interval}, coupee en test ({@code maintenance-enabled=false}) ; les tests
 * l'appellent a la main avec {@link #runOnce()}.
 *
 * <p><b>Aucun perimetre plateforme.</b> La liste des agences qui ont du travail vient d'une fonction SQL a contrat
 * etroit (V15, {@link MaintenanceAgencies}), qui ne modifie rien et ne rend que des identifiants d'agences. Chaque agence
 * est ensuite traitee dans <b>son propre perimetre</b> ({@code runAsAgency}), avec l'acteur {@code SYSTEM}, par
 * Hibernate et la Row Level Security : une agence ne touche jamais les fichiers d'une autre.
 *
 * <p><b>Horloge</b> : le {@code Clock} de l'application (comme la file de taches). La fonction SQL refuse une horloge a plus
 * de 5 minutes de celle de la base et des seuils hors de ses bornes (V15) : les tests vieillissent donc les lignes en
 * base, et non l'horloge.
 *
 * <p><b>Plusieurs instances</b> : chacune lance ce passage ; chaque fichier est traite sous verrou ({@code SKIP LOCKED}) et
 * revalide dans sa transaction : jamais de double traitement.
 */
@Service
public class FileMaintenance {

    private static final Logger LOG = LoggerFactory.getLogger(FileMaintenance.class);

    /** La fonction SQL (V15) refuse une analyse en attente de moins d'une heure. */
    private static final Duration MIN_SCAN_LOST_AGE = Duration.ofHours(1).plusMinutes(1);

    /**
     * Resultat d'un passage.
     *
     * @param agencies agences traitees
     * @param abandonedUploads envois interrompus nettoyes
     * @param lostScans analyses perdues passees en {@code SCAN_FAILED}
     * @param purgedFiles fichiers de la corbeille effaces
     * @param failures fichiers ou agences en erreur (retraites au passage suivant)
     */
    public record Result(int agencies, int abandonedUploads, int lostScans, int purgedFiles, int failures) {
    }

    private final MaintenanceAgencies agencies;
    private final AgencyMaintenance maintenance;
    private final FilesProperties properties;
    private final TaskQueue queue;
    private final Clock clock;

    FileMaintenance(MaintenanceAgencies agencies, AgencyMaintenance maintenance, FilesProperties properties,
            TaskQueue queue, Clock clock) {
        this.agencies = agencies;
        this.maintenance = maintenance;
        this.properties = properties;
        this.queue = queue;
        this.clock = clock;
    }

    /**
     * Age au-dela duquel une fiche {@code PENDING} est une analyse perdue : la duree maximale d'une tache d'analyse (de
     * son enregistrement a son echec definitif, d'apres {@code scan-max-attempts}) plus une marge, d'au moins une heure
     * (borne de la fonction SQL).
     */
    Duration scanLostAfter() {
        Duration age = queue.maxDuration(properties.scanMaxAttempts()).plus(properties.scanLostMargin());
        return age.compareTo(MIN_SCAN_LOST_AGE) < 0 ? MIN_SCAN_LOST_AGE : age;
    }

    /** Un passage sur toutes les agences qui ont du travail. Ne leve jamais d'exception pour une agence en erreur. */
    public Result runOnce() {
        Instant now = clock.instant();
        Instant uploadingBefore = now.minus(properties.uploadAbandonedAfter());
        Instant scanLostBefore = now.minus(scanLostAfter());
        Instant trashedBefore = now.minus(properties.trashRetention());
        List<AgencyId> toProcess = agencies.find(now, uploadingBefore, scanLostBefore, trashedBefore);

        int uploads = 0;
        int scans = 0;
        int purged = 0;
        int failures = 0;
        for (AgencyId agency : toProcess) {
            try {
                Outcome[] outcomes = TenantContext.callAsAgency(agency, () -> ActorContext.callAs(Actor.SYSTEM, () ->
                        new Outcome[] {maintenance.abandonedUploads(uploadingBefore),
                                maintenance.lostScans(scanLostBefore), maintenance.purgeTrash(trashedBefore)}));
                uploads += outcomes[0].done();
                scans += outcomes[1].done();
                purged += outcomes[2].done();
                failures += outcomes[0].failed() + outcomes[1].failed() + outcomes[2].failed();
            } catch (RuntimeException e) {
                failures++;
                LOG.warn("Maintenance des fichiers : agence en erreur, nouvel essai au prochain passage : agence={}, "
                        + "exception={}", agency, e.getClass().getSimpleName());
            }
        }
        if (uploads + scans + purged + failures > 0) {
            LOG.info("Maintenance des fichiers : agences={}, envois interrompus={}, analyses perdues={}, "
                    + "fichiers purges={}, erreurs={}", toProcess.size(), uploads, scans, purged, failures);
        }
        return new Result(toProcess.size(), uploads, scans, purged, failures);
    }
}
