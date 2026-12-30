package kz.logisticonly.security;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:admin-port;MODE=MySQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.username=sa", "spring.datasource.password=",
        "app.admin-email=admin@port.example", "app.admin-password=Admin-port-2026",
        "app.admin-listener.enabled=true", "app.admin-listener.port=0",
        "app.admin-listener.address=127.0.0.1"
})
class AdminPortTest {
    @LocalServerPort int publicPort;
    @Autowired AdminPort adminPort;
    @Autowired ObjectMapper json;
    @Autowired JdbcClient db;
    @Autowired PasswordEncoder passwords;
    private final HttpClient client = HttpClient.newHttpClient();

    @Test
    void acceptsAdminsOnlyOnTheSshListenerAndRejectsCrossPortSessions() throws Exception {
        db.sql("INSERT INTO accounts (email, full_name, password_hash) VALUES (?, ?, ?)")
                .params("staff@port.example", "Сотрудник", passwords.encode("Staff-port-2026")).update();

        int privatePort = adminPort.localPort();
        assertThat(privatePort).isPositive().isNotEqualTo(publicPort);
        assertThat(login(publicPort, "admin@port.example", "Admin-port-2026").statusCode()).isEqualTo(403);
        var admin = login(privatePort, "admin@port.example", "Admin-port-2026");
        assertThat(admin.statusCode()).isEqualTo(204);
        String adminSession = admin.headers().firstValue("X-Tab-Session").orElseThrow();
        assertThat(get(publicPort, "/api/account", adminSession).statusCode()).isEqualTo(403);
        assertThat(get(privatePort, "/api/account", adminSession).statusCode()).isEqualTo(200);

        assertThat(login(privatePort, "staff@port.example", "Staff-port-2026").statusCode()).isEqualTo(403);
        var employee = login(publicPort, "staff@port.example", "Staff-port-2026");
        assertThat(employee.statusCode()).isEqualTo(204);
        String employeeSession = employee.headers().firstValue("X-Tab-Session").orElseThrow();
        assertThat(get(privatePort, "/api/account", employeeSession).statusCode()).isEqualTo(403);
        assertThat(get(publicPort, "/api/account", employeeSession).statusCode()).isEqualTo(200);
    }

    private HttpResponse<String> login(int port, String email, String password) throws Exception {
        var csrf = get(port, "/api/auth/csrf", "-");
        var token = json.readTree(csrf.body());
        var request = request(port, "/api/auth/login", csrf.headers().firstValue("X-Tab-Session").orElseThrow())
                .header(token.get("header").asText(), token.get("token").asText())
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(HttpRequest.BodyPublishers.ofString("email=" + email + "&password=" + password))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> get(int port, String path, String session) throws Exception {
        return client.send(request(port, path, session).GET().build(), HttpResponse.BodyHandlers.ofString());
    }

    private HttpRequest.Builder request(int port, String path, String session) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .header("X-Tab-Session", session)
                .header("X-Forwarded-Port", String.valueOf(adminPort.localPort()));
    }
}
