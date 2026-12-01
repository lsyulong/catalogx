package io.catalogx.infrastructure.persistence;

import com.baomidou.mybatisplus.annotation.DbType;
import com.baomidou.mybatisplus.core.MybatisConfiguration;
import com.baomidou.mybatisplus.extension.plugins.MybatisPlusInterceptor;
import com.baomidou.mybatisplus.extension.plugins.inner.PaginationInnerInterceptor;
import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;

import org.apache.ibatis.solon.annotation.Db;
import org.flywaydb.core.Flyway;
import org.noear.solon.Solon;
import org.noear.solon.annotation.Bean;
import org.noear.solon.annotation.Configuration;
import org.noear.solon.annotation.Destroy;

import javax.sql.DataSource;

@Configuration
public class DatabaseConfiguration {
    private HikariDataSource pool;

    @Bean(value = "catalogx", typed = true)
    public DataSource dataSource() {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(Solon.cfg().get("catalogx.database.url"));
        config.setUsername(Solon.cfg().get("catalogx.database.username"));
        config.setPassword(Solon.cfg().get("catalogx.database.password"));
        config.setMaximumPoolSize(Solon.cfg().getInt("catalogx.database.maxPoolSize", 8));
        config.setMinimumIdle(1);
        config.setConnectionTimeout(5000);
        config.setPoolName("catalogx-business");
        pool = new HikariDataSource(config);
        try {
            Flyway.configure()
                    .dataSource(pool)
                    .locations("classpath:db/migration")
                    .cleanDisabled(true)
                    .validateMigrationNaming(true)
                    .load()
                    .migrate();
            return pool;
        } catch (RuntimeException error) {
            pool.close();
            throw error;
        }
    }

    @Bean
    public void configureMybatis(@Db("catalogx") MybatisConfiguration configuration) {
        MybatisPlusInterceptor interceptor = new MybatisPlusInterceptor();
        PaginationInnerInterceptor pagination = new PaginationInnerInterceptor(DbType.POSTGRE_SQL);
        pagination.setMaxLimit(100L);
        interceptor.addInnerInterceptor(pagination);
        configuration.addInterceptor(interceptor);
    }

    public boolean ready() {
        if (pool == null || pool.isClosed()) return false;
        try (var connection = pool.getConnection()) {
            return connection.isValid(2);
        } catch (java.sql.SQLException error) {
            return false;
        }
    }

    public boolean closed() {
        return pool == null || pool.isClosed();
    }

    @Destroy
    public void close() {
        if (pool != null) pool.close();
    }
}
