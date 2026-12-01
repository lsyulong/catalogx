package io.catalogx.infrastructure.results;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import io.catalogx.core.DomainException;
import io.catalogx.core.execution.*;
import io.catalogx.spi.QueryProvider;

import java.io.*;
import java.nio.channels.Channels;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.*;
import java.time.Instant;
import java.util.*;

/**
 * Disk-backed results, opaque UUID keys, no symlink traversal, atomic publication and integrity
 * checks.
 */
public final class LocalResultStore implements ResultStore {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Path root;

    public LocalResultStore(Path directory) {
        try {
            root = directory.toAbsolutePath().normalize();
            Files.createDirectories(root);
            if (Files.isSymbolicLink(root) || !root.toRealPath().equals(root))
                throw new IOException("Symlink root");
            secure(root);
        } catch (IOException error) {
            throw new IllegalArgumentException(
                    "Result store must be a writable dedicated directory without symlinks");
        }
    }

    private static void secure(Path directory) throws IOException {
        if (Files.getFileAttributeView(directory, PosixFileAttributeView.class) != null)
            Files.setPosixFilePermissions(directory, PosixFilePermissions.fromString("rwx------"));
        else {
            var acl = Files.getFileAttributeView(directory, AclFileAttributeView.class);
            if (acl != null) {
                var owner = Files.getOwner(directory);
                acl.setAcl(
                        List.of(
                                AclEntry.newBuilder()
                                        .setType(AclEntryType.ALLOW)
                                        .setPrincipal(owner)
                                        .setPermissions(EnumSet.allOf(AclEntryPermission.class))
                                        .setFlags(
                                                AclEntryFlag.DIRECTORY_INHERIT,
                                                AclEntryFlag.FILE_INHERIT)
                                        .build()));
            }
        }
    }

    private static String key(String value) {
        if (value == null
                || !value.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))
            throw DomainException.invalid("结果标识无效");
        return value;
    }

    private Path path(String workspace, String id, String suffix) throws IOException {
        Path directory = root.resolve(key(workspace));
        if (!Files.exists(directory)) {
            try {
                Files.createDirectory(directory);
                secure(directory);
            } catch (FileAlreadyExistsException ignored) {
            }
        }
        if (Files.isSymbolicLink(directory) || !directory.toRealPath().startsWith(root))
            throw new IOException("Unsafe directory");
        Path file = directory.resolve(key(id) + suffix);
        if (Files.isSymbolicLink(file)) throw new IOException("Unsafe result");
        return file;
    }

    @Override
    public Writer create(String workspace, String id, boolean csv, long maxBytes) {
        try {
            if (Files.getFileStore(root).getUsableSpace() < maxBytes + 16L * 1024 * 1024)
                throw new DomainException(507, "RESULT_DISK_CAPACITY", "结果存储剩余空间不足");
            return new DiskWriter(path(workspace, id, csv ? ".csv" : ".jsonl"), csv, maxBytes);
        } catch (IOException error) {
            throw failure();
        }
    }

    private static DomainException failure() {
        return new DomainException(503, "RESULT_STORAGE_UNAVAILABLE", "结果文件不可用，请检查存储、校验值及保留期");
    }

    private static final class DiskWriter implements Writer {
        private final Path target, temporary;
        private final boolean csv;
        private final long limit;
        private final OutputStream stream;
        private final MessageDigest digest = ResultIntegrity.sha256();
        private final ResultIntegrity.Manifest manifest;
        private Path publishedManifest;
        private long bytes;
        private boolean header, committed, closed;

        DiskWriter(Path target, boolean csv, long limit) throws IOException {
            if (limit < 1024 || limit > 1024L * 1024 * 1024)
                throw new IllegalArgumentException("Invalid storage quota");
            this.target = target;
            this.csv = csv;
            this.limit = limit;
            temporary =
                    target.resolveSibling(target.getFileName() + "." + UUID.randomUUID() + ".part");
            manifest = csv ? new ResultIntegrity.Manifest() : null;
            stream =
                    new BufferedOutputStream(
                            Files.newOutputStream(
                                    temporary,
                                    StandardOpenOption.CREATE_NEW,
                                    StandardOpenOption.WRITE,
                                    LinkOption.NOFOLLOW_LINKS),
                            64 * 1024);
        }

        private void write(String text) {
            if (closed || committed) throw new IllegalStateException("Result writer closed");
            byte[] data = text.getBytes(StandardCharsets.UTF_8);
            if (bytes + data.length > limit)
                throw new DomainException(413, "RESULT_QUOTA", "结果超过文件字节预算");
            try {
                stream.write(data);
                digest.update(data);
                if (manifest != null) manifest.append(data);
                bytes += data.length;
            } catch (IOException e) {
                throw failure();
            }
        }

        @Override
        public void columns(List<QueryProvider.Column> columns) {
            if (header) throw new IllegalStateException("Duplicate result header");
            header = true;
            if (csv)
                write(
                        "\uFEFF"
                                + String.join(
                                        ",",
                                        columns.stream().map(c -> CsvCell.quote(c.name())).toList())
                                + "\r\n");
            else write(json(columns) + "\n");
        }

        @Override
        public void rows(List<List<String>> rows) {
            if (!header) throw new IllegalStateException("Missing header");
            for (var row : rows)
                write(
                        csv
                                ? String.join(",", row.stream().map(CsvCell::quote).toList())
                                        + "\r\n"
                                : json(row) + "\n");
        }

        @Override
        public Artifact commit() {
            if (!header || closed || committed)
                throw new IllegalStateException("Incomplete writer");
            try {
                stream.close();
                closed = true;
                String manifestHash = manifest == null ? "" : publishManifest();
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
                committed = true;
                return new Artifact(bytes, HexFormat.of().formatHex(digest.digest()), manifestHash);
            } catch (IOException e) {
                throw failure();
            }
        }

        private String publishManifest() throws IOException {
            byte[] hashes = manifest.finish();
            var finalPath = target.resolveSibling(target.getFileName() + ".chunks");
            var pending =
                    finalPath.resolveSibling(
                            finalPath.getFileName() + "." + UUID.randomUUID() + ".part");
            try {
                Files.write(
                        pending, hashes, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
                Files.move(pending, finalPath, StandardCopyOption.ATOMIC_MOVE);
                publishedManifest = finalPath;
                return HexFormat.of().formatHex(ResultIntegrity.sha256().digest(hashes));
            } finally {
                Files.deleteIfExists(pending);
            }
        }

        @Override
        public void close() {
            try {
                if (!closed) stream.close();
                if (!committed) {
                    Files.deleteIfExists(temporary);
                    if (publishedManifest != null) Files.deleteIfExists(publishedManifest);
                }
            } catch (IOException e) {
                throw failure();
            } finally {
                closed = true;
            }
        }

        private static String json(Object value) {
            try {
                return JSON.writeValueAsString(value);
            } catch (IOException e) {
                throw failure();
            }
        }
    }

    @Override
    public QueryProvider.QueryResult page(
            String workspace, String id, int page, int size, boolean truncated, Artifact artifact) {
        if (page < 1 || page > 100000 || size < 1 || size > 100)
            throw DomainException.invalid("分页无效");
        if (artifact.bytes() < 1 || artifact.bytes() > 4L * 1024 * 1024) throw failure();
        try (var input =
                Files.newInputStream(path(workspace, id, ".jsonl"), LinkOption.NOFOLLOW_LINKS)) {
            byte[] payload = readExact(input, (int) artifact.bytes());
            ResultIntegrity.verify(
                    HexFormat.of().parseHex(artifact.sha256()),
                    ResultIntegrity.sha256().digest(payload));
            try (var reader =
                    new BufferedReader(
                            new InputStreamReader(
                                    new ByteArrayInputStream(payload), StandardCharsets.UTF_8))) {
                return parsePage(reader, page, size, truncated);
            }
        } catch (IOException | IllegalArgumentException error) {
            throw failure();
        }
    }

    private static QueryProvider.QueryResult parsePage(
            Reader reader, int page, int size, boolean truncated) throws IOException {
        var columns =
                JSON.readValue(line(reader), new TypeReference<List<QueryProvider.Column>>() {});
        long offset = (long) (page - 1) * size;
        while (offset-- > 0)
            if (line(reader) == null)
                return new QueryProvider.QueryResult(columns, List.of(), truncated);
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < size; i++) {
            String row = line(reader);
            if (row == null) break;
            rows.add(JSON.readValue(row, new TypeReference<List<String>>() {}));
        }
        return new QueryProvider.QueryResult(columns, rows, truncated);
    }

    private static byte[] readExact(InputStream input, int expected) throws IOException {
        var data = input.readNBytes(expected + 1);
        if (data.length != expected) throw new IOException("Unexpected result size");
        return data;
    }

    private static String line(Reader reader) throws IOException {
        StringBuilder text = new StringBuilder();
        for (int c; (c = reader.read()) != -1; ) {
            if (c == '\n') return text.toString();
            if (text.length() >= 1024 * 1024) throw new IOException("Oversized result line");
            text.append((char) c);
        }
        return text.isEmpty() ? null : text.toString();
    }

    @Override
    public InputStream open(String workspace, String id, boolean csv, long bytes, String sha) {
        try {
            var channel =
                    Files.newByteChannel(
                            path(workspace, id, csv ? ".csv" : ".jsonl"),
                            StandardOpenOption.READ,
                            LinkOption.NOFOLLOW_LINKS);
            try {
                if (channel.size() != bytes) throw new IOException("Unexpected result size");
                var digest = ResultIntegrity.sha256();
                var buffer = java.nio.ByteBuffer.allocate(64 * 1024);
                while (channel.read(buffer) != -1) {
                    buffer.flip();
                    digest.update(buffer);
                    buffer.clear();
                }
                ResultIntegrity.verify(HexFormat.of().parseHex(sha), digest.digest());
                channel.position(0);
                return Channels.newInputStream(channel);
            } catch (IOException | RuntimeException error) {
                channel.close();
                throw error;
            }
        } catch (IOException | IllegalArgumentException error) {
            throw failure();
        }
    }

    @Override
    public InputStream openCsv(String workspace, String id, Artifact artifact) {
        if (artifact.integrityManifestSha256().isEmpty())
            return open(workspace, id, true, artifact.bytes(), artifact.sha256());
        try {
            byte[] hashes;
            try (var manifest =
                    Files.newInputStream(
                            path(workspace, id, ".csv.chunks"), LinkOption.NOFOLLOW_LINKS)) {
                hashes = readExact(manifest, ResultIntegrity.manifestSize(artifact.bytes()));
            }
            ResultIntegrity.verify(
                    HexFormat.of().parseHex(artifact.integrityManifestSha256()),
                    ResultIntegrity.sha256().digest(hashes));
            var channel =
                    Files.newByteChannel(
                            path(workspace, id, ".csv"),
                            StandardOpenOption.READ,
                            LinkOption.NOFOLLOW_LINKS);
            try {
                if (channel.size() != artifact.bytes())
                    throw new IOException("Unexpected result size");
                return ResultIntegrity.verified(
                        Channels.newInputStream(channel), artifact.bytes(), hashes);
            } catch (IOException | RuntimeException error) {
                channel.close();
                throw error;
            }
        } catch (IOException | IllegalArgumentException error) {
            throw failure();
        }
    }

    @Override
    public void delete(String workspace, String id) {
        try {
            Files.deleteIfExists(path(workspace, id, ".csv"));
            Files.deleteIfExists(path(workspace, id, ".jsonl"));
            Files.deleteIfExists(path(workspace, id, ".csv.chunks"));
        } catch (IOException e) {
            throw failure();
        }
    }

    @Override
    public StorageStatus status() {
        try {
            long bytes = 0, count = 0;
            try (var directories = Files.newDirectoryStream(root)) {
                for (Path directory : directories) {
                    if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                            || Files.isSymbolicLink(directory)) continue;
                    try (var files = Files.newDirectoryStream(directory)) {
                        for (Path file : files) {
                            if (Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)
                                    && !Files.isSymbolicLink(file)) {
                                bytes += Files.size(file);
                                if (!file.getFileName().toString().contains(".chunks")) count++;
                            }
                        }
                    }
                }
            }
            return new StorageStatus(true, bytes, Files.getFileStore(root).getUsableSpace(), count);
        } catch (IOException error) {
            return new StorageStatus(false, 0, 0, 0);
        }
    }

    @Override
    public void sweep(Instant before) {
        try (var directories = Files.newDirectoryStream(root)) {
            for (Path directory : directories) {
                if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS)
                        || Files.isSymbolicLink(directory)) continue;
                try (var files = Files.newDirectoryStream(directory)) {
                    for (Path file : files)
                        if (file.getFileName()
                                        .toString()
                                        .matches(
                                                "[0-9a-f-]{36}\\.(?:csv(?:\\.chunks)?|jsonl)(?:\\.[0-9a-f-]{36}\\.part)?")
                                && !Files.isSymbolicLink(file)
                                && Files.getLastModifiedTime(file, LinkOption.NOFOLLOW_LINKS)
                                        .toInstant()
                                        .isBefore(before)) Files.delete(file);
                }
            }
        } catch (IOException e) {
            throw failure();
        }
    }
}
