package com.example.orders.gateway.ratelimit;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;
import org.springframework.cloud.gateway.filter.ratelimit.KeyResolver;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.security.core.context.ReactiveSecurityContextHolder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.web.server.ServerWebExchange;
import reactor.core.publisher.Mono;

/**
 * Buckets authenticated traffic per user ({@code sub}) and anonymous traffic per client IP, so
 * one noisy login page cannot spend the quota of a signed-in user behind the same NAT.
 *
 * <p>Which IP counts depends on {@code trustedProxyHops}, the number of proxies <em>you</em> run
 * in front of the gateway (load balancer, storefront nginx, ...):
 *
 * <ul>
 *   <li>{@code 0} (default): the socket peer. Right when the gateway is the outermost hop; behind
 *       a proxy it would put every anonymous visitor in the proxy's single bucket.</li>
 *   <li>{@code N > 0}: the N-th entry from the right of {@code X-Forwarded-For}. Each trusted
 *       proxy appends the peer it saw, so that entry was written by the outermost trusted proxy;
 *       anything further left came from the client and is ignored, which keeps the header from
 *       being used to dodge the limit. If the header has fewer entries than expected the request
 *       did not come through the configured chain, and the socket peer is used instead.</li>
 * </ul>
 */
class UserOrIpKeyResolver implements KeyResolver {

    private static final String UNKNOWN_CLIENT = "ip:unknown";
    private static final String FORWARDED_FOR = "X-Forwarded-For";

    private final int trustedProxyHops;

    UserOrIpKeyResolver(int trustedProxyHops) {
        if (trustedProxyHops < 0) {
            throw new IllegalArgumentException("trustedProxyHops must be >= 0, was " + trustedProxyHops);
        }
        this.trustedProxyHops = trustedProxyHops;
    }

    @Override
    public Mono<String> resolve(ServerWebExchange exchange) {
        return ReactiveSecurityContextHolder.getContext()
                .map(SecurityContext::getAuthentication)
                .filter(JwtAuthenticationToken.class::isInstance)
                .cast(JwtAuthenticationToken.class)
                .map(token -> "user:" + token.getToken().getSubject())
                .switchIfEmpty(Mono.fromSupplier(() -> clientIp(exchange.getRequest())));
    }

    String clientIp(ServerHttpRequest request) {
        if (trustedProxyHops > 0) {
            List<String> hops = forwardedFor(request);
            if (hops.size() >= trustedProxyHops) {
                return "ip:" + hops.get(hops.size() - trustedProxyHops);
            }
        }
        InetSocketAddress remoteAddress = request.getRemoteAddress();
        if (remoteAddress == null || remoteAddress.getAddress() == null) {
            return UNKNOWN_CLIENT;
        }
        return "ip:" + remoteAddress.getAddress().getHostAddress();
    }

    /** Every X-Forwarded-For entry in order, across repeated headers, blanks dropped. */
    private static List<String> forwardedFor(ServerHttpRequest request) {
        List<String> hops = new ArrayList<>();
        for (String header : request.getHeaders().getOrEmpty(FORWARDED_FOR)) {
            for (String entry : header.split(",")) {
                String trimmed = entry.trim();
                if (!trimmed.isEmpty()) {
                    hops.add(trimmed);
                }
            }
        }
        return hops;
    }
}
