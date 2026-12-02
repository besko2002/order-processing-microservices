package com.example.orders.guard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.StandardEnvironment;

class ProductionGuardTest {

    private final ProductionGuard guard = new ProductionGuard();

    @Test
    void doesNothingOutsideProductionMode() {
        StandardEnvironment env = env(Map.of(
                "spring.datasource.url", "jdbc:postgresql://localhost/auth_db?sslmode=prefer",
                "spring.datasource.password", "auth_local_dev_only"));

        assertThatCode(() -> guard.postProcessEnvironment(env, null)).doesNotThrowAnyException();
    }

    @Test
    void refusesAuthServiceWithDevelopmentDefaults() {
        Map<String, Object> props = new HashMap<>(Map.of(
                ProductionGuard.SWITCH, "true",
                "management.endpoint.health.show-details", "always",
                "spring.datasource.url", "jdbc:postgresql://db/auth_db?sslmode=prefer",
                "spring.datasource.password", "auth_local_dev_only",
                "auth.admin.password", "Admin@LocalDevOnly",
                "auth.jwt.private-key", "",
                "auth.jwt.public-key", ""));

        assertThatThrownBy(() -> guard.postProcessEnvironment(env(props), null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("MANAGEMENT_HEALTH_SHOW_DETAILS")
                .hasMessageContaining("<SERVICE>_DB_PASSWORD")
                .hasMessageContaining("POSTGRES_SSL_MODE")
                .hasMessageContaining("AUTH_ADMIN_PASSWORD")
                .hasMessageContaining("AUTH_JWT_PRIVATE_KEY");
    }

    @Test
    void acceptsAuthServiceConfiguredForProduction() {
        StandardEnvironment env = env(Map.of(
                ProductionGuard.SWITCH, "true",
                "management.endpoint.health.show-details", "never",
                "spring.datasource.url", "jdbc:postgresql://db/auth_db?sslmode=require",
                "spring.datasource.password", "7f3c1a9e0b2d4c6e8f1a3b5c7d9e0f12",
                "auth.admin.password", "a-long-random-admin-password",
                "auth.jwt.private-key", "-----BEGIN PRIVATE KEY-----...",
                "auth.jwt.public-key", "-----BEGIN PUBLIC KEY-----..."));

        assertThat(ProductionGuard.check(env)).isEmpty();
    }

    @Test
    void refusesGatewayWithDevelopmentDefaults() {
        StandardEnvironment env = env(Map.of(
                ProductionGuard.SWITCH, "true",
                "gateway.cors.allowed-origins", "http://localhost:5179",
                "spring.data.redis.ssl.enabled", "false",
                "spring.data.redis.password", "",
                "gateway.rate-limit.trusted-proxy-hops", "0",
                "management.endpoint.gateway.access", "unrestricted"));

        assertThat(ProductionGuard.check(env)).hasSize(5);
    }

    @Test
    void refusesPlaintextKafkaAndSyntheticMail() {
        StandardEnvironment env = env(Map.of(
                ProductionGuard.SWITCH, "true",
                "spring.kafka.bootstrap-servers", "kafka:9092",
                "spring.kafka.security.protocol", "PLAINTEXT",
                "notifications.recipient-mode", "synthetic",
                "spring.mail.host", "localhost",
                "spring.mail.properties.mail.smtp.starttls.required", "false"));

        assertThat(ProductionGuard.check(env))
                .anyMatch(p -> p.contains("KAFKA_SECURITY_PROTOCOL"))
                .anyMatch(p -> p.contains("NOTIFICATION_RECIPIENT_MODE"))
                .anyMatch(p -> p.contains("MAIL_HOST"))
                .anyMatch(p -> p.contains("MAIL_SMTP_STARTTLS"));
    }

    @Test
    void refusesPaymentServiceWithoutPublicStorefrontOrWebhookSecret() {
        StandardEnvironment env = env(Map.of(
                ProductionGuard.SWITCH, "true",
                "payments.storefront-base-url", "http://localhost:5179",
                "payments.webhook-secret", ""));

        assertThat(ProductionGuard.check(env))
                .anyMatch(p -> p.contains("STOREFRONT_BASE_URL"))
                .anyMatch(p -> p.contains("STRIPE_WEBHOOK_SECRET"));
    }

    @Test
    void singleHostSkipsOnlyTransportEncryptionToPrivateDataStores() {
        StandardEnvironment env = env(Map.of(
                ProductionGuard.SWITCH, "true",
                ProductionGuard.SINGLE_HOST, "true",
                "spring.datasource.url", "jdbc:postgresql://postgres:5432/order_db?sslmode=prefer",
                "spring.datasource.password", "order_local_dev_only",
                "spring.kafka.bootstrap-servers", "kafka:9092",
                "spring.kafka.security.protocol", "PLAINTEXT"));

        assertThat(ProductionGuard.check(env))
                .containsExactly("the database password is the local-development default "
                        + "(<SERVICE>_DB_PASSWORD)");
    }

    @Test
    void singleHostGatewayStillNeedsARedisPassword() {
        StandardEnvironment env = env(Map.of(
                ProductionGuard.SWITCH, "true",
                ProductionGuard.SINGLE_HOST, "true",
                "gateway.cors.allowed-origins", "https://shop.duckdns.org",
                "spring.data.redis.ssl.enabled", "false",
                "spring.data.redis.password", "",
                "gateway.rate-limit.trusted-proxy-hops", "2",
                "management.endpoint.gateway.access", "none"));

        assertThat(ProductionGuard.check(env)).containsExactly("REDIS_PASSWORD must be set");
    }

    @Test
    void simulatedPaymentsNeedNoWebhookSecretAndDisabledMailNeedsNoSmtp() {
        StandardEnvironment env = env(Map.of(
                ProductionGuard.SWITCH, "true",
                "payments.provider", "simulated",
                "payments.storefront-base-url", "https://shop.duckdns.org",
                "payments.webhook-secret", "",
                "notifications.recipient-mode", "synthetic",
                "notifications.email-enabled", "false",
                "spring.mail.host", "mailhog"));

        assertThat(ProductionGuard.check(env)).isEmpty();
    }

    private static StandardEnvironment env(Map<String, Object> props) {
        StandardEnvironment env = new StandardEnvironment();
        env.getPropertySources().addFirst(new MapPropertySource("test", new HashMap<>(props)));
        return env;
    }
}
