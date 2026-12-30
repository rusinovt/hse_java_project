package kz.logisticonly.notification;

import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import kz.logisticonly.account.Accounts;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/notifications")
public class Notifications {
    // Уведомления отправляются отдельным получателям, поэтому каждый читает их независимо.
    public enum Audience { ALL, COMPANY, USER }
    public record Send(@NotNull Audience audience,
            @Positive Long companyId,
            @Email @Size(max = 190) String email,
                @NotBlank @Size(max = 150) String title, @NotBlank @Size(max = 3000) String message) {}
    public record Delivery(int recipients) {}
    public record Item(long id, String title, String message, Instant createdAt, @JsonProperty("was_read") boolean wasRead) {}

    private final Accounts accounts;
    private final NotificationService service;

    Notifications(Accounts accounts, NotificationService service) {
        this.accounts = accounts;
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    Delivery send(Authentication auth, @Valid @RequestBody Send input) {
        return service.send(accounts.actor(auth, false), input);
    }

    @GetMapping("/unread")
    boolean unread(Authentication auth) {
        return service.unread(accounts.actor(auth, false).id());
    }

    @PostMapping("/open")
    List<Item> open(Authentication auth) {
        return service.open(accounts.actor(auth, false).id());
    }
}
