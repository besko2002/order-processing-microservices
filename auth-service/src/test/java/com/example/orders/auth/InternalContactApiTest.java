package com.example.orders.auth;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.example.orders.auth.api.InternalContactController;
import com.example.orders.auth.domain.Role;
import com.example.orders.auth.domain.UserAccount;
import com.example.orders.auth.domain.UserAccountRepository;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

/**
 * The service-to-service contact lookup: reachable only with the shared token, no user JWT
 * involved. The container is started once per JVM, like the other modules' integration tests.
 */
@SpringBootTest(properties = "auth.internal.token=" + InternalContactApiTest.TOKEN)
@AutoConfigureMockMvc
class InternalContactApiTest {

    static final String TOKEN = "0123456789abcdef0123456789abcdef-internal";

    @SuppressWarnings("resource") // closed by the Testcontainers JUnit extension / Ryuk
    @ServiceConnection
    static final PostgreSQLContainer<?> POSTGRES =
            new PostgreSQLContainer<>(DockerImageName.parse("postgres:16-alpine"));

    static {
        POSTGRES.start();
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private UserAccountRepository users;

    @Test
    void theRightTokenReturnsTheVerifiedAddress() throws Exception {
        UserAccount user = users.save(UserAccount.create(
                "Contact Person", "contact-" + UUID.randomUUID() + "@example.com", "hash", Role.USER));

        mvc.perform(get(InternalContactController.PATH, user.getId())
                        .header(InternalContactController.TOKEN_HEADER, TOKEN))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(user.getId().toString()))
                .andExpect(jsonPath("$.email").value(user.getEmail()))
                .andExpect(jsonPath("$.name").value("Contact Person"));
    }

    @Test
    void aMissingOrWrongTokenIsRejected() throws Exception {
        UUID id = UUID.randomUUID();
        mvc.perform(get(InternalContactController.PATH, id))
                .andExpect(status().isUnauthorized());
        mvc.perform(get(InternalContactController.PATH, id)
                        .header(InternalContactController.TOKEN_HEADER, TOKEN + "x"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void anUnknownUserIsNotFound() throws Exception {
        mvc.perform(get(InternalContactController.PATH, UUID.randomUUID())
                        .header(InternalContactController.TOKEN_HEADER, TOKEN))
                .andExpect(status().isNotFound());
    }
}
