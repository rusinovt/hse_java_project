package kz.logisticonly;
import kz.logisticonly.security.LoginAttempts;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

class LoginAttemptsTest {
    @Test
    void limitsOneNetworkAddressAcrossDifferentEmails() throws Exception {
        var filter = new LoginAttempts().filter();
        for (int i = 0; i < 41; i++) {
            var request = new MockHttpServletRequest("POST", "/api/auth/login");
            request.setServletPath("/api/auth/login");
            request.setRemoteAddr("192.0.2.10");
            request.setParameter("email", "test-" + i + "@demo.example");
            request.addHeader("X-Forwarded-For", "192.0.2." + (20 + i));
            var response = new MockHttpServletResponse();
            filter.doFilter(request, response, (incoming, outgoing) -> response.setStatus(401));
            assertThat(response.getStatus()).isEqualTo(i < 40 ? 401 : 429);
        }
    }
}
