package kz.logisticonly.document;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.common.ApiException;
import kz.logisticonly.order.Orders;
import kz.logisticonly.order.OrderDocuments;
import org.apache.pdfbox.pdmodel.*;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/companies/{companyId}/orders/{orderId}/documents")
public class TransportDocuments {
    // Этот контроллер формирует PDF-документы по данным выбранного заказа.
    public enum Kind { INVOICE, REQUEST, RETURN }
    public record RequestFields(@Size(max=150) String customerContact,
            @Size(max=300) String loadAddress,
            @Size(max=150) String loadContact,
                         @Size(max=300) String unloadingAddress, @Size(max=150) String unloadContact, @Size(max=300) String customsWarehouse,
                         @Size(max=150) String cargoParameters, @Size(max=80) String vehicleType, @Size(max=80) String vehicleMake,
                         @Size(max=40) String trailerPlate, @Size(max=24) String driverTaxId, @Size(max=50) String deliveryPeriod,
                         @Size(max=100) String paymentForm, @Size(max=500) String carrierDetails) {}
    public record Input(@NotNull Kind kind,
            @NotBlank @Size(max = 60) String number,
            @NotNull LocalDate date,
            Long tripId,
                 @NotBlank @Size(max = 150) String companyName, @Size(max = 24) String companyTaxId, @Size(max = 300) String companyAddress,
                 @Size(max = 500) String bankDetails, @Size(max = 250) String basis, @Size(max = 3500) String terms,
                 @DecimalMin("0.01") @Digits(integer = 10, fraction = 3) BigDecimal quantity,
                 @Size(max = 24) String unit, @DecimalMin("0") @Digits(integer = 13, fraction = 2) BigDecimal unitPrice,
                 @Valid RequestFields requestFields, @Valid WordDocuments.Fields wordFields) {}

    private final Accounts accounts;
    private final OrderDocuments documents;

    TransportDocuments(Accounts accounts, OrderDocuments documents) { this.accounts = accounts; this.documents = documents; }

    @PostMapping
    @Transactional(rollbackFor = IOException.class)
    ResponseEntity<byte[]> export(Authentication auth, @PathVariable long companyId, @PathVariable long orderId,
                                  @Valid @RequestBody Input input) throws IOException {
        // Проверяем заказ и собираем документ только после проверки прав пользователя.
        var actor = accounts.actor(auth, false);
        var detail = documents.documentsForIssue(actor, companyId, orderId);
        Orders.Trip trip = null;
        if (input.kind() == Kind.REQUEST) {
            if (input.tripId() == null) {
                throw ApiException.invalid("Выберите рейс для заявки");
            }
            trip = detail.trips().stream().filter(item -> item.id() == input.tripId()).findFirst().orElseThrow(ApiException::missing);
        }
        if (input.kind() == Kind.RETURN && (input.quantity() == null || input.unitPrice() == null || input.unit() == null || input.unit().isBlank())) {
            throw ApiException.invalid("Укажите количество, единицу измерения и цену возврата");
        }
        byte[] content = TransportPdfRenderer.render(detail.order(), trip, input, documents.documentAdjustment(companyId, orderId, trip == null ? null : trip.id()));
        documents.recordIssue(actor, companyId, orderId, input.kind().name() + " №" + input.number().strip());
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).cacheControl(CacheControl.noStore())
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(input.kind().name().toLowerCase(java.util.Locale.ROOT) + "-" + orderId + ".pdf").build().toString())
                .body(content);
    }
}
