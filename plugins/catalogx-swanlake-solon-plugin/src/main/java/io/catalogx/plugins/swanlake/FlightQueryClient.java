package io.catalogx.plugins.swanlake;

import io.catalogx.spi.ProviderException;
import io.catalogx.spi.QueryCancellation;
import io.catalogx.spi.QueryProvider;
import io.grpc.Context;

import org.apache.arrow.flight.FlightClient;
import org.apache.arrow.flight.Location;
import org.apache.arrow.flight.sql.FlightSqlClient;
import org.apache.arrow.memory.RootAllocator;
import org.apache.arrow.vector.DateDayVector;
import org.apache.arrow.vector.DateMilliVector;
import org.apache.arrow.vector.FieldVector;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Bounded Flight sessions scoped to a platform actor and workspace; vendor types stay inside the
 * adapter.
 */
final class FlightQueryClient implements AutoCloseable {
    private boolean closed;
    private final Location location;
    private final org.apache.arrow.flight.CallOption[] options;
    private final Map<String, Session> sessions = new HashMap<>();
    private final ScheduledExecutorService deadlines =
            Executors.newSingleThreadScheduledExecutor(
                    r -> {
                        Thread thread = new Thread(r, "catalogx-flight-deadline");
                        thread.setDaemon(true);
                        return thread;
                    });

    FlightQueryClient(String endpoint) {
        this(endpoint, "");
    }

    FlightQueryClient(String endpoint, String authorization) {
        var headers = new org.apache.arrow.flight.FlightCallHeaders();
        if (authorization != null && !authorization.isEmpty())
            headers.insert("authorization", authorization);
        options =
                new org.apache.arrow.flight.CallOption[] {
                    new org.apache.arrow.flight.HeaderCallOption(headers)
                };
        URI uri = URI.create(endpoint);
        if (uri.getHost() == null
                || uri.getPort() < 1
                || uri.getUserInfo() != null
                || !List.of("grpc", "grpc+tcp", "grpc+tls").contains(uri.getScheme())
                || (uri.getPath() != null && !uri.getPath().isEmpty()))
            throw new IllegalArgumentException(
                    "Flight endpoint must be grpc://host:port or grpc+tls://host:port");
        location =
                uri.getScheme().equals("grpc+tls")
                        ? Location.forGrpcTls(uri.getHost(), uri.getPort())
                        : Location.forGrpcInsecure(uri.getHost(), uri.getPort());
    }

    QueryProvider.QueryResult execute(
            String sql, int maxRows, Duration timeout, QueryCancellation cancellation) {
        return execute("unscoped", sql, maxRows, timeout, cancellation);
    }

    QueryProvider.QueryResult execute(
            String scope,
            String sql,
            int maxRows,
            Duration timeout,
            QueryCancellation cancellation) {
        Session session = session(scope);
        if (!session.lock.tryLock()) throw new ProviderException("此工作空间会话仍有查询正在执行");
        try (var context =
                Context.current()
                        .withDeadlineAfter(timeout.toMillis(), TimeUnit.MILLISECONDS, deadlines)) {
            session.cancellation = cancellation;
            if (session.closing) throw new ProviderException("查询客户端已关闭");
            cancellation.attach(() -> context.cancel(new CancellationException("Query cancelled")));
            return context.call(() -> read(session.client, sql, maxRows));
        } catch (Exception error) {
            if (error instanceof ProviderException failure) throw failure;
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new ProviderException(
                    cancellation.cancelled() ? "查询已取消" : "查询未完成，请检查 SQL、服务连接或查询时限");
        } finally {
            cancellation.attach(() -> {});
            session.cancellation = null;
            try {
                if (session.closing) session.close();
            } finally {
                session.lock.unlock();
            }
        }
    }

    private synchronized Session session(String scope) {
        if (scope == null || scope.isBlank() || scope.length() > 200)
            throw new ProviderException("无效查询会话范围");
        if (closed) throw new ProviderException("查询客户端已关闭");
        Session existing = sessions.get(scope);
        if (existing != null) return existing;
        if (sessions.size() >= 8) throw new ProviderException("查询会话已达 8 个范围上限，请先在 SQL 工作室释放空闲会话");
        Session created = new Session(location);
        sessions.put(scope, created);
        return created;
    }

    private QueryProvider.QueryResult read(FlightSqlClient client, String sql, int maxRows)
            throws Exception {
        var info = client.execute(sql, options);
        var columns =
                info
                        .getSchemaOptional()
                        .orElseThrow(() -> new ProviderException("查询服务未返回结果结构"))
                        .getFields()
                        .stream()
                        .map(f -> new QueryProvider.Column(f.getName(), f.getType().toString()))
                        .toList();
        if (columns.size() > 100) throw new ProviderException("查询列数超过 100 列上限");
        List<List<String>> rows = new ArrayList<>();
        // Conservative UTF-8 JSON upper bound, including escaping and column metadata.
        long bytes = 512;
        for (var column : columns) {
            if (column.name().length() > 256 || column.type().length() > 256)
                throw new ProviderException("查询列描述超过当前预览上限");
            bytes += 6L * (column.name().length() + column.type().length()) + 64;
        }
        for (var endpoint : info.getEndpoints()) {
            // Never follow server-supplied locations to another host.
            try (var stream = client.getStream(endpoint.getTicket(), options)) {
                while (stream.next()) {
                    var root = stream.getRoot();
                    for (int index = 0; index < root.getRowCount(); index++) {
                        if (rows.size() >= maxRows) {
                            stream.cancel("Preview row limit reached", null);
                            return new QueryProvider.QueryResult(columns, rows, true);
                        }
                        List<String> row = new ArrayList<>();
                        bytes += 2;
                        for (var vector : root.getFieldVectors()) {
                            String cell = cell(vector, index);
                            bytes += cell == null ? 5 : 6L * cell.length() + 3;
                            if (bytes > 1024 * 1024) {
                                stream.cancel("Preview byte limit reached", null);
                                return new QueryProvider.QueryResult(columns, rows, true);
                            }
                            row.add(cell);
                        }
                        rows.add(row);
                    }
                }
            }
        }
        return new QueryProvider.QueryResult(columns, rows, false);
    }

    QueryProvider.StreamSummary stream(
            String scope,
            QueryProvider.StreamRequest request,
            QueryCancellation cancellation,
            QueryProvider.BatchConsumer consumer) {
        if (request.maxRows() < 1
                || request.maxRows() > 10_000_000
                || request.maxBytes() < 1024
                || request.maxBytes() > 1024L * 1024 * 1024
                || request.batchRows() < 1
                || request.batchRows() > 500
                || request.timeout().isNegative()
                || request.timeout().isZero()
                || request.timeout().compareTo(Duration.ofMinutes(10)) > 0)
            throw new ProviderException("流式预算无效");
        Session session = session(scope);
        if (!session.lock.tryLock()) throw new ProviderException("会话使用中");
        try (var context =
                Context.current()
                        .withDeadlineAfter(
                                request.timeout().toMillis(), TimeUnit.MILLISECONDS, deadlines)) {
            session.cancellation = cancellation;
            if (session.closing) throw new ProviderException("查询客户端已关闭");
            cancellation.attach(() -> context.cancel(new CancellationException("Cancelled")));
            return context.call(
                    () -> {
                        for (String statement : request.initialization()) {
                            if (cancellation.cancelled()) throw new ProviderException("已取消");
                            session.client.executeUpdate(statement, options);
                        }
                        return streamRead(session.client, request, cancellation, consumer);
                    });
        } catch (Exception error) {
            if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            throw new ProviderException(
                    cancellation.cancelled() ? "客户端请求已取消" : "流式执行未完成，请检查连接、初始化配置及预算");
        } finally {
            cancellation.attach(() -> {});
            session.cancellation = null;
            try {
                if (session.closing) session.close();
            } finally {
                session.lock.unlock();
            }
        }
    }

    private QueryProvider.StreamSummary streamRead(
            FlightSqlClient client,
            QueryProvider.StreamRequest request,
            QueryCancellation cancellation,
            QueryProvider.BatchConsumer consumer)
            throws Exception {
        var info = client.execute(request.sql(), options);
        var fields =
                info.getSchemaOptional()
                        .orElseThrow(() -> new ProviderException("缺少结果结构"))
                        .getFields();
        if (fields.size() > 100) throw new ProviderException("结果超过 100 列");
        var columns =
                fields.stream()
                        .map(f -> new QueryProvider.Column(f.getName(), f.getType().toString()))
                        .toList();
        long bytes = 512;
        for (var c : columns) {
            if (c.name().length() > 256 || c.type().length() > 256)
                throw new ProviderException("列描述过大");
            bytes += 6L * (c.name().length() + c.type().length()) + 64;
        }
        if (bytes > request.maxBytes()) throw new ProviderException("结果结构超过预算");
        consumer.columns(columns);
        long count = 0;
        List<List<String>> batch = new ArrayList<>();
        long batchBytes = 0;
        for (var endpoint : info.getEndpoints()) {
            try (var stream = client.getStream(endpoint.getTicket(), options)) {
                while (stream.next()) {
                    var root = stream.getRoot();
                    if (root.getFieldVectors().size() != columns.size())
                        throw new ProviderException("结果批次结构发生变化");
                    for (int index = 0; index < root.getRowCount(); index++) {
                        if (cancellation.cancelled()) throw new ProviderException("已取消");
                        if (count >= request.maxRows()) {
                            if (!batch.isEmpty()) consumer.rows(batch);
                            stream.cancel("Row budget", null);
                            return new QueryProvider.StreamSummary(count, bytes, true);
                        }
                        List<String> row = new ArrayList<>();
                        long rowBytes = 2;
                        for (var vector : root.getFieldVectors()) {
                            String cell = cell(vector, index);
                            rowBytes += cell == null ? 5 : 6L * cell.length() + 3;
                            if (rowBytes > 256 * 1024)
                                throw new ProviderException("单行结果超过 256 KiB 预算");
                            row.add(cell);
                        }
                        if (bytes + rowBytes > request.maxBytes()) {
                            if (!batch.isEmpty()) consumer.rows(batch);
                            stream.cancel("Byte budget", null);
                            return new QueryProvider.StreamSummary(count, bytes, true);
                        }
                        if (!batch.isEmpty()
                                && (batch.size() >= request.batchRows()
                                        || batchBytes + rowBytes > 256 * 1024)) {
                            consumer.rows(batch);
                            batch = new ArrayList<>();
                            batchBytes = 0;
                        }
                        batch.add(java.util.Collections.unmodifiableList(row));
                        batchBytes += rowBytes;
                        bytes += rowBytes;
                        count++;
                    }
                }
            }
        }
        if (!batch.isEmpty()) consumer.rows(batch);
        return new QueryProvider.StreamSummary(count, bytes, false);
    }

    private static String cell(FieldVector vector, int index) {
        Object value = vector.getObject(index);
        if (value == null) return null;
        if (vector instanceof DateDayVector dates)
            return LocalDate.ofEpochDay(dates.get(index)).toString();
        if (vector instanceof DateMilliVector dates)
            return Instant.ofEpochMilli(dates.get(index))
                    .atOffset(ZoneOffset.UTC)
                    .toLocalDate()
                    .toString();
        return value instanceof byte[] data
                ? Base64.getEncoder().encodeToString(data)
                : value.toString();
    }

    @Override
    public synchronized void close() {
        if (closed) return;
        closed = true;
        for (var session : sessions.values()) {
            session.closing = true;
            var cancellation = session.cancellation;
            if (cancellation != null) cancellation.cancel();
            if (session.lock.tryLock())
                try {
                    session.close();
                } finally {
                    session.lock.unlock();
                }
        }
        sessions.clear();
        deadlines.shutdownNow();
    }

    synchronized QueryProvider.SessionStatus status(String scope) {
        Session session = sessions.get(scope);
        return new QueryProvider.SessionStatus(
                session != null, session != null && session.lock.isLocked(), sessions.size(), 8);
    }

    synchronized void closeScope(String scope) {
        Session session = sessions.get(scope);
        if (session == null) return;
        if (!session.lock.tryLock()) throw new ProviderException("当前会话仍有查询，不能释放");
        try {
            session.close();
            sessions.remove(scope);
        } finally {
            session.lock.unlock();
        }
    }

    private static final class Session {
        final RootAllocator allocator = new RootAllocator(64L * 1024 * 1024);
        final FlightSqlClient client;
        final ReentrantLock lock = new ReentrantLock();
        volatile boolean closing;
        volatile QueryCancellation cancellation;
        boolean closed;

        Session(Location location) {
            try {
                client =
                        new FlightSqlClient(
                                FlightClient.builder(allocator, location)
                                        .maxInboundMessageSize(16 * 1024 * 1024)
                                        .build());
            } catch (RuntimeException error) {
                allocator.close();
                throw error;
            }
        }

        void close() {
            if (closed) return;
            closed = true;
            try {
                client.close();
            } catch (Exception error) {
                if (error instanceof InterruptedException) Thread.currentThread().interrupt();
            } finally {
                allocator.close();
            }
        }
    }
}
