/**
 * Module Echange de donnees (etape 7) : import de fiches depuis Excel ou CSV (US-301 a US-303). Fait partie du socle :
 * pas de {@code @RequiresModule}. Les routes d'import exigent {@code data.import} ; les routes d'export
 * ({@code /api/v1/exports}, lot 7c, US-305) n'ont pas de permission propre : quiconque voit une liste peut l'exporter.
 *
 * <p>Depot chiffre, antivirus, lecture, correspondance proposee des colonnes, modele, abandon, purge (lot 7a1) ;
 * validation, doublons et application (lot 7a2), par les seules API publiques {@code CustomerImportApi} et
 * {@code TravelerImportApi} (crm, voyageurs au lot 7b1), {@code SupplierImportApi} (supplier, lot 7b2) et
 * {@code IamApi} (iam, module socle). Un {@code RecordImporter} par type de fiche.
 *
 * <p>Export Excel des listes (lot 7c) : {@code ListExporter} rappelle la requete de chaque liste par les seules API
 * publiques {@code CustomerExportApi}, {@code TravelerExportApi}, {@code RequestExportApi} (crm) et
 * {@code SupplierExportApi} (supplier) ; classeur en memoire, un export a la fois ({@code ExportGate}).
 */
@ApplicationModule(displayName = "Data exchange", allowedDependencies = {"shared", "crm", "iam", "supplier"})
package ma.agencysuite.dataexchange;

import org.springframework.modulith.ApplicationModule;
