package kz.logisticonly.notification;

import java.util.List;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

import static kz.logisticonly.notification.Notifications.*;

@org.springframework.stereotype.Service
class NotificationService {
    private final NotificationRepository repository;

    NotificationService(NotificationRepository repository) {
        this.repository = repository;
    }

    @Transactional
    Delivery send(Accounts.Account actor, Send input) {
        Accounts.requireAdmin(actor);
        if (input.audience() == Audience.COMPANY && input.companyId() == null) {
            throw ApiException.invalid("Выберите компанию");
        }
        if (input.audience() == Audience.USER && (input.email() == null || input.email().isBlank())) {
            throw ApiException.invalid("Укажите email получателя");
        }
        int sent = repository.deliver(actor, input);
        if (sent == 0) {
            throw ApiException.invalid("Активные получатели не найдены");
        }
        return new Delivery(sent);
    }

    boolean unread(long accountId) {
        return repository.unread(accountId);
    }

    @Transactional
    List<Item> open(long accountId) {
        return repository.open(accountId);
    }
}
