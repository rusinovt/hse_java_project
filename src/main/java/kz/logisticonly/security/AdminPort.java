package kz.logisticonly.security;

import jakarta.servlet.http.HttpServletRequest;
import java.net.InetAddress;
import java.net.UnknownHostException;
import org.apache.catalina.connector.Connector;
import org.apache.coyote.AbstractProtocol;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.web.embedded.tomcat.TomcatServletWebServerFactory;
import org.springframework.boot.web.server.WebServerFactoryCustomizer;
import org.springframework.stereotype.Component;

@Component
class AdminPort implements WebServerFactoryCustomizer<TomcatServletWebServerFactory> {
    private final Connector connector;

    AdminPort(@Value("${app.admin-listener.enabled:true}") boolean enabled,
            @Value("${app.admin-listener.port:8081}") int port,
            @Value("${app.admin-listener.address:127.0.0.1}") String address) throws UnknownHostException {
        if (!enabled) {
            connector = null;
            return;
        }

        connector = new Connector(TomcatServletWebServerFactory.DEFAULT_PROTOCOL);
        connector.setPort(port);
        ((AbstractProtocol<?>) connector.getProtocolHandler()).setAddress(InetAddress.getByName(address));
    }

    @Override
    public void customize(TomcatServletWebServerFactory factory) {
        if (connector != null) {
            factory.addAdditionalTomcatConnectors(connector);
        }
    }

    int localPort() {
        return connector == null ? -1 : connector.getLocalPort();
    }

    // Используем порт принятого соединения. Заголовки клиента и прокси на это решение не влияют.
    boolean allows(HttpServletRequest request, SecurityConfig.LoginIdentity identity) {
        return connector == null || identity.globalAdmin() == (request.getLocalPort() == localPort());
    }
}
