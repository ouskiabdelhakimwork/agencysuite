/**
 * Module Echange de donnees (etape 7) : import de fiches depuis Excel ou CSV (US-301 a US-303). Fait partie du socle :
 * pas de {@code @RequiresModule}. Toutes les routes exigent {@code data.import}.
 *
 * <p>Depot chiffre, antivirus, lecture, correspondance proposee des colonnes, modele, abandon, purge (lot 7a1) ;
 * validation, doublons et application (lot 7a2), par les seules API publiques {@code CustomerImportApi} et
 * {@code TravelerImportApi} (crm, voyageurs au lot 7b1), {@code SupplierImportApi} (supplier, lot 7b2) et
 * {@code IamApi} (iam, module socle). Un {@code RecordImporter} par type de fiche.
 */
@ApplicationModule(displayName = "Data exchange", allowedDependencies = {"shared", "crm", "iam", "supplier"})
package ma.agencysuite.dataexchange;

import org.springframework.modulith.ApplicationModule;
