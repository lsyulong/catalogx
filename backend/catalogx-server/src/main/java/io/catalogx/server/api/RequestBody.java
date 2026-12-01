package io.catalogx.server.api;

import com.fasterxml.jackson.databind.ObjectMapper;

import io.catalogx.core.DomainException;

import org.noear.solon.core.handle.Context;

import java.io.IOException;

final class RequestBody {
    private static final ObjectMapper JSON =
            new ObjectMapper(
                            com.fasterxml.jackson.core.JsonFactory.builder()
                                    .streamReadConstraints(
                                            com.fasterxml.jackson.core.StreamReadConstraints
                                                    .builder()
                                                    .maxNestingDepth(64)
                                                    .maxStringLength(32768)
                                                    .maxNumberLength(128)
                                                    .build())
                                    .enable(
                                            com.fasterxml.jackson.core.StreamReadFeature
                                                    .STRICT_DUPLICATE_DETECTION)
                                    .build())
                    .enable(
                            com.fasterxml.jackson.databind.DeserializationFeature
                                    .FAIL_ON_TRAILING_TOKENS)
                    .disable(
                            com.fasterxml.jackson.databind.DeserializationFeature
                                    .ACCEPT_FLOAT_AS_INT);

    private RequestBody() {}

    static <T> T read(Context context, Class<T> type) {
        if (context.contentType() == null || !context.contentType().startsWith("application/json"))
            throw DomainException.invalid("请求需使用 application/json");
        try {
            String body = context.body();
            if (body == null || body.length() > 32768) throw DomainException.invalid("请求内容过大或为空");
            T value = JSON.readValue(body, type);
            if (value == null) throw DomainException.invalid("请求内容不能为空");
            return value;
        } catch (IOException error) {
            throw DomainException.invalid("请求 JSON 格式或字段无效");
        }
    }
}
