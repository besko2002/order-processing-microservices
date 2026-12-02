package com.example.orders.inventory;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.ApplicationContext;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * Smoke test that the full application context starts.
 *
 * <p>The containers are started once per JVM and never stopped by JUnit, exactly like the
 * integration tests in this module. Spring caches this test's context until the JVM exits; with
 * JUnit-managed {@code @Container} fields the database disappeared while that cached context's
 * outbox poller kept running, and the shutdown hook then blocked on a 30 s connection timeout.
 * Testcontainers' Ryuk reaper removes the containers after the JVM exits.
 */
@SpringBootTest
class InventoryServiceApplicationTests {

    @SuppressWarnings("resource") // closed by the Testcontainers JUnit extension / Ryuk
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

    @SuppressWarnings("resource") // closed by the Testcontainers JUnit extension / Ryuk
    @ServiceConnection
    static final KafkaContainer KAFKA =
            new KafkaContainer(DockerImageName.parse("apache/kafka:4.0.2"));

    static {
        POSTGRES.start();
        KAFKA.start();
    }

    @Autowired
    private ApplicationContext context;

    @Test
    void contextLoads() {
        assertThat(context).isNotNull();
        assertThat(context.getBean(InventoryServiceApplication.class)).isNotNull();
    }
}
