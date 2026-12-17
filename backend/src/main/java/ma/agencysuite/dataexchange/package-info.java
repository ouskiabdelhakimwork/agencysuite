/**
 * Module Echange de donnees (etape 7) : import de fiches depuis Excel ou CSV (US-301 a US-303). Fait partie du socle :
 * pas de {@code @RequiresModule}. Toutes les routes exigent {@code data.import}.
 *
 * <p>Lot 7a1 : depot chiffre, antivirus, lecture, correspondance proposee des colonnes, modele, abandon, purge. La
 * validation et l'application (lot 7a2) passeront par les API publiques de {@code crm} et {@code iam}, qui
 * s'ajouteront alors aux dependances autorisees.
 */
@ApplicationModule(displayName = "Data exchange", allowedDependencies = {"shared"})
package ma.agencysuite.dataexchange;

import org.springframework.modulith.ApplicationModule;
