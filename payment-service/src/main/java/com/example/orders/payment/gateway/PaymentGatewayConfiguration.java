package com.example.orders.payment.gateway;

import com.stripe.StripeClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/**
 * Chooses the {@link PaymentGateway} implementation once, at startup.
 *
 * <p>One explicit branch instead of conditional beans: exactly one {@code PaymentGateway} bean
 * always exists, so no code path is ever without a provider port.
 *
 * <ul>
 *   <li>{@code PAYMENT_PROVIDER=simulated} (explicit) → {@link SimulatedPaymentGateway}, the
 *       deterministic local provider the automated tests and the offline demo loop use. Refused in
 *       live mode: a deployment taking real money must never hand out fake successes.</li>
 *   <li>{@code PAYMENT_PROVIDER=stripe} or unset with {@code STRIPE_SECRET_KEY} configured →
 *       {@link StripePaymentGateway}, real Stripe.</li>
 *   <li>anything else → {@link UnavailablePaymentGateway}: payment-service starts, but charging
 *       fails with a clear reason. The simulated provider is deliberately <em>not</em> the
 *       fallback — a deployment that meant to use Stripe must never drift into fake successes.</li>
 * </ul>
 *
 * <p>Safety around keys: the key must match the mode, always.
 *
 * <ul>
 *   <li>Default ({@code PAYMENT_STRIPE_LIVE_MODE} unset or {@code false}): test mode. Only an
 *       {@code sk_test_} key is accepted; a live key is never sent anywhere.</li>
 *   <li>{@code PAYMENT_STRIPE_LIVE_MODE=true}: real money. Only an {@code sk_live_} key is
 *       accepted, so a production deployment cannot silently run against test mode either.</li>
 * </ul>
 *
 * <p>A key that does not match is treated as a misconfiguration the same way a missing one is:
 * charging fails with a clear, logged reason until the right key is configured.
 */
@Configuration
class PaymentGatewayConfiguration {

    private static final Logger log = LoggerFactory.getLogger(PaymentGatewayConfiguration.class);

    static final String TEST_KEY_PREFIX = "sk_test_";
    static final String LIVE_KEY_PREFIX = "sk_live_";

    @Bean
    PaymentGateway paymentGateway(
            @Value("${payments.provider:}") String provider,
            @Value("${payments.secret-key:}") String stripeSecretKey,
            @Value("${payments.live-mode:false}") boolean liveMode,
            @Value("${payments.currency:EUR}") String stripeCurrency,
            @Value("${payments.storefront-base-url:http://localhost:5179}") String storefrontBaseUrl,
            @Value("${payments.decline-above:1000.00}") String declineAbove,
            @Value("${payments.failure-rate:0}") double failureRate) {
        String requested = provider == null ? "" : provider.trim().toLowerCase();
        String key = stripeSecretKey == null ? "" : stripeSecretKey.trim();

        if ("simulated".equals(requested)) {
            if (liveMode) {
                log.error("PAYMENT_PROVIDER=simulated is refused while PAYMENT_STRIPE_LIVE_MODE=true: "
                        + "a live deployment must never return simulated payments");
                return new UnavailablePaymentGateway(
                        "Payment is unavailable: the simulated provider cannot be used in live mode");
            }
            log.info("Payment provider: SIMULATED (no real money moves; every payment response "
                    + "carries simulated: true)");
            return new SimulatedPaymentGateway(new java.math.BigDecimal(declineAbove), failureRate);
        }
        if (!"stripe".equals(requested) && !requested.isEmpty()) {
            log.error("Unknown PAYMENT_PROVIDER '{}': payments are unavailable", requested);
            return new UnavailablePaymentGateway(
                    "Payment is unavailable: unknown payment provider '" + requested + "'");
        }
        if (key.isEmpty()) {
            if ("stripe".equals(requested)) {
                log.error("PAYMENT_PROVIDER=stripe but STRIPE_SECRET_KEY is not configured: "
                        + "charges will fail with a clear reason until the key is set");
                return new UnavailablePaymentGateway(
                        "Payment is unavailable: the payment provider is set to Stripe but "
                                + "STRIPE_SECRET_KEY is not configured");
            }
            return new UnavailablePaymentGateway(
                    "Payment is unavailable: no payment provider is configured "
                            + "(set STRIPE_SECRET_KEY, or PAYMENT_PROVIDER=simulated for the "
                            + "deterministic demo provider)");
        }

        String expectedPrefix = liveMode ? LIVE_KEY_PREFIX : TEST_KEY_PREFIX;
        if (!key.startsWith(expectedPrefix)) {
            String mode = liveMode ? "live mode (PAYMENT_STRIPE_LIVE_MODE=true)" : "test mode";
            log.error("Refusing the configured Stripe key: payments run in {} and the key does not "
                    + "start with {}; the key is not used anywhere", mode, expectedPrefix);
            return new UnavailablePaymentGateway(
                    "Payment is unavailable: payments run in " + mode
                            + " and the configured Stripe key does not start with " + expectedPrefix);
        }

        if (liveMode) {
            log.warn("Payment provider: STRIPE LIVE MODE — real cards are charged, storefront {}",
                    storefrontBaseUrl);
        }
        else {
            log.info("Payment provider: STRIPE (test mode), storefront {}", storefrontBaseUrl);
        }
        return new StripePaymentGateway(new StripeClient(key), stripeCurrency, storefrontBaseUrl);
    }
}
