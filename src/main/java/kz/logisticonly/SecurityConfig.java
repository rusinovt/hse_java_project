package kz.logisticonly;

import java.util.List;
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

@Configuration
class SecurityConfig {
    static final class LoginIdentity extends org.springframework.security.core.userdetails.User {
        private final long accountId;
        private final long version;

        LoginIdentity(Accounts.Account account) {
            super(account.email(), account.passwordHash(), account.active(), true, true, true, List.of());
            accountId = account.id();
            version = account.credentialVersion();
        }

        long accountId() { return accountId; }
        long version() { return version; }
    }

    @Bean
    PasswordEncoder passwordEncoder() { return new BCryptPasswordEncoder(); }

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

    @Bean
    SecurityFilterChain apiSecurity(HttpSecurity http, TabSessions sessions, LoginAttempts attempts) throws Exception {
        http.authorizeHttpRequests(auth -> auth
                .requestMatchers("/", "/index.html", "/app.js", "/style.css", "/favicon.svg", "/error").permitAll()
                .requestMatchers(HttpMethod.GET, "/api/auth/csrf").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/auth/register", "/api/auth/login").permitAll()
                .anyRequest().authenticated())
            .requestCache(cache -> cache.disable())
            .addFilterBefore(attempts.filter(), UsernamePasswordAuthenticationFilter.class)
            .formLogin(form -> form.loginProcessingUrl("/api/auth/login").usernameParameter("email")
                    .successHandler((request, response, auth) -> {
                        var session = request.getSession();
                        if (sessions.admit(session.getId(), (LoginIdentity) auth.getPrincipal())) {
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
                        if (id != null) sessions.release(id);
                    })
                    .logoutSuccessHandler((request, response, auth) -> response.setStatus(204)))
            .exceptionHandling(errors -> errors
                    .authenticationEntryPoint((request, response, error) -> writeError(response, 401, "Войдите в систему"))
                    .accessDeniedHandler((request, response, error) -> writeError(response, 403, "Запрос запрещён")));
        return http.build();
    }

    static void writeError(jakarta.servlet.http.HttpServletResponse response, int status, String message)
            throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json;charset=UTF-8");
        response.getWriter().write("{\"message\":\"" + message + "\"}");
    }
}
