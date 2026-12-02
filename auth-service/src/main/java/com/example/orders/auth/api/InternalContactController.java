package com.example.orders.auth.api;

import com.example.orders.auth.domain.UserAccountRepository;
import com.example.orders.auth.error.ApiError;
import com.example.orders.auth.error.ApiErrors;
import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * Service-to-service lookup of a customer's verified contact address, for notification-service.
 *
 * <p>Event payloads never carry an e-mail address (anything in a payload could be forged), so the
 * mailer asks the one service that owns the address. The endpoint is not under {@code /api}, so
 * the gateway never routes it: only callers inside the private network reach it, and they must
 * also present {@code AUTH_INTERNAL_TOKEN} in {@value #TOKEN_HEADER}.
 *
 * <p>With no token configured (the default) the endpoint answers 404 as if it did not exist. A
 * token shorter than {@value #MIN_TOKEN_LENGTH} characters is treated as not configured.
 */
@RestController
public class InternalContactController {

    public static final String PATH = "/internal/users/{id}/contact";
    public static final String TOKEN_HEADER = "X-Internal-Token";
    static final int MIN_TOKEN_LENGTH = 32;

    private static final Logger log = LoggerFactory.getLogger(InternalContactController.class);

    private final UserAccountRepository users;
    private final byte[] token;

    InternalContactController(UserAccountRepository users,
            @Value("${auth.internal.token:}") String configuredToken) {
        this.users = users;
        String trimmed = configuredToken == null ? "" : configuredToken.trim();
        if (!trimmed.isEmpty() && trimmed.length() < MIN_TOKEN_LENGTH) {
            log.error("AUTH_INTERNAL_TOKEN is shorter than {} characters; the internal contact "
                    + "endpoint stays disabled", MIN_TOKEN_LENGTH);
            trimmed = "";
        }
        this.token = trimmed.isEmpty() ? null : trimmed.getBytes(StandardCharsets.UTF_8);
    }

    /** The customer's id, e-mail and display name. */
    public record ContactResponse(UUID id, String email, String name) {
    }

    @GetMapping(path = PATH, produces = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<?> contact(@PathVariable UUID id,
            @RequestHeader(name = TOKEN_HEADER, required = false) String presented,
            HttpServletRequest request) {
        if (token == null) {
            return error(HttpStatus.NOT_FOUND, "No handler for " + request.getRequestURI(), request);
        }
        if (presented == null
                || !MessageDigest.isEqual(token, presented.getBytes(StandardCharsets.UTF_8))) {
            return error(HttpStatus.UNAUTHORIZED, "A valid internal service token is required", request);
        }
        return users.findById(id)
                .<ResponseEntity<?>>map(user -> ResponseEntity.ok(
                        new ContactResponse(user.getId(), user.getEmail(), user.getName())))
                .orElseGet(() -> error(HttpStatus.NOT_FOUND, "No such user", request));
    }

    private static ResponseEntity<ApiError> error(HttpStatus status, String message,
            HttpServletRequest request) {
        return ResponseEntity.status(status)
                .body(ApiErrors.of(status, message, request.getRequestURI()));
    }
}
