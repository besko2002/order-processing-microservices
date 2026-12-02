package com.example.orders.notification.service;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Where notification e-mails go.
 *
 * <p>No event payload is ever trusted with a recipient: an arbitrary "To" address taken from a
 * payload would be a spoofable identity. The address comes from one of two places:
 *
 * <ul>
 *   <li>{@link RecipientMode#SYNTHETIC} (default, development): the made-up address
 *       {@code <customerId>@<recipientDomain>}, which lands in MailHog and never in a real inbox.</li>
 *   <li>{@link RecipientMode#ACCOUNT} (production): the customer's registered address, read from
 *       auth-service's internal contact endpoint with the shared service token.</li>
 * </ul>
 *
 * @param from            sender address
 * @param recipientDomain domain of the synthetic addresses (synthetic mode only)
 * @param emailEnabled    when false, notifications are stored as SKIPPED and no mail is sent
 * @param recipientMode   where the recipient address comes from
 * @param authBaseUrl     auth-service base URL inside the private network (account mode)
 * @param internalToken   the shared {@code AUTH_INTERNAL_TOKEN} (account mode)
 */
@ConfigurationProperties("notifications")
public record NotificationProperties(
        String from,
        String recipientDomain,
        boolean emailEnabled,
        RecipientMode recipientMode,
        String authBaseUrl,
        String internalToken) {

    /** Where recipient addresses come from. */
    public enum RecipientMode { SYNTHETIC, ACCOUNT }

    static final int MIN_TOKEN_LENGTH = 32;

    public NotificationProperties {
        if (recipientMode == null) {
            recipientMode = RecipientMode.SYNTHETIC;
        }
        if (recipientMode == RecipientMode.ACCOUNT) {
            if (authBaseUrl == null || authBaseUrl.isBlank()) {
                throw new IllegalStateException("NOTIFICATION_RECIPIENT_MODE=account needs "
                        + "NOTIFICATION_AUTH_BASE_URL (auth-service inside the private network)");
            }
            if (internalToken == null || internalToken.trim().length() < MIN_TOKEN_LENGTH) {
                throw new IllegalStateException("NOTIFICATION_RECIPIENT_MODE=account needs "
                        + "AUTH_INTERNAL_TOKEN of at least " + MIN_TOKEN_LENGTH
                        + " characters, the same value auth-service has");
            }
        }
    }

    /** @return whether {@code recipient} is a made-up synthetic address, not a real inbox */
    public boolean isSynthetic(String recipient) {
        return recipient != null && recipientDomain != null
                && recipient.endsWith("@" + recipientDomain);
    }
}
