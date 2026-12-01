package io.catalogx.lance;

import org.lance.ReadOptions;

import java.net.URI;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

final class LanceObjectStore {
    private static final Pattern BUCKET = Pattern.compile("[a-z0-9][a-z0-9.-]{1,61}[a-z0-9]");
    private static final Pattern SEGMENT = Pattern.compile("[a-zA-Z0-9_-][a-zA-Z0-9_.-]*");
    private final String prefix;
    private final ReadOptions options;

    LanceObjectStore(
            String root,
            String endpoint,
            String region,
            String accessKey,
            String secretKey,
            String sessionToken,
            boolean allowHttp) {
        prefix = location(root) + "/";
        var uri = parse(endpoint);
        if (uri.getHost() == null
                || uri.getUserInfo() != null
                || uri.getQuery() != null
                || uri.getFragment() != null
                || !(uri.getPath().isEmpty() || uri.getPath().equals("/"))
                || !("https".equals(uri.getScheme()) || allowHttp && "http".equals(uri.getScheme()))
                || !region.matches("[a-z0-9-]{1,40}")
                || accessKey.isBlank()
                || secretKey.isBlank())
            throw new IllegalArgumentException("Invalid Lance S3 configuration");
        var settings =
                new HashMap<>(
                        Map.of(
                                "aws_endpoint",
                                uri.toString(),
                                "aws_region",
                                region,
                                "aws_access_key_id",
                                accessKey,
                                "aws_secret_access_key",
                                secretKey,
                                "aws_virtual_hosted_style_request",
                                "false",
                                "allow_http",
                                Boolean.toString(allowHttp),
                                "allow_invalid_certificates",
                                "false",
                                "connect_timeout",
                                "3s",
                                "timeout",
                                "8s"));
        if (!sessionToken.isBlank()) settings.put("aws_session_token", sessionToken);
        options = new ReadOptions.Builder().setStorageOptions(Map.copyOf(settings)).build();
    }

    static LanceObjectStore from(Map<String, String> env) {
        String root = env.getOrDefault("LANCE_WORKER_S3_ROOT", "");
        if (root.isBlank()) return null;
        return new LanceObjectStore(
                root,
                env.getOrDefault("LANCE_WORKER_S3_ENDPOINT", ""),
                env.getOrDefault("LANCE_WORKER_S3_REGION", "us-east-1"),
                env.getOrDefault("LANCE_WORKER_S3_ACCESS_KEY", ""),
                env.getOrDefault("LANCE_WORKER_S3_SECRET_KEY", ""),
                env.getOrDefault("LANCE_WORKER_S3_SESSION_TOKEN", ""),
                "true".equals(env.get("LANCE_WORKER_S3_ALLOW_HTTP")));
    }

    String resolve(String value) {
        String normalized = location(value);
        if (!normalized.startsWith(prefix))
            throw new IllegalArgumentException("Dataset outside the Lance S3 root");
        return normalized;
    }

    ReadOptions options() {
        return options;
    }

    private static String location(String value) {
        var uri = parse(value);
        String bucket = uri.getHost();
        String path = uri.getRawPath();
        if (path != null && path.length() > 1 && path.endsWith("/"))
            path = path.substring(0, path.length() - 1);
        if (!"s3".equals(uri.getScheme())
                || bucket == null
                || !BUCKET.matcher(bucket).matches()
                || !bucket.equals(uri.getRawAuthority())
                || uri.getRawQuery() != null
                || uri.getRawFragment() != null
                || path == null
                || !path.startsWith("/")
                || path.length() > 1025
                || !Arrays.stream(path.substring(1).split("/", -1))
                        .allMatch(part -> SEGMENT.matcher(part).matches()))
            throw new IllegalArgumentException("Invalid Lance S3 location");
        return "s3://" + bucket + path;
    }

    private static URI parse(String value) {
        try {
            return URI.create(value);
        } catch (IllegalArgumentException error) {
            throw new IllegalArgumentException("Invalid Lance S3 URI");
        }
    }
}
