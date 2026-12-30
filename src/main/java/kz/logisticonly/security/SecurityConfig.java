package kz.logisticonly.security;

import java.util.List;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.authentication.logout.LogoutFilter;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;

@Configuration
public class SecurityConfig {
    // Настройки входа, хеширования паролей и защиты HTTP-запросов.
    public static final class LoginIdentity extends org.springframework.security.core.userdetails.User {
        private final long accountId;
        private final long version;
        private final boolean globalAdmin;

        LoginIdentity(Accounts.Account account) {
            super(account.email(), account.passwordHash(), account.active(), true, true, true, List.of());
            accountId = account.id();
            version = account.credentialVersion();
            globalAdmin = account.globalAdmin();
        }

        public long accountId() { return accountId; }
        public long version() { return version; }
        boolean globalAdmin() { return globalAdmin; }
    }

    @Bean
    PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }

    // Ищем аккаунт по почте для проверки пароля при входе.
    @Bean
    UserDetailsService accountDetails(Accounts accounts) {
        return email -> {
            Accounts.Account account;
            try {
                account = accounts.byEmail(email);
            } catch (ApiException missing) {
                throw new UsernameNotFoundException("Учётная запись не найдена");
            }
            return new LoginIdentity(account);
        };
    }

    // Указываем, какие запросы доступны без входа и как отвечать при входе и выходе.
    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http,
            TabSessions sessions,
            LoginAttempts attempts,
            AdminPort adminPort) throws Exception {
        http.authorizeHttpRequests(auth -> auth
                .requestMatchers("/", "/index.html", "/app.js", "/js/**", "/style.css", "/favicon.svg", "/error").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/auth/csrf").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login").permitAll()
                .anyRequest().authenticated())
            .requestCache(cache -> cache.disable())
            .addFilterBefore(portFilter(adminPort), LogoutFilter.class)
            .addFilterBefore(attempts.filter(), UsernamePasswordAuthenticationFilter.class)
            .formLogin(form -> form.loginProcessingUrl("/api/auth/login").usernameParameter("email")
                    .successHandler((request, response, auth) -> {
                        var session = request.getSession();
                        var identity = (LoginIdentity) auth.getPrincipal();
                        if (!adminPort.allows(request, identity)) {
                            session.invalidate();
                            writeError(response, 403, portError(identity));
                            return;
                        }
                        if (sessions.admit(session.getId(), identity)) {
                            response.setStatus(204);
                        } else {
                            session.invalidate();
                            writeError(response, 409, "Достигнут лимит в 20 сеансов. Выйдите в одной из вкладок.");
                        }
                    })
                    .failureHandler((request, response, error) -> writeError(response, 401, "Неверный email или пароль")))
            .logout(logout -> logout.logoutUrl("/api/auth/logout")
                    .addLogoutHandler((request, response, auth) -> {
                        String id = request.getRequestedSessionId();
                        if (id != null) {
                            sessions.release(id);
                        }
                    })
                    .logoutSuccessHandler((request, response, auth) -> response.setStatus(204)))
            .exceptionHandling(errors -> errors
                    .authenticationEntryPoint((request, response, error) -> writeError(response, 401, "Войдите в систему"))
                    .accessDeniedHandler((request, response, error) -> writeError(response, 403, "Запрос запрещён")));
        return http.build();
    }

    private OncePerRequestFilter portFilter(AdminPort adminPort) {
        return new OncePerRequestFilter() {
            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                var authentication = SecurityContextHolder.getContext().getAuthentication();
                if (authentication != null && authentication.getPrincipal() instanceof LoginIdentity identity
                        && !adminPort.allows(request, identity)) {
                    writeError(response, 403, portError(identity));
                    return;
                }
                chain.doFilter(request, response);
            }
        };
    }

    private static String portError(LoginIdentity identity) {
        return identity.globalAdmin()
                ? "Для входа администратора откройте отдельный адрес через SSH-туннель"
                : "Этот порт предназначен для администраторов";
    }

    static void writeError(jakarta.servlet.http.HttpServletResponse response,
            int status,
            String message)
            throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }
}
