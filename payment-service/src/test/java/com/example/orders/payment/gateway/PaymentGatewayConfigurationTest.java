package com.example.orders.payment.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * Which gateway each combination of provider, key and mode produces. Built directly (no Spring,
 * no network): constructing a {@link StripePaymentGateway} does not contact Stripe.
 */
class PaymentGatewayConfigurationTest {

    private static final String TEST_KEY = "sk_test_123";
    private static final String LIVE_KEY = "sk_live_123";

    private final PaymentGatewayConfiguration configuration = new PaymentGatewayConfiguration();

    private PaymentGateway gateway(String provider, String key, boolean liveMode) {
        return configuration.paymentGateway(provider, key, liveMode, "EUR",
                "https://shop.example", "1000.00", 0);
    }

    @Test
    void testModeAcceptsATestKey() {
        assertThat(gateway("", TEST_KEY, false)).isInstanceOf(StripePaymentGateway.class);
        assertThat(gateway("stripe", TEST_KEY, false)).isInstanceOf(StripePaymentGateway.class);
    }

    @Test
    void testModeRefusesALiveKey() {
        assertThat(gateway("", LIVE_KEY, false)).isInstanceOf(UnavailablePaymentGateway.class);
        assertThat(gateway("stripe", LIVE_KEY, false)).isInstanceOf(UnavailablePaymentGateway.class);
    }

    @Test
    void liveModeAcceptsOnlyALiveKey() {
        assertThat(gateway("stripe", LIVE_KEY, true)).isInstanceOf(StripePaymentGateway.class);
        assertThat(gateway("", LIVE_KEY, true)).isInstanceOf(StripePaymentGateway.class);
        assertThat(gateway("stripe", TEST_KEY, true)).isInstanceOf(UnavailablePaymentGateway.class);
    }

    @Test
    void liveModeRefusesTheSimulatedProvider() {
        assertThat(gateway("simulated", "", true)).isInstanceOf(UnavailablePaymentGateway.class);
        assertThat(gateway("simulated", "", false)).isInstanceOf(SimulatedPaymentGateway.class);
    }

    @Test
    void aMissingKeyOrUnknownProviderIsUnavailableNeverAFakeSuccess() {
        assertThat(gateway("", "", false)).isInstanceOf(UnavailablePaymentGateway.class);
        assertThat(gateway("stripe", "", true)).isInstanceOf(UnavailablePaymentGateway.class);
        assertThat(gateway("strpe", TEST_KEY, false)).isInstanceOf(UnavailablePaymentGateway.class);
    }
}
