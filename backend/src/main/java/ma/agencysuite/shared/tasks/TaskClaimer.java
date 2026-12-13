package ma.agencysuite.shared.tasks;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import ma.agencysuite.shared.tenant.AgencyId;

/**
 * Prise en charge et purge des tâches de <b>toutes</b> les agences : les deux seules opérations de la file qui
 * traversent les agences, avec un contrat étroit.
 *
 * <p>L'implémentation ({@link SqlFunctionTaskClaimer}) passe par deux fonctions SQL dédiées plutôt que par le
 * périmètre plateforme : voir la migration V13 et la décision du lot 1b. Aucun périmètre n'est ouvert pour
 * appeler ces méthodes.
 *
 * <p>Les fonctions SQL vérifient leurs paramètres (migration V13) et lèvent l'erreur {@code 22023} avant toute
 * écriture : {@code limit} de 1 à 100 ; bail ({@code leaseUntil - now}) de 1 seconde à 1 heure ; {@code now} à moins
 * de 5 minutes de l'horloge de la base ; {@code before} au plus tard « maintenant moins 1 jour ». Les réglages de
 * {@link TaskProperties} respectent ces bornes ; l'horloge de l'application doit être synchronisée (NTP).
 */
interface TaskClaimer {

    /**
     * Une tâche prise en charge : ni la charge utile (relue dans le périmètre de l'agence par l'exécuteur), ni
     * aucune autre colonne.
     *
     * @param failedAttempts tentatives déjà perdues ou échouées : la tentative qui commence porte le numéro
     *        {@code failedAttempts + 1}
     */
    record ClaimedTask(UUID id, AgencyId agencyId, String type, int failedAttempts) {
    }

    /**
     * Prend jusqu'à {@code limit} tâches prêtes et les passe en {@code RUNNING} sous bail (jusqu'à
     * {@code leaseUntil}, pour {@code workerId}). Deux exécuteurs en parallèle ne prennent jamais la même tâche. La
     * liste rendue ne dépasse jamais {@code limit} (garanti par la migration V16 ; l'exécuteur se défend quand même).
     * Une tâche en cours dont le bail a expiré est reprise (la tentative perdue compte) ou, si c'était la dernière,
     * passe en {@code FAILED}.
     */
    List<ClaimedTask> claim(int limit, Instant now, Instant leaseUntil, String workerId);

    /** Supprime les tâches {@code DONE} terminées avant {@code before} ; rend leur nombre. */
    int purgeFinished(Instant before);
}
