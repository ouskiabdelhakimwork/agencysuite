package ma.agencysuite.shared.tasks;

import java.util.Map;
import java.util.regex.Pattern;

/**
 * Contrôle de la charge utile d'une tâche : <b>des identifiants et des codes seulement</b>. Aucun nom, e-mail,
 * numéro de document, téléphone ni nom de fichier : la charge utile est stockée en clair dans {@code background_task}
 * et peut être lue par quiconque lit cette table (sauvegardes, exploitation), alors que le chiffrement par agence
 * protège les contenus des fichiers, pas la file.
 *
 * <p>Valeurs acceptées : un identifiant (UUID en minuscules, forme canonique), un code (majuscules, chiffres et
 * soulignés, 50 caractères au plus, commençant par une lettre), un entier de 0 à 9 999 (version, compteur) ou un
 * booléen. Clés : mots en {@code camelCase} de 40 caractères au plus. Pas de valeur nulle, de chaîne libre ni de
 * structure imbriquée ; 20 entrées au plus.
 *
 * <p><b>Limite assumée</b> : ce contrôle est un filet de sécurité, pas une preuve. Une chaîne en majuscules et
 * chiffres (par exemple {@code AB1234567}) a la forme d'un code : la règle reste celle de la Javadoc de
 * {@link TaskQueue#enqueue} : on ne met dans une charge utile que l'identifiant de la donnée à traiter, et le
 * gestionnaire relit cette donnée dans le périmètre de l'agence.
 *
 * <p>Les messages d'erreur nomment la clé fautive (choisie par le développeur) et jamais la valeur.
 */
final class TaskPayloads {

    static final int MAX_ENTRIES = 20;
    static final int MAX_INTEGER = 9_999;

    private static final Pattern KEY = Pattern.compile("[a-z][A-Za-z0-9]{0,39}");
    private static final Pattern UUID = Pattern.compile(
            "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_]{0,49}");

    private TaskPayloads() {
    }

    /** @throws InvalidTaskPayloadException si la charge utile contient autre chose que des identifiants et des codes */
    static void validate(Map<String, Object> payload) {
        if (payload == null) {
            throw new InvalidTaskPayloadException("charge utile absente");
        }
        if (payload.size() > MAX_ENTRIES) {
            throw new InvalidTaskPayloadException("trop d'entrees (" + MAX_ENTRIES + " au plus)");
        }
        for (Map.Entry<String, Object> entry : payload.entrySet()) {
            String key = entry.getKey();
            if (key == null || !KEY.matcher(key).matches()) {
                throw new InvalidTaskPayloadException("cle refusee (mot en camelCase attendu)");
            }
            if (!isAllowed(entry.getValue())) {
                throw new InvalidTaskPayloadException("la valeur de \"" + key
                        + "\" n'est ni un identifiant, ni un code, ni un petit entier, ni un booleen");
            }
        }
    }

    private static boolean isAllowed(Object value) {
        return switch (value) {
            case String text -> UUID.matcher(text).matches() || CODE.matcher(text).matches();
            case Integer number -> number >= 0 && number <= MAX_INTEGER;
            case Long number -> number >= 0 && number <= MAX_INTEGER;
            case Boolean flag -> true;
            case null, default -> false;
        };
    }
}
