package ma.agencysuite.supplier.application;

import java.util.ArrayList;
import java.util.List;
import ma.agencysuite.shared.export.ExportResult;
import ma.agencysuite.shared.export.InvalidExportFilterException;
import ma.agencysuite.supplier.SupplierExportApi;
import ma.agencysuite.supplier.application.CatalogSort.SupplierSort;
import ma.agencysuite.supplier.application.SupplierRegistry.SupplierSummary;
import ma.agencysuite.supplier.domain.Supplier;
import ma.agencysuite.supplier.domain.SupplierType;
import org.springframework.data.domain.Page;
import org.springframework.stereotype.Service;

/**
 * Export de la liste des fournisseurs (US-305) : rappelle {@link SupplierRegistry#search} avec les memes filtres et le
 * meme tri que l'ecran, page apres page. Le total vient de la premiere page ; au-dela de la limite, rien d'autre n'est
 * lu.
 */
@Service
class SupplierExports implements SupplierExportApi {

    private final SupplierRegistry registry;

    SupplierExports(SupplierRegistry registry) {
        this.registry = registry;
    }

    @Override
    public ExportResult<Row> export(Filter filter, int maxRows) {
        SupplierType type = null;
        if (filter.type() != null) {
            try {
                type = SupplierType.valueOf(filter.type());
            } catch (IllegalArgumentException e) {
                throw new InvalidExportFilterException("type");
            }
        }
        SupplierSort sort = SupplierSort.fromParameter(filter.sort());
        Page<SupplierSummary> first = page(filter, type, sort, 0);
        if (first.getTotalElements() > maxRows) {
            return new ExportResult.TooLarge<>(first.getTotalElements());
        }
        List<Row> rows = new ArrayList<>(Math.toIntExact(first.getTotalElements()));
        first.forEach(summary -> rows.add(row(summary.supplier())));
        for (int number = 1; number < first.getTotalPages(); number++) {
            Page<SupplierSummary> next = page(filter, type, sort, number);
            if (rows.size() + next.getNumberOfElements() > maxRows) {
                // Des fiches sont apparues pendant la lecture : la liste a depasse la limite entre-temps
                return new ExportResult.TooLarge<>(next.getTotalElements());
            }
            next.forEach(summary -> rows.add(row(summary.supplier())));
        }
        return new ExportResult.Rows<>(rows);
    }

    private Page<SupplierSummary> page(Filter filter, SupplierType type, SupplierSort sort, int number) {
        return registry.search(filter.q(), type, filter.city(), filter.archived(), sort, number,
                SupplierRegistry.MAX_PAGE_SIZE);
    }

    private static Row row(Supplier s) {
        return new Row(s.getType().name(), s.getName(), s.getIce(), s.getEmail(), s.getPhone(), s.getContactName(),
                s.getAddressLine(), s.getCity(), s.getCountry(), s.getDefaultCurrency(), s.getPaymentTerms(),
                s.getNotes());
    }
}
