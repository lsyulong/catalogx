package io.catalogx.spi;

import java.util.List;

public interface CatalogProvider extends Provider {
    List<CatalogReference> listCatalogs(String metalake);

    List<String> listSchemas(String metalake, String catalog);

    List<String> listTables(String metalake, String catalog, String schema);

    TableReference loadTable(String metalake, String catalog, String schema, String table);

    record TableReference(String name, String description) {}

    record CatalogReference(String name, String namespace) {}
}
