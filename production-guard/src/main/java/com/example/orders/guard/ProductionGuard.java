package com.example.orders.guard;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.env.EnvironmentPostProcessor;
import org.springframework.core.Ordered;
import org.springframework.core.env.ConfigurableEnvironment;

/**
 * Stops a service from starting in production while a local-development default is still in
 * effect. The defaults in each application.yml are chosen so {@code docker compose up} works on a
 * laptop; deployed with one variable forgotten, they would quietly create an admin with a password
 * printed in the repository, accept unencrypted database connections, or mail fake addresses.
 *
 * <p>Switched on with {@code PRODUCTION_MODE=true} ({@code app.production-mode}). Every check only
 * looks at settings the running service actually has, so one rule list serves all six services.
 * All problems are reported together, so one failed start lists everything that is left to fix.
 *
 * <p>{@code PRODUCTION_SINGLE_HOST=true} ({@code app.single-host}) is for the whole stack on one
 * machine (docs/DEPLOY-FREE.md): PostgreSQL, Kafka and Redis then sit on the private Docker network
 * of that machine with no published port, their traffic never leaves it, so transport encryption
 * to them is not required. Every other check stays.
 */
public class ProductionGuard implements EnvironmentPostProcessor, Ordered {

    static final String SWITCH = "app.production-mode";
    static final String SINGLE_HOST = "app.single-host";

    /** Every development-only default value in this repository contains this marker. */
    private static final String DEV_MARKER = "localdevonly";

    /** Runs after the config files are loaded, so placeholders resolve to their final values. */
    @Override
    public int getOrder() {
        return Ordered.LOWEST_PRECEDENCE;
    }

    @Override
    public void postProcessEnvironment(ConfigurableEnvironment env, SpringApplication application) {
        if (!Boolean.parseBoolean(env.getProperty(SWITCH, "false"))) {
            return;
        }
        List<String> problems = check(env);
        if (!problems.isEmpty()) {
            throw new IllegalStateException("PRODUCTION_MODE=true but this service still uses "
                    + "local-development settings (see docs/PRODUCTION.md):\n  - "
                    + String.join("\n  - ", problems));
        }
    }

    static List<String> check(ConfigurableEnvironment env) {
        List<String> problems = new ArrayList<>();
        boolean singleHost = Boolean.parseBoolean(value(env, SINGLE_HOST));

        // ---- every service
        if ("always".equalsIgnoreCase(value(env, "management.endpoint.health.show-details"))) {
            problems.add("MANAGEMENT_HEALTH_SHOW_DETAILS is 'always'; use 'never' or 'when-authorized'");
        }

        // ---- services with a database
        if (env.containsProperty("spring.datasource.url")) {
            if (isDevValue(value(env, "spring.datasource.password"))) {
                problems.add("the database password is the local-development default "
                        + "(<SERVICE>_DB_PASSWORD)");
            }
            String url = value(env, "spring.datasource.url").toLowerCase(Locale.ROOT);
            if (!singleHost && !(url.contains("sslmode=require") || url.contains("sslmode=verify-ca")
                    || url.contains("sslmode=verify-full"))) {
                problems.add("POSTGRES_SSL_MODE must be require, verify-ca or verify-full");
            }
        }

        // ---- services with Kafka
        if (env.containsProperty("spring.kafka.bootstrap-servers")) {
            String protocol = value(env, "spring.kafka.security.protocol").toUpperCase(Locale.ROOT);
            if (!singleHost && !(protocol.equals("SASL_SSL") || protocol.equals("SSL"))) {
                problems.add("KAFKA_SECURITY_PROTOCOL must be SASL_SSL or SSL (is '" + protocol + "')");
            }
        }

        // ---- auth-service
        if (env.containsProperty("auth.admin.password")) {
            String admin = value(env, "auth.admin.password");
            if (isDevValue(admin) || admin.length() < 12) {
                problems.add("AUTH_ADMIN_PASSWORD is the default or shorter than 12 characters");
            }
            if (value(env, "auth.jwt.private-key").isBlank() || value(env, "auth.jwt.public-key").isBlank()) {
                problems.add("AUTH_JWT_PRIVATE_KEY and AUTH_JWT_PUBLIC_KEY must be set; a generated "
                        + "key pair logs everyone out on every restart");
            }
        }

        // ---- api-gateway
        if (env.containsProperty("gateway.cors.allowed-origins")) {
            if (value(env, "gateway.cors.allowed-origins").contains("localhost")) {
                problems.add("GATEWAY_CORS_ORIGINS still allows localhost; set https://<your-domain>");
            }
            if (!singleHost && !"true".equalsIgnoreCase(value(env, "spring.data.redis.ssl.enabled"))) {
                problems.add("REDIS_SSL must be true");
            }
            if (value(env, "spring.data.redis.password").isBlank()) {
                problems.add("REDIS_PASSWORD must be set");
            }
            if (intValue(env, "gateway.rate-limit.trusted-proxy-hops") < 1) {
                problems.add("GATEWAY_TRUSTED_PROXY_HOPS must count the proxies in front of the "
                        + "gateway (load balancer + storefront nginx = 2)");
            }
            if (!"none".equalsIgnoreCase(value(env, "management.endpoint.gateway.access"))) {
                problems.add("MANAGEMENT_GATEWAY_ENDPOINT_ACCESS must be none");
            }
        }

        // ---- payment-service
        if (env.containsProperty("payments.storefront-base-url")) {
            String storefront = value(env, "payments.storefront-base-url");
            if (!storefront.startsWith("https://") || storefront.contains("localhost")) {
                problems.add("STOREFRONT_BASE_URL must be the public https:// address of the site");
            }
            // The simulated provider never talks to Stripe, so it receives no webhooks.
            boolean simulated = "simulated".equalsIgnoreCase(value(env, "payments.provider"));
            if (!simulated && value(env, "payments.webhook-secret").isBlank()) {
                problems.add("STRIPE_WEBHOOK_SECRET must be set");
            }
        }

        // ---- notification-service
        // With e-mail switched off (NOTIFICATION_EMAIL_ENABLED=false) nothing is ever sent.
        if (env.containsProperty("notifications.recipient-mode")
                && !"false".equalsIgnoreCase(value(env, "notifications.email-enabled"))) {
            if (!"account".equalsIgnoreCase(value(env, "notifications.recipient-mode"))) {
                problems.add("NOTIFICATION_RECIPIENT_MODE must be account; 'synthetic' mails "
                        + "made-up addresses, so customers would get nothing");
            }
            String mailHost = value(env, "spring.mail.host").toLowerCase(Locale.ROOT);
            if (mailHost.isBlank() || mailHost.equals("localhost") || mailHost.equals("mailhog")) {
                problems.add("MAIL_HOST must be your SMTP provider (is '" + mailHost + "')");
            }
            if (!"true".equalsIgnoreCase(value(env, "spring.mail.properties.mail.smtp.starttls.required"))) {
                problems.add("MAIL_SMTP_STARTTLS must be true");
            }
        }

        return problems;
    }

    private static boolean isDevValue(String value) {
        String normalized = value.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "").replace("@", "");
        return normalized.isBlank() || normalized.contains(DEV_MARKER);
    }

    private static String value(ConfigurableEnvironment env, String key) {
        String value = env.getProperty(key);
        return value == null ? "" : value.trim();
    }

    private static int intValue(ConfigurableEnvironment env, String key) {
        try {
            return Integer.parseInt(value(env, key));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
