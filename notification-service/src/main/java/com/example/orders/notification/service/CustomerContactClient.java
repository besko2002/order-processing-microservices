package com.example.orders.notification.service;

import java.util.Optional;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

/**
 * Reads a customer's registered e-mail address from auth-service (account recipient mode).
 *
 * <p>Only a definite "no such account" (404) yields an empty result. Every other failure —
 * auth-service down, a timeout, a rejected token — throws, so the surrounding transaction rolls
 * back and the Kafka listener retries the event later instead of mailing a guessed address.
 */
@Component
public class CustomerContactClient {

    static final String PATH = "/internal/users/{id}/contact";
    static final String TOKEN_HEADER = "X-Internal-Token";

    private final RestClient restClient;
    private final String token;

    CustomerContactClient(NotificationProperties properties, RestClient.Builder builder) {
        this.token = properties.internalToken() == null ? "" : properties.internalToken().trim();
        String baseUrl = properties.authBaseUrl() == null ? "" : properties.authBaseUrl().trim();
        SimpleClientHttpRequestFactory timeouts = new SimpleClientHttpRequestFactory();
        timeouts.setConnectTimeout(2_000);
        timeouts.setReadTimeout(5_000);
        this.restClient = builder.clone()
                .baseUrl(baseUrl)
                .requestFactory(timeouts)
                .build();
    }

    /** The customer's address as auth-service has it. */
    record Contact(UUID id, String email, String name) {
    }

    /**
     * @param customerId the order's customer
     * @return the registered address, or empty when the account no longer exists
     */
    public Optional<String> emailOf(UUID customerId) {
        try {
            Contact contact = restClient.get()
                    .uri(PATH, customerId)
                    .header(TOKEN_HEADER, token)
                    .retrieve()
                    .body(Contact.class);
            if (contact == null || contact.email() == null || contact.email().isBlank()) {
                throw new IllegalStateException("auth-service returned no address for customer " + customerId);
            }
            return Optional.of(contact.email());
        }
        catch (HttpClientErrorException ex) {
            if (ex.getStatusCode().isSameCodeAs(HttpStatus.NOT_FOUND)) {
                return Optional.empty();
            }
            throw ex;
        }
    }
}
