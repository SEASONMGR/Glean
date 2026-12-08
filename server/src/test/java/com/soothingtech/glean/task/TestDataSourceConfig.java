package com.soothingtech.glean.task;

import com.zaxxer.hikari.HikariDataSource;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.context.annotation.Profile;

import javax.sql.DataSource;

/**
 * 让集成测试连真实 PostgreSQL，但不依赖 Docker 映射到 5432 的固定端口。
 *
 * <p>数据源地址按以下顺序解析：
 * <ol>
 *   <li>{@code -Dglean.test.datasource.url=...}（显式指定）</li>
 *   <li>环境变量 {@code GLEAN_TEST_DB_URL}</li>
 *   <li>{@code GLEAN_TEST_DB_PORTS=5433,5434} 追加候选端口</li>
 *   <li>自动发现：127.0.0.1 上已连通的 5432，以及当前 Windows 用户各次 Docker Desktop /
 *       Docker Engine 会话使用的桌面端口（4xxxx–6xxxx），用 {@code glean / glean_dev_pwd}
 *       登录探测。找到的第一个库会被沿用。</li>
 *   <li>都找不到时退回 JDBC 直连 localhost:5432/glean_task_test（按约定应先用 docker 建库）。</li>
 * </ol>
 * 库名固定为 {@code glean_task_test} 或 {@code postgres}，不碰开发库 {@code glean}。
 */
@Configuration
@Profile("test")
public class TestDataSourceConfig {

    static final String TARGET_DATABASE = "glean_task_test";
    private static final String FALLBACK_URL = "jdbc:postgresql://localhost:5432/" + TARGET_DATABASE;
    private static final String USER = "glean";
    private static final String PASSWORD = "glean_dev_pwd";

    private static volatile String resolvedUrl;

    @Bean
    @Primary
    public DataSource dataSource() {
        HikariDataSource ds = new HikariDataSource();
        ds.setDriverClassName("org.postgresql.Driver");
        ds.setJdbcUrl(resolveUrl());
        ds.setUsername(USER);
        ds.setPassword(PASSWORD);
        ds.setPoolName("glean-task-test-pool");
        return ds;
    }

    /** 解析一次并缓存：同一 JVM 内多个测试上下文共用同一个库 */
    public static synchronized String resolveUrl() {
        if (resolvedUrl != null) {
            return resolvedUrl;
        }
        String explicit = System.getProperty("glean.test.datasource.url");
        if (explicit == null || explicit.isBlank()) {
            explicit = System.getenv("GLEAN_TEST_DB_URL");
        }
        if (explicit != null && !explicit.isBlank()) {
            resolvedUrl = explicit.trim();
            return resolvedUrl;
        }
        resolvedUrl = discover();
        return resolvedUrl;
    }

    private static String discover() {
        String reachable = findPostgres();
        if (reachable == null) {
            return FALLBACK_URL;
        }
        if (databaseExists(reachable, TARGET_DATABASE)) {
            return "jdbc:postgresql://127.0.0.1:" + reachable + "/" + TARGET_DATABASE;
        }
        return "jdbc:postgresql://127.0.0.1:" + reachable + "/postgres";
    }

    /** 返回第一个能登录的端口号 */
    static String findPostgres() {
        Integer mapped = DockerPortDiscovery.findPostgresPort();
        if (mapped != null && canConnect(mapped)) {
            return mapped.toString();
        }
        if (canConnect(5432)) {
            return "5432";
        }
        return null;
    }

    /** 测试前置条件：本机能连上任何一个候选 PostgreSQL */
    public static boolean isAvailable() {
        return findPostgres() != null;
    }

    static boolean canConnect(int port) {
        HikariDataSource ds = new HikariDataSource();
        try {
            ds.setDriverClassName("org.postgresql.Driver");
            ds.setJdbcUrl("jdbc:postgresql://127.0.0.1:" + port + "/postgres?connectTimeout=2&socketTimeout=2");
            ds.setUsername(USER);
            ds.setPassword(PASSWORD);
            ds.setMaximumPoolSize(1);
            ds.setConnectionTimeout(2500);
            ds.setInitializationFailTimeout(2500);
            try (var conn = ds.getConnection(); var st = conn.createStatement()) {
                st.execute("select 1");
            }
            return true;
        } catch (Exception e) {
            return false;
        } finally {
            ds.close();
        }
    }

    static boolean databaseExists(String port, String database) {
        HikariDataSource ds = new HikariDataSource();
        try {
            ds.setDriverClassName("org.postgresql.Driver");
            ds.setJdbcUrl("jdbc:postgresql://127.0.0.1:" + port + "/postgres?connectTimeout=2&socketTimeout=2");
            ds.setUsername(USER);
            ds.setPassword(PASSWORD);
            ds.setMaximumPoolSize(1);
            ds.setConnectionTimeout(2500);
            ds.setInitializationFailTimeout(2500);
            try (var conn = ds.getConnection();
                 var ps = conn.prepareStatement("select 1 from pg_database where datname = ?")) {
                ps.setString(1, database);
                try (var rs = ps.executeQuery()) {
                    return rs.next();
                }
            }
        } catch (Exception e) {
            return false;
        } finally {
            ds.close();
        }
    }

}
