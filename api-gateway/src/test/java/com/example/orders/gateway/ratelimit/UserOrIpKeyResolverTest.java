package com.example.orders.gateway.ratelimit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.InetSocketAddress;
import org.junit.jupiter.api.Test;
import org.springframework.mock.http.server.reactive.MockServerHttpRequest;

class UserOrIpKeyResolverTest {

    private static final InetSocketAddress PROXY = new InetSocketAddress("10.0.0.5", 41000);

    @Test
    void withoutTrustedProxiesTheSocketPeerCountsAndTheHeaderIsIgnored() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/auth/login")
                .remoteAddress(PROXY)
                .header("X-Forwarded-For", "203.0.113.7")
                .build();

        assertThat(new UserOrIpKeyResolver(0).clientIp(request)).isEqualTo("ip:10.0.0.5");
    }

    @Test
    void oneTrustedProxyTakesTheEntryItAppended() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/auth/login")
                .remoteAddress(PROXY)
                .header("X-Forwarded-For", "203.0.113.7")
                .build();

        assertThat(new UserOrIpKeyResolver(1).clientIp(request)).isEqualTo("ip:203.0.113.7");
    }

    @Test
    void entriesAClientForgedToTheLeftAreIgnored() {
        // The client sent "1.2.3.4"; the load balancer appended the real peer, the storefront
        // nginx appended the load balancer.
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/auth/login")
                .remoteAddress(PROXY)
                .header("X-Forwarded-For", "1.2.3.4, 203.0.113.7, 10.0.0.9")
                .build();

        assertThat(new UserOrIpKeyResolver(2).clientIp(request)).isEqualTo("ip:203.0.113.7");
    }

    @Test
    void repeatedHeadersAreReadAsOneList() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/auth/login")
                .remoteAddress(PROXY)
                .header("X-Forwarded-For", "203.0.113.7")
                .header("X-Forwarded-For", "10.0.0.9")
                .build();

        assertThat(new UserOrIpKeyResolver(2).clientIp(request)).isEqualTo("ip:203.0.113.7");
    }

    @Test
    void aShorterChainThanConfiguredFallsBackToTheSocketPeer() {
        MockServerHttpRequest request = MockServerHttpRequest.get("/api/auth/login")
                .remoteAddress(PROXY)
                .header("X-Forwarded-For", "203.0.113.7")
                .build();

        assertThat(new UserOrIpKeyResolver(2).clientIp(request)).isEqualTo("ip:10.0.0.5");
    }

    @Test
    void negativeHopsAreRejected() {
        assertThatThrownBy(() -> new UserOrIpKeyResolver(-1))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
