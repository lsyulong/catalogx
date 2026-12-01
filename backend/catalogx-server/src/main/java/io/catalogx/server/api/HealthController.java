package io.catalogx.server.api;

import io.catalogx.infrastructure.persistence.DatabaseConfiguration;

import org.noear.solon.annotation.Controller;
import org.noear.solon.annotation.Get;
import org.noear.solon.annotation.Inject;
import org.noear.solon.annotation.Mapping;
import org.noear.solon.core.handle.Context;

import java.util.Map;

@Controller
@Mapping("/health")
public class HealthController {
    @Inject private DatabaseConfiguration database;

    @Get
    @Mapping("/live")
    public Object live() {
        return Map.of("status", "UP");
    }

    @Get
    @Mapping("/ready")
    public Object ready(Context context) {
        boolean ready = database.ready();
        context.status(ready ? 200 : 503);
        return Map.of("status", ready ? "UP" : "DOWN");
    }
}
