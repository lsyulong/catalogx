package io.catalogx.flink;

import org.apache.calcite.plan.RelOptTable;
import org.apache.calcite.rel.RelNode;
import org.apache.calcite.rel.RelVisitor;
import org.apache.calcite.rel.core.TableFunctionScan;
import org.apache.calcite.rel.core.TableScan;
import org.apache.calcite.rex.RexShuttle;
import org.apache.calcite.rex.RexSubQuery;
import org.apache.flink.table.catalog.Column;
import org.apache.flink.table.catalog.ObjectIdentifier;
import org.apache.flink.table.operations.SinkModifyOperation;
import org.apache.flink.table.planner.operations.PlannerQueryOperation;
import org.apache.flink.table.planner.plan.schema.TableSourceTable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;

final class ColumnLineage {
    private static final int MAX_INPUTS = 64;
    private static final int MAX_DEPENDENCIES = 1024;

    private ColumnLineage() {}

    record Dataset(String namespace, String name) {}

    record InputField(String namespace, String name, String field) {}

    record Plan(Dataset target, List<Dataset> inputs, Map<String, List<InputField>> columns) {}

    static Optional<Plan> capture(String namespace, SinkModifyOperation insert) {
        if (!(insert.getChild() instanceof PlannerQueryOperation operation)
                || insert.getContextResolvedTable().isAnonymous()) return Optional.empty();
        var inputs = new LinkedHashSet<Dataset>();
        RelNode tree = operation.getCalciteTree();
        var scans =
                new RelVisitor() {
                    boolean unsupported;

                    @Override
                    public void visit(RelNode node, int ordinal, RelNode parent) {
                        if (unsupported) return;
                        if (node instanceof TableFunctionScan) {
                            unsupported = true;
                            return;
                        }
                        node.accept(
                                new RexShuttle() {
                                    @Override
                                    public RexSubQuery visitSubQuery(RexSubQuery subQuery) {
                                        unsupported = true;
                                        return subQuery;
                                    }
                                });
                        if (node instanceof TableScan scan) {
                            var input = source(namespace, scan.getTable());
                            if (input.isPresent() && inputs.size() <= MAX_INPUTS)
                                inputs.add(input.get());
                            else unsupported = true;
                        }
                        super.visit(node, ordinal, parent);
                    }
                };
        scans.go(tree);
        if (scans.unsupported || inputs.isEmpty() || inputs.size() > MAX_INPUTS)
            return Optional.empty();
        var target = dataset(namespace, insert.getContextResolvedTable().getIdentifier());
        var targets = targetColumns(insert, tree.getRowType().getFieldCount());
        var columns =
                targets.isEmpty()
                        ? Map.<String, List<InputField>>of()
                        : origins(namespace, tree, targets, inputs);
        return Optional.of(new Plan(target, List.copyOf(inputs), columns));
    }

    private static List<String> targetColumns(SinkModifyOperation insert, int fieldCount) {
        var all = insert.getContextResolvedTable().getResolvedSchema().getColumns();
        if (fieldCount > MAX_DEPENDENCIES
                || !insert.getStaticPartitions().isEmpty()
                || all.stream().anyMatch(c -> !c.isPhysical())) return List.of();
        return all.size() == fieldCount ? all.stream().map(Column::getName).toList() : List.of();
    }

    private static Map<String, List<InputField>> origins(
            String namespace, RelNode tree, List<String> targets, LinkedHashSet<Dataset> inputs) {
        var result = new LinkedHashMap<String, List<InputField>>();
        var query = tree.getCluster().getMetadataQuery();
        int dependencies = 0;
        for (int i = 0; i < targets.size(); i++) {
            if (!catalogName(targets.get(i))) return Map.of();
            var origins = query.getColumnOrigins(tree, i);
            if (origins == null || origins.size() > MAX_DEPENDENCIES - dependencies)
                return Map.of();
            var fields = new ArrayList<InputField>();
            for (var origin : origins) {
                var table = origin.getOriginTable();
                var input = source(namespace, table);
                if (input.isEmpty() || !inputs.contains(input.get())) return Map.of();
                var names = table.getRowType().getFieldNames();
                int index = origin.getOriginColumnOrdinal();
                if (index < 0 || index >= names.size() || !catalogName(names.get(index)))
                    return Map.of();
                fields.add(new InputField(namespace, input.get().name(), names.get(index)));
            }
            dependencies += fields.size();
            if (!fields.isEmpty()) {
                result.put(
                        targets.get(i),
                        fields.stream()
                                .distinct()
                                .sorted(
                                        Comparator.comparing(InputField::name)
                                                .thenComparing(InputField::field))
                                .toList());
            }
        }
        return result;
    }

    private static Optional<Dataset> source(String namespace, RelOptTable table) {
        var source = table.unwrap(TableSourceTable.class);
        if (source == null || source.contextResolvedTable().isAnonymous()) return Optional.empty();
        return Optional.of(dataset(namespace, source.contextResolvedTable().getIdentifier()));
    }

    private static Dataset dataset(String namespace, ObjectIdentifier id) {
        var segments = id.toList();
        if (segments.stream().anyMatch(part -> !catalogName(part) || part.contains(".")))
            throw new IllegalArgumentException(
                    "Flink lineage identifiers cannot contain a separator");
        String name = String.join(".", segments);
        if (namespace.length() + 1 + name.length() > 255)
            throw new IllegalArgumentException("Flink lineage dataset name is too long");
        return new Dataset(namespace, name);
    }

    private static boolean catalogName(String value) {
        return !value.isBlank()
                && value.length() <= 255
                && value.chars().noneMatch(Character::isISOControl);
    }
}
