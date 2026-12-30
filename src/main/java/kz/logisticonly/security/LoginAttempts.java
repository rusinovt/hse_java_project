package kz.logisticonly.security;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import kz.logisticonly.account.Accounts;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

@Component
public class LoginAttempts {
    private static final long WINDOW = Duration.ofMinutes(15).toNanos();
    private static final long SECOND = Duration.ofSeconds(1).toNanos();
    private static final int EMAIL_LIMIT = 6;
    private static final int IP_LIMIT = 40;
    private static final int MAX_KEYS = 10000;

    private static final class Window {
        final long start;
        int used;

        Window(long start) { this.start = start; }
    }

    private record Attempt(Window email, Window address, long retryAfter) {}

    private final Map<String, Window> emails = new HashMap<>();
    private final Map<String, Window> addresses = new HashMap<>();

    // Если попытки входа закончились, сообщаем, сколько осталось ждать.
    public OncePerRequestFilter filter() {
        return new OncePerRequestFilter() {
            @Override
            protected boolean shouldNotFilter(HttpServletRequest request) {
                return !request.getMethod().equals("POST") || !request.getServletPath().equals("/api/auth/login");
            }

            @Override
            protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                    throws ServletException, IOException {
                String rawEmail = request.getParameter("email");
                String email = rawEmail == null || rawEmail.length() > 190 ? "" : Accounts.normalizeEmail(rawEmail);
                String address = request.getRemoteAddr();
                Attempt attempt = reserve(email, address);
                if (attempt.retryAfter() > 0) {
                    response.setHeader("Retry-After", Long.toString(attempt.retryAfter()));
                    response.setHeader("Cache-Control", "no-store");
                    SecurityConfig.writeError(response, 429, "Слишком много попыток входа. Попробуйте позже.");
                    return;
                }
                chain.doFilter(request, response);
                if (response.getStatus() == 204 || response.getStatus() == 409) refund(email, address, attempt);
            }
        };
    }

    // Учитываем попытку сразу в двух счётчиках — по почте и по IP.
    private synchronized Attempt reserve(String email, String address) {
        long now = System.nanoTime();
        Window account = current(emails, email, now);
        Window source = current(addresses, address, now);
        long wait = Math.max(waitFor(account, EMAIL_LIMIT, now), waitFor(source, IP_LIMIT, now));
        if (wait != 0) {
            return new Attempt(null, null, wait);
        }
        if ((account == null && emails.size() >= MAX_KEYS) || (source == null && addresses.size() >= MAX_KEYS)) {
            return new Attempt(null, null, 60);
        }
        if (account == null) account = emails.computeIfAbsent(email, ignored -> new Window(now));
        if (source == null) source = addresses.computeIfAbsent(address, ignored -> new Window(now));
        account.used++;
        source.used++;
        return new Attempt(account, source, 0);
    }

    private synchronized void refund(String email, String address, Attempt attempt) {
        if (--attempt.email().used == 0) {
            emails.remove(email, attempt.email());
        }
        if (--attempt.address().used == 0) {
            addresses.remove(address, attempt.address());
        }
    }

    private static Window current(Map<String, Window> windows, String key, long now) {
        Window window = windows.get(key);
        if (window == null || now - window.start < WINDOW) {
            return window;
        }
        windows.remove(key);
        return null;
    }

    private static long waitFor(Window window, int limit, long now) {
        return window == null || window.used < limit ? 0 : (WINDOW - (now - window.start) + SECOND - 1) / SECOND;
    }

    @Scheduled(fixedDelay = 60000)
    public synchronized void prune() {
        long now = System.nanoTime();
        emails.values().removeIf(window -> now - window.start >= WINDOW);
        addresses.values().removeIf(window -> now - window.start >= WINDOW);
    }
}
