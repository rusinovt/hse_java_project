package kz.logisticonly.security;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.session.MapSessionRepository;
import org.springframework.session.Session;
import org.springframework.session.config.annotation.web.http.EnableSpringHttpSession;
import org.springframework.session.web.http.CookieHttpSessionIdResolver;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.session.web.http.HeaderHttpSessionIdResolver;
import org.springframework.session.web.http.HttpSessionIdResolver;

@Configuration
@EnableSpringHttpSession
@EnableScheduling
public class TabSessions {
    private static final String HEADER = "X-Tab-Session";
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    private record Login(long accountId, long version, Instant started) {}
    private final Map<String, Login> logins = new java.util.HashMap<>();

    // Проверяем, осталось ли место для ещё одного входа в аккаунт.
    synchronized boolean admit(String sessionId, SecurityConfig.LoginIdentity identity) {
        removeFinishedLogins();
        long count = logins.entrySet().stream().filter(entry -> !entry.getKey().equals(sessionId)
                && entry.getValue().accountId() == identity.accountId()
                && entry.getValue().version() == identity.version()).count();
        if (count >= 20) {
            return false;
        }
        logins.put(sessionId, new Login(identity.accountId(), identity.version(), Instant.now()));
        return true;
    }

    synchronized void release(String sessionId) { logins.remove(sessionId); }

    private void removeFinishedLogins() {
        Instant grace = Instant.now().minusSeconds(10);
        logins.entrySet().removeIf(entry -> !sessions.containsKey(entry.getKey()) && entry.getValue().started().isBefore(grace));
    }

    @Bean
    MapSessionRepository sessionRepository() {
        var repository = new MapSessionRepository(sessions);
        repository.setDefaultMaxInactiveInterval(Duration.ofMinutes(30));
        return repository;
    }

    @Scheduled(fixedDelay = 60000)
    synchronized void removeExpiredSessions() {
        sessions.values().removeIf(Session::isExpired);
        removeFinishedLogins();
    }

    // Определяем сессию по заголовку вкладки или по cookie.
    @Bean
    HttpSessionIdResolver httpSessionIdResolver(@Value("${SESSION_SECURE:false}") boolean secure) {
        var cookies = new CookieHttpSessionIdResolver();
        var cookie = new DefaultCookieSerializer();
        cookie.setUseSecureCookie(secure);
        cookie.setUseHttpOnlyCookie(true);
        cookie.setSameSite("Lax");
        cookies.setCookieSerializer(cookie);
        var tabs = new HeaderHttpSessionIdResolver(HEADER);
        return new HttpSessionIdResolver() {
            private HttpSessionIdResolver resolver(HttpServletRequest request) {
                return request.getHeader(HEADER) == null ? cookies : tabs;
            }

            @Override
            public List<String> resolveSessionIds(HttpServletRequest request) {
                return resolver(request).resolveSessionIds(request);
            }

            @Override
            public void setSessionId(HttpServletRequest request, HttpServletResponse response, String sessionId) {
                resolver(request).setSessionId(request, response, sessionId);
            }

            @Override
            public void expireSession(HttpServletRequest request, HttpServletResponse response) {
                resolver(request).expireSession(request, response);
            }
        };
    }
}
