package io.catalogx.lance;

import io.catalogx.spi.LanceSearch;
import io.catalogx.spi.LanceSearch.Describe;
import io.catalogx.spi.LanceSearch.Hit;
import io.catalogx.spi.LanceSearch.Input;
import io.catalogx.spi.LanceSearch.Result;
import io.catalogx.spi.LanceSearch.VectorField;

import org.apache.arrow.memory.RootAllocator;
import org.apache.arrow.vector.Float4Vector;
import org.apache.arrow.vector.types.FloatingPointPrecision;
import org.apache.arrow.vector.types.pojo.ArrowType;
import org.apache.arrow.vector.types.pojo.Field;
import org.lance.Dataset;
import org.lance.index.DistanceType;
import org.lance.ipc.Query;
import org.lance.ipc.ScanOptions;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

final class LanceDatasets {
    private final Path root;
    private final LanceObjectStore objectStore;

    LanceDatasets(Path warehouse, LanceObjectStore objectStore) throws IOException {
        this.objectStore = objectStore;
        if (warehouse == null && objectStore != null) {
            root = null;
            return;
        }
        if (warehouse == null) throw new IllegalArgumentException("Expected a warehouse");
        if (!warehouse.isAbsolute())
            throw new IllegalArgumentException("Expected an absolute warehouse path");
        root = warehouse.toRealPath();
        if (!Files.isDirectory(root))
            throw new IllegalArgumentException("Expected a warehouse directory");
    }

    Object run(String location, Input input) throws IOException {
        if (location == null || location.length() > 2048) throw new IllegalArgumentException();
        try (var allocator = new RootAllocator(128L * 1024 * 1024);
                var dataset = open(location, allocator)) {
            var fields = describe(dataset.getSchema().getFields());
            return input == null ? fields : search(dataset, fields, input);
        }
    }

    private Dataset open(String location, RootAllocator allocator) throws IOException {
        if (location.startsWith("s3:")) {
            if (objectStore == null) throw new IllegalArgumentException();
            String uri = objectStore.resolve(location);
            return Dataset.open()
                    .allocator(allocator)
                    .uri(uri)
                    .readOptions(objectStore.options())
                    .build();
        }
        Path directory = locate(location);
        return Dataset.open().allocator(allocator).uri(directory.toString()).build();
    }

    private Path locate(String location) throws IOException {
        if (root == null) throw new IllegalArgumentException();
        Path path =
                location.startsWith("file:") ? Path.of(URI.create(location)) : Path.of(location);
        if (!path.isAbsolute() || !path.normalize().startsWith(root))
            throw new IllegalArgumentException();
        Path real = path.toRealPath();
        if (real.equals(root) || !real.startsWith(root) || !Files.isDirectory(real))
            throw new IllegalArgumentException();
        return real;
    }

    private static Describe describe(List<Field> schema) {
        var vectors = new ArrayList<VectorField>();
        var labels = new ArrayList<String>();
        for (Field field : schema) {
            if (!LanceSearch.fieldName(field.getName())) continue;
            ArrowType type = field.getType();
            if (vectors.size() < 32
                    && type instanceof ArrowType.FixedSizeList list
                    && list.getListSize() > 0
                    && list.getListSize() <= LanceSearch.MAX_DIMENSION
                    && field.getChildren().size() == 1
                    && field.getChildren()
                            .getFirst()
                            .getType()
                            .equals(new ArrowType.FloatingPoint(FloatingPointPrecision.SINGLE))) {
                vectors.add(new VectorField(field.getName(), list.getListSize()));
            } else if (labels.size() < 32
                    && field.getDictionary() == null
                    && (type instanceof ArrowType.Int || type instanceof ArrowType.Utf8)) {
                labels.add(field.getName());
            }
        }
        return new Describe(vectors, labels);
    }

    private static Result search(Dataset dataset, Describe fields, Input input) throws IOException {
        if (!fields.labels().contains(input.label())
                || !fields.vectors()
                        .contains(new VectorField(input.column(), input.vector().size())))
            throw new IllegalArgumentException("Invalid vector field, label field or dimension");
        float[] vector = new float[input.vector().size()];
        for (int i = 0; i < vector.length; i++) vector[i] = input.vector().get(i);
        Query query =
                new Query.Builder()
                        .setColumn(input.column())
                        .setKey(vector)
                        .setK(input.limit())
                        .setDistanceType(DistanceType.L2)
                        .build();
        var scan =
                new ScanOptions.Builder()
                        .columns(List.of(input.label(), "_distance"))
                        .batchSize(input.limit())
                        .limit(input.limit())
                        .nearest(query)
                        .build();
        var hits = new ArrayList<Hit>(input.limit());
        try (var scanner = dataset.newScan(scan);
                var batches = scanner.scanBatches()) {
            while (hits.size() < input.limit() && batches.loadNextBatch()) {
                var batch = batches.getVectorSchemaRoot();
                var labels = batch.getVector(input.label());
                var distances = (Float4Vector) batch.getVector("_distance");
                for (int i = 0; i < batch.getRowCount() && hits.size() < input.limit(); i++) {
                    if (distances.isNull(i) || !Float.isFinite(distances.get(i))) continue;
                    var value = labels.getObject(i);
                    String label = value == null ? null : value.toString();
                    hits.add(
                            new Hit(
                                    label == null || label.length() <= 256
                                            ? label
                                            : label.substring(0, 256),
                                    distances.get(i)));
                }
            }
        } catch (IOException | RuntimeException error) {
            throw error;
        } catch (Exception error) {
            throw new IOException("Lance scan cleanup failed", error);
        }
        return new Result(hits);
    }
}
