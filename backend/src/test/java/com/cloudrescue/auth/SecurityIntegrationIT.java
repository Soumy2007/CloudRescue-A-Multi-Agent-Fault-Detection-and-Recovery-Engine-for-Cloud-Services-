
package com.cloudrescue.auth;

import org.springframework.http.client.JdkClientHttpRequestFactory;
import java.util.Map;
import java.util.UUID;
import com.cloudrescue.PostgresIT;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.security.crypto.password.PasswordEncoder;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"cloudrescue.workers.enabled=false",
                       "logging.level.org.springframework.security=TRACE"}
)
class SecurityIntegrationIT extends PostgresIT {

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private AppUserRepository userRepository;

    @Autowired
    private PasswordEncoder passwordEncoder;

    @Autowired
    private JwtService jwtService;

    @Value("${cloudrescue.security.jwt.secret}")
    private String jwtSecret;

    private AppUser admin;
    private AppUser viewer;
    @BeforeEach
void createTestUsers() {

     rest.getRestTemplate().setRequestFactory(
        new JdkClientHttpRequestFactory()
);

    String suffix = UUID.randomUUID().toString();

    admin = userRepository.save(
            new AppUser(
                    "security-admin-" + suffix,
                    passwordEncoder.encode("AdminTest123!"),
                    Role.ADMIN
            )
    );

    viewer = userRepository.save(
            new AppUser(
                    "security-viewer-" + suffix,
                    passwordEncoder.encode("ViewerTest123!"),
                    Role.VIEWER
            )
    );
}

    private HttpEntity<Void> authenticatedRequest(String token) {

        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);

        return new HttpEntity<>(headers);
    }

    @Test
    void requestWithoutTokenReturns401() {

        ResponseEntity<String> response =
                rest.getForEntity("/api/services", String.class);

        assertEquals(401, response.getStatusCode().value());
    }

    @Test
    void requestWithInvalidTokenReturns401() {

        ResponseEntity<String> response =
                rest.exchange(
                        "/api/services",
                        HttpMethod.GET,
                        authenticatedRequest("invalid.jwt.token"),
                        String.class
                );

        assertEquals(401, response.getStatusCode().value());
    }

    @Test
    void requestWithExpiredTokenReturns401() {

        JwtService expiredJwtService =
                new JwtService(jwtSecret, -1000L);

        String expiredToken =
                expiredJwtService.generateToken(admin);

        ResponseEntity<String> response =
                rest.exchange(
                        "/api/services",
                        HttpMethod.GET,
                        authenticatedRequest(expiredToken),
                        String.class
                );

        assertEquals(401, response.getStatusCode().value());
    }

    @Test
    void adminCanAccessServicesEndpoint() {

        String token = jwtService.generateToken(admin);

        ResponseEntity<String> response =
                rest.exchange(
                        "/api/services",
                        HttpMethod.GET,
                        authenticatedRequest(token),
                        String.class
                );

        assertEquals(200, response.getStatusCode().value());
    }

    @Test
    void viewerCanAccessServicesEndpoint() {

        String token = jwtService.generateToken(viewer);

        ResponseEntity<String> response =
                rest.exchange(
                        "/api/services",
                        HttpMethod.GET,
                        authenticatedRequest(token),
                        String.class
                );

        assertEquals(200, response.getStatusCode().value());
    }

    @Test
void viewerCannotReopenIncident() {

    String token = jwtService.generateToken(viewer);

    ResponseEntity<String> response =
            rest.exchange(
                    "/api/incidents/999999/reopen",
                    HttpMethod.POST,
                    authenticatedRequest(token),
                    String.class
            );

    assertEquals(
            403,
            response.getStatusCode().value(),
            "Unexpected response. Status: "
                    + response.getStatusCode()
                    + ", Body: "
                    + response.getBody()
    );
}

    @Test
    void adminCanAccessAdminOnlyPostEndpoint() {

        String token = jwtService.generateToken(admin);

        ResponseEntity<String> response =
                rest.exchange(
                        "/api/faults/reset",
                        HttpMethod.POST,
                        authenticatedRequest(token),
                        String.class
                );

        assertEquals(200, response.getStatusCode().value());
    }
    @Test
void loginWithWrongPasswordReturns401() {

    LoginRequest request = new LoginRequest(
            admin.getUsername(),
            "WrongPassword123!"
    );

    ResponseEntity<Map> response = rest.postForEntity(
            "/api/auth/login",
            request,
            Map.class
    );

    assertEquals(401, response.getStatusCode().value());
    assertNotNull(response.getBody());

    assertEquals(
            "Invalid username or password",
            response.getBody().get("message")
    );
}

@Test
void loginWithUnknownUsernameReturns401() {

    LoginRequest request = new LoginRequest(
            "unknown-" + UUID.randomUUID(),
            "UnknownPassword123!"
    );

    ResponseEntity<Map> response = rest.postForEntity(
            "/api/auth/login",
            request,
            Map.class
    );

    assertEquals(401, response.getStatusCode().value());
    assertNotNull(response.getBody());

    assertEquals(
            "Invalid username or password",
            response.getBody().get("message")
    );
}

@Test
void loginWithValidCredentialsReturnsJwtToken() {

    LoginRequest request = new LoginRequest(
            admin.getUsername(),
            "AdminTest123!"
    );

    ResponseEntity<AuthResponse> response = rest.postForEntity(
            "/api/auth/login",
            request,
            AuthResponse.class
    );

    assertEquals(200, response.getStatusCode().value());
    assertNotNull(response.getBody());

    AuthResponse body = response.getBody();

    assertNotNull(body.token());
    assertFalse(body.token().isBlank());
    assertEquals("Bearer", body.tokenType());
    assertEquals(admin.getUsername(), body.username());
    assertEquals("ADMIN", body.role());

    assertEquals(
            admin.getUsername(),
            jwtService.extractUsername(body.token())
    );

    ResponseEntity<String> services = rest.exchange(
            "/api/services",
            HttpMethod.GET,
            authenticatedRequest(body.token()),
            String.class
    );

    assertEquals(200, services.getStatusCode().value());
}

}
