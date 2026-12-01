package io.catalogx.server;

import io.catalogx.core.identity.AccountService;

import org.noear.solon.Solon;
import org.noear.solon.SolonApp;
import org.noear.solon.annotation.Import;
import org.noear.solon.annotation.SolonMain;

@SolonMain
@Import(scanPackages = "io.catalogx.infrastructure")
public class CatalogxApplication {
    public static void main(String[] args) {
        start(args);
    }

    public static SolonApp start(String[] args) {
        return Solon.start(
                CatalogxApplication.class,
                args,
                app -> {
                    app.onEvent(
                            org.noear.solon.core.event.AppInitEndEvent.class,
                            event ->
                                    new io.catalogx.server.operations.ProductionChecks()
                                            .validate(event.app().cfg()));
                    app.context()
                            .lifecycle(
                                    -1,
                                    () -> {
                                        app.context()
                                                .getBean(AccountService.class)
                                                .bootstrap(
                                                        app.cfg()
                                                                .get("catalogx.bootstrap.username"),
                                                        app.cfg()
                                                                .get(
                                                                        "catalogx.bootstrap.password"));
                                    });
                });
    }
}
