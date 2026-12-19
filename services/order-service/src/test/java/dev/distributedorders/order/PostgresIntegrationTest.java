package dev.distributedorders.order;

import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;

abstract class PostgresIntegrationTest {
    private static final String EXTERNAL_URL = System.getenv("TEST_DATABASE_URL");

    @DynamicPropertySource
    static void databaseProperties(DynamicPropertyRegistry properties) {
        if (EXTERNAL_URL != null && !EXTERNAL_URL.isBlank()) {
            properties.add("spring.datasource.url", () -> EXTERNAL_URL);
            properties.add("spring.datasource.username", () -> System.getenv().getOrDefault("TEST_DATABASE_USER", "orders"));
            properties.add("spring.datasource.password", () -> System.getenv().getOrDefault("TEST_DATABASE_PASSWORD", "orders-local"));
        } else {
            var postgres = ContainerHolder.INSTANCE;
            properties.add("spring.datasource.url", postgres::getJdbcUrl);
            properties.add("spring.datasource.username", postgres::getUsername);
            properties.add("spring.datasource.password", postgres::getPassword);
        }
    }

    private static class ContainerHolder {
        static final PostgreSQLContainer INSTANCE = start();

        private static PostgreSQLContainer start() {
            var container = new PostgreSQLContainer("postgres:17.6");
            container.start();
            return container;
        }
    }
}
