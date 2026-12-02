package com.example.orders.notification.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.example.orders.common.events.OrderConfirmed;
import com.example.orders.notification.domain.Notification;
import com.example.orders.notification.domain.NotificationRepository;
import com.example.orders.support.idempotency.ProcessedEvents;
import java.io.IOException;
import java.math.BigDecimal;
import java.util.UUID;
import okhttp3.mockwebserver.MockResponse;
import okhttp3.mockwebserver.MockWebServer;
import okhttp3.mockwebserver.RecordedRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.web.client.RestClient;

/** Account recipient mode: the real address comes from auth-service, never from the event. */
class AccountRecipientTest {

    private static final String TOKEN = "0123456789abcdef0123456789abcdef";

    private MockWebServer auth;
    private NotificationRepository repository;
    private ProcessedEvents processedEvents;
    private JavaMailSender mailSender;
    private NotificationService service;

    @BeforeEach
    void setUp() throws IOException {
        auth = new MockWebServer();
        auth.start();
        NotificationProperties properties = new NotificationProperties("orders@shop.example",
                "customers.orders.local", true, NotificationProperties.RecipientMode.ACCOUNT,
                auth.url("/").toString(), TOKEN);
        repository = mock(NotificationRepository.class);
        processedEvents = mock(ProcessedEvents.class);
        when(processedEvents.markProcessed(any(), anyString())).thenReturn(true);
        mailSender = mock(JavaMailSender.class);
        service = new NotificationService(repository, processedEvents, mailSender, properties,
                new CustomerContactClient(properties, RestClient.builder()));
    }

    @AfterEach
    void tearDown() throws IOException {
        auth.close();
    }

    @Test
    void theRegisteredAddressReceivesTheMailAndTheTokenIsPresented() throws Exception {
        UUID customer = UUID.randomUUID();
        auth.enqueue(new MockResponse().setHeader("Content-Type", "application/json")
                .setBody("{\"id\":\"" + customer + "\",\"email\":\"jane@example.com\",\"name\":\"Jane\"}"));

        service.onConfirmed(UUID.randomUUID(), confirmed(customer));

        ArgumentCaptor<SimpleMailMessage> mail = ArgumentCaptor.forClass(SimpleMailMessage.class);
        verify(mailSender).send(mail.capture());
        assertThat(mail.getValue().getTo()).containsExactly("jane@example.com");
        RecordedRequest request = auth.takeRequest();
        assertThat(request.getPath()).isEqualTo("/internal/users/" + customer + "/contact");
        assertThat(request.getHeader("X-Internal-Token")).isEqualTo(TOKEN);
    }

    @Test
    void aDeletedAccountIsRecordedAsSkippedAndNothingIsSent() {
        auth.enqueue(new MockResponse().setResponseCode(404));

        service.onConfirmed(UUID.randomUUID(), confirmed(UUID.randomUUID()));

        verify(mailSender, never()).send(any(SimpleMailMessage.class));
        ArgumentCaptor<Notification> saved = ArgumentCaptor.forClass(Notification.class);
        verify(repository).save(saved.capture());
        assertThat(saved.getValue().getStatus()).isEqualTo(Notification.Status.SKIPPED);
        assertThat(saved.getValue().getRecipient()).isEqualTo(NotificationService.NO_ACCOUNT);
    }

    @Test
    void anAuthServiceFailureThrowsSoTheEventIsRetriedNotGuessed() {
        auth.enqueue(new MockResponse().setResponseCode(503));

        assertThatThrownBy(() -> service.onConfirmed(UUID.randomUUID(), confirmed(UUID.randomUUID())))
                .isInstanceOf(RuntimeException.class);
        verify(mailSender, never()).send(any(SimpleMailMessage.class));
        verify(repository, never()).save(any());
    }

    @Test
    void accountModeRefusesToStartWithoutUrlOrWithAShortToken() {
        assertThatThrownBy(() -> new NotificationProperties("f@x", "d", true,
                NotificationProperties.RecipientMode.ACCOUNT, "", TOKEN))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new NotificationProperties("f@x", "d", true,
                NotificationProperties.RecipientMode.ACCOUNT, "http://auth:8081", "short"))
                .isInstanceOf(IllegalStateException.class);
    }

    @Test
    void syntheticIsTheDefaultMode() {
        NotificationProperties properties = new NotificationProperties("f@x", "d", true, null, null, null);
        assertThat(properties.recipientMode()).isEqualTo(NotificationProperties.RecipientMode.SYNTHETIC);
        assertThat(properties.isSynthetic(UUID.randomUUID() + "@d")).isTrue();
        assertThat(properties.isSynthetic("jane@example.com")).isFalse();
    }

    private static OrderConfirmed confirmed(UUID customer) {
        return new OrderConfirmed(UUID.randomUUID(), "ORD-1", customer, new BigDecimal("10.00"), "EUR");
    }
}
