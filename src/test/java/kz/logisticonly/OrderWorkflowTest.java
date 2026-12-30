package kz.logisticonly;
import kz.logisticonly.account.Accounts;
import kz.logisticonly.finance.Settlements;
import kz.logisticonly.order.Orders;

import static org.assertj.core.api.Assertions.assertThat;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.net.CookieManager;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=${TEST_DB_URL:jdbc:h2:mem:workflow;MODE=MySQL;DB_CLOSE_DELAY=-1}",
        "spring.datasource.username=${TEST_DB_USER:sa}", "spring.datasource.password=${TEST_DB_PASSWORD:}",
        "app.admin-email=admin@demo.example", "app.admin-password=Admin-demo-7891",
        "app.admin-listener.enabled=false"
})
class OrderWorkflowTest {
    private static final String PASSWORD = "Test-demo-7145";
    @LocalServerPort int port;
    @Autowired ObjectMapper json;
    @Autowired org.springframework.jdbc.core.simple.JdbcClient db;
    @Autowired Accounts accounts;
    private Session inviter;

    @AfterEach
    void logoutInviter() throws Exception {
        if (inviter != null) inviter.json("POST", "/api/auth/logout", null, 204);
    }

    @Test
    void loadsBrowserModulesBeforeLogin() throws Exception {
        var client = HttpClient.newHttpClient();
        for (String path : java.util.List.of("/", "/app.js", "/js/core.js", "/js/auth.js", "/js/navigation.js")) {
            var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path)).build();
            var response = client.send(request, HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).as(path).isEqualTo(200);
            assertThat(response.body()).contains(path.equals("/") ? "type=\"module\"" : "import ");
        }
    }

    @Test
    void requiresAnUnexpiredSingleUseInvitationForTheCorrectEmailAndType() throws Exception {
        var invitee = new Session(UUID.randomUUID() + "@demo.example");
        var registration = new java.util.HashMap<>(Map.of("email", invitee.email, "fullName", "Владелец пилота",
                "password", PASSWORD, "type", "OWNER", "companyName", "Пилот по приглашению"));
        invitee.json("POST", "/api/auth/register", registration, 400);
        String expired = invite(invitee.email, "OWNER");
        db.sql("UPDATE registration_invitations SET expires_at = ? WHERE email = ?")
                .params(java.sql.Timestamp.from(java.time.Instant.now().minusSeconds(1)), invitee.email).update();
        registration.put("invitationCode", expired);
        invitee.json("POST", "/api/auth/register", registration, 400);

        String code = invite(invitee.email, "OWNER");
        registration.put("invitationCode", code);
        registration.put("email", "other-" + invitee.email);
        invitee.json("POST", "/api/auth/register", registration, 400);
        registration.put("email", invitee.email);
        registration.put("type", "EMPLOYEE");
        invitee.json("POST", "/api/auth/register", registration, 400);
        registration.put("type", "OWNER");
        registration.put("password", "short");
        invitee.json("POST", "/api/auth/register", registration, 400);
        registration.put("password", PASSWORD);
        invitee.json("POST", "/api/auth/register", registration, 201);
        invitee.json("POST", "/api/auth/register", registration, 400);
        invitee.login(PASSWORD, 204);
        assertThat(invitee.json("GET", "/api/companies", null, 200).get(0).get("name").asText()).isEqualTo("Пилот по приглашению");
        invitee.json("POST", "/api/admin/invitations", Map.of("email", "another@demo.example", "type", "EMPLOYEE"), 403);
    }

    @Test
    void deliversNotificationsByAudienceAndMarksOnlyTheReadersInbox() throws Exception {
        var owner = register("OWNER", "Получатели компании");
        var employee = register("EMPLOYEE", null);
        var outsider = register("OWNER", "Другая компания уведомлений");
        var admin = invitationAdmin();
        String company = companyPath(owner);
        long companyId = Long.parseLong(company.substring(company.lastIndexOf('/') + 1));
        long role = owner.json("GET", company + "/roles", null, 200).get(0).get("id").asLong();
        owner.json("PUT", company + "/members", Map.of("email", employee.email, "roleId", role), 204);
        String path = "/api/notifications";
        assertThat(employee.json("GET", path + "/unread", null, 200).asBoolean()).isFalse();
        owner.json("POST", path, Map.of("audience", "ALL", "title", "Запрещено", "message", "Запрещено"), 403);
        assertThat(admin.json("POST", path, Map.of("audience", "COMPANY", "companyId", companyId, "title", "Для компании",
                "message", "Первая строка\nВторая строка"), 201).get("recipients").asInt()).isEqualTo(2);
        assertThat(outsider.json("GET", path + "/unread", null, 200).asBoolean()).isFalse();
        assertThat(owner.json("GET", path + "/unread", null, 200).asBoolean()).isTrue();
        var inbox = employee.json("POST", path + "/open", null, 200);
        assertThat(inbox.size()).isEqualTo(1);
        assertThat(inbox.get(0).get("title").asText()).isEqualTo("Для компании");
        assertThat(inbox.get(0).get("message").asText()).isEqualTo("Первая строка\nВторая строка");
        assertThat(inbox.get(0).get("was_read").asBoolean()).isTrue();
        assertThat(employee.json("GET", path + "/unread", null, 200).asBoolean()).isFalse();
        assertThat(owner.json("GET", path + "/unread", null, 200).asBoolean()).isTrue();
        assertThat(admin.json("POST", path, Map.of("audience", "USER", "email", outsider.email, "title", "Лично",
                "message", "Только одному пользователю"), 201).get("recipients").asInt()).isEqualTo(1);
        assertThat(outsider.json("POST", path + "/open", null, 200).get(0).get("title").asText()).isEqualTo("Лично");
        assertThat(employee.json("GET", path + "/unread", null, 200).asBoolean()).isFalse();
        admin.json("POST", path, Map.of("audience", "ALL", "title", "Для всех", "message", "Общее сообщение"), 201);
        for (Session recipient : List.of(owner, employee, outsider, admin)) {
            assertThat(recipient.json("GET", path + "/unread", null, 200).asBoolean()).isTrue();
            assertThat(recipient.json("POST", path + "/open", null, 200).get(0).get("title").asText()).isEqualTo("Для всех");
        }
    }

    @Test
    void ownerInvitesAnEmployeeWithACompanyScopedRole() throws Exception {
        var owner = register("OWNER", "Компания приглашения");
        var outsider = register("OWNER", "Другая компания");
        var employee = new Session(UUID.randomUUID() + "@demo.example");
        String company = companyPath(owner);
        String otherCompany = companyPath(outsider);
        long role = owner.json("GET", company + "/roles", null, 200).get(0).get("id").asLong();
        long otherRole = outsider.json("GET", otherCompany + "/roles", null, 200).get(0).get("id").asLong();
        var input = Map.of("email", employee.email, "roleId", role);
        outsider.json("POST", company + "/invitations", input, 403);
        owner.json("POST", company + "/invitations", Map.of("email", employee.email, "roleId", otherRole), 404);
        String code = owner.json("POST", company + "/invitations", input, 201).get("code").asText();
        employee.json("POST", "/api/auth/register", Map.of("email", employee.email, "fullName", "Приглашённый сотрудник",
                "password", PASSWORD, "type", "EMPLOYEE", "invitationCode", code), 201);
        employee.login(PASSWORD, 204);
        assertThat(companyPath(employee)).isEqualTo(company);
        assertThat(employee.json("GET", "/api/companies", null, 200).size()).isEqualTo(1);
        var assignments = employee.json("GET", "/api/account/assignments", null, 200);
        assertThat(assignments.size()).isEqualTo(1);
        assertThat(assignments.at("/0/roleId").asLong()).isEqualTo(role);
        assertThat(assignments.at("/0/roleName").asText()).isNotBlank();
        assertThat(assignments.at("/0/companyId").asLong())
                .isEqualTo(Long.parseLong(company.substring(company.lastIndexOf('/') + 1)));
        employee.json("GET", otherCompany + "/orders", null, 404);
    }

    @Test
    void provisionsAdministratorsAndChangesCredentialsWithoutReusingOldSessions() throws Exception {
        var user = register("EMPLOYEE", null);
        String email = UUID.randomUUID() + "@demo.example";
        var input = Map.of("email", email, "fullName", "Второй администратор");
        user.json("POST", "/api/admin/accounts", input, 403);
        var created = invitationAdmin().json("POST", "/api/admin/accounts", input, 201);
        assertThat(created.at("/profile/globalAdmin").asBoolean()).isTrue();
        String temporary = created.get("temporaryPassword").asText();
        long id = created.at("/profile/id").asLong();
        var administrator = new Session(email);
        administrator.login(temporary, 204);
        administrator.json("GET", "/api/admin/accounts", null, 403);
        administrator.json("POST", "/api/account/password", Map.of("oldPassword", temporary, "newPassword", PASSWORD), 204);
        administrator.login(PASSWORD, 204);
        administrator.json("GET", "/api/admin/accounts", null, 200);
        var anotherTab = new Session(email);
        anotherTab.login(PASSWORD, 204);
        String newEmail = UUID.randomUUID() + "@demo.example";
        administrator.json("POST", "/api/account/email", Map.of("email", newEmail, "password", PASSWORD), 204);
        accounts.bootstrap("ignored@demo.example", "Ignored-demo-7891");
        var oldEmail = register(new Session(email), "EMPLOYEE", null);
        assertThat(oldEmail.json("GET", "/api/account", null, 200).get("globalAdmin").asBoolean()).isFalse();
        anotherTab.json("GET", "/api/admin/accounts", null, 401);
        var renamed = new Session(newEmail);
        renamed.login(PASSWORD, 204);
        renamed.json("GET", "/api/admin/accounts", null, 200);
        var reset = invitationAdmin().json("POST", "/api/admin/accounts/" + id + "/reset-password", null, 200);
        renamed.json("GET", "/api/admin/accounts", null, 401);
        renamed.login(reset.get("temporaryPassword").asText(), 204);
        renamed.json("GET", "/api/admin/accounts", null, 403);
    }

    @Test
    void blocksRepeatedBadPasswordsWithoutAffectingOtherAccounts() throws Exception {
        var account = register("EMPLOYEE", null);
        var browser = new Session(account.email.toUpperCase(java.util.Locale.ROOT));
        for (int i = 0; i < 6; i++) browser.login("Incorrect-demo-7891", 401);
        new Session(account.email).login(PASSWORD, 429);
        assertThat(browser.loginRetryAfter).isNull();
        browser.login(PASSWORD, 429);
        assertThat(Long.parseLong(browser.loginRetryAfter)).isBetween(1L, 900L);
        register("EMPLOYEE", null).json("GET", "/api/account", null, 200);
    }

    @Test
    void closesAnOrderWithTwoTripsAndKeepsCompanyDataSeparate() throws Exception {
        Session owner = register("OWNER", "Первая компания");
        Session anotherOwner = register("OWNER", "Вторая компания");
        Session employee = register("EMPLOYEE", null);
        String first = companyPath(owner);
        String second = companyPath(anotherOwner);
        long manager = owner.json("GET", first + "/roles", null, 200).get(0).get("id").asLong();
        owner.json("PUT", first + "/members", Map.of("email", employee.email, "roleId", manager), 204);
        assertThat(employee.json("GET", "/api/companies", null, 200).size()).isEqualTo(1);

        var newOrder = Map.of("client", "Клиент", "origin", "Алматы", "destination", "Астана", "cargo", "Паллеты",
                "loadDate", "2026-12-10", "deliveryDate", "2026-12-12", "income", 1_000_000);
        long orderId = employee.json("POST", first + "/orders", newOrder, 201).get("order").get("id").asLong();
        String order = first + "/orders/" + orderId;
        employee.json("PATCH", order + "/status", Map.of("status", "CONFIRMED"), 200);
        employee.json("PATCH", order + "/status", Map.of("status", "READY"), 409);
        employee.json("PATCH", order + "/status", Map.of("status", "CANCELLED"), 400);
        assertThat(employee.json("GET", order, null, 200).get("order").get("status").asText()).isEqualTo("CONFIRMED");

        employee.json("POST", order + "/trips", trip("Алматы", "Балхаш", 250_000), 201);
        var detail = employee.json("POST", order + "/trips", trip("Балхаш", "Астана", 350_000), 201);
        assertThat(detail.get("trips").size()).isEqualTo(2);
        assertThat(detail.at("/order/finance/margin").decimalValue()).isEqualByComparingTo("400000.00");
        assertThat(detail.at("/order/finance/marginPercent").decimalValue()).isEqualByComparingTo("40.00");
        employee.json("PATCH", order + "/status", Map.of("status", "CLOSED"), 409);
        for (var item : detail.get("trips")) {
            employee.json("PUT", order + "/trips/" + item.get("id").asLong() + "/tracking",
                    Map.of("documentsReceived", "2026-12-12", "documentsSent", "2026-12-13"), 200);
        }
        for (String status : new String[]{"READY", "IN_TRANSIT", "DELIVERED", "CLOSED"}) {
            assertThat(employee.json("PATCH", order + "/status", Map.of("status", status), 200)
                    .at("/order/status").asText()).isEqualTo(status);
        }
        assertThat(owner.json("GET", order, null, 200).get("history").size()).isGreaterThan(5);
        anotherOwner.json("GET", order, null, 404);
        anotherOwner.json("GET", second + "/orders/" + orderId, null, 404);
        employee.json("PATCH", second + "/orders/" + orderId + "/status", Map.of("status", "CANCELLED", "reason", "Чужой заказ"), 404);

        long secondRole = anotherOwner.json("GET", second + "/roles", null, 200).get(0).get("id").asLong();
        anotherOwner.json("PUT", second + "/roles/" + secondRole, Map.of("name", "Наблюдатель", "permissions", new String[]{"ORDERS_READ", "ORDERS_ALL"}), 204);
        anotherOwner.json("PUT", second + "/members", Map.of("email", employee.email, "roleId", secondRole), 204);
        employee.json("POST", second + "/orders", newOrder, 403);
        var secondOrder = anotherOwner.json("POST", second + "/orders", newOrder, 201);
        String secondOrderPath = second + "/orders/" + secondOrder.at("/order/id").asLong();
        var readOnly = employee.json("GET", secondOrderPath, null, 200);
        assertThat(readOnly.at("/order/finance").isNull()).isTrue();
        assertThat(readOnly.get("history").size()).isEqualTo(1);
        assertThat(employee.json("GET", order, null, 200).at("/order/finance/margin").decimalValue()).isEqualByComparingTo("400000.00");
    }

    @Test
    void resetsCredentialsAndRevokesExistingSession() throws Exception {
        Session admin = new Session("admin@demo.example");
        admin.login("Admin-demo-7891", 204);
        Session employee = register("EMPLOYEE", null);
        long accountId = employee.json("GET", "/api/account", null, 200).get("id").asLong();
        String temporary = admin.json("POST", "/api/admin/accounts/" + accountId + "/reset-password", null, 200)
                .get("temporaryPassword").asText();
        employee.json("GET", "/api/account", null, 401);
        employee.login(PASSWORD, 401);
        employee.login(temporary, 204);
        employee.json("GET", "/api/companies", null, 403);
        employee.json("POST", "/api/account/password", Map.of("oldPassword", temporary, "newPassword", "New-demo-8824"), 204);
        employee.login("New-demo-8824", 204);
        employee.json("PATCH", "/api/account", Map.of("fullName", "Новое имя"), 204);
        assertThat(employee.json("GET", "/api/account", null, 200).get("fullName").asText()).isEqualTo("Новое имя");
        employee.json("DELETE", "/api/account", null, 204);
        employee.login("New-demo-8824", 401);
        admin.json("POST", "/api/admin/accounts/" + accountId + "/restore", null, 204);
        employee.login("New-demo-8824", 204);
    }

    @Test
    void appliesCompanyLimitsAndRestrictsArchiveAndRestore() throws Exception {
        Session owner = register("OWNER", "Первая компания владельца");
        Session admin = new Session("admin@demo.example");
        admin.login("Admin-demo-7891", 204);
        long ownerId = owner.json("GET", "/api/account", null, 200).get("id").asLong();
        String first = companyPath(owner);
        owner.json("POST", "/api/companies", Map.of("name", "Вторая"), 409);
        admin.json("PUT", "/api/admin/accounts/" + ownerId + "/company-limit", Map.of("limit", 2), 204);
        owner.json("POST", "/api/companies", Map.of("name", "Вторая"), 201);
        assertThat(owner.json("GET", "/api/companies", null, 200).size()).isEqualTo(2);
        owner.json("PUT", first + "/bic", Map.of("bic", "HSBKKZKX"), 204);
        admin.json("DELETE", first, null, 403);
        owner.json("DELETE", first, null, 204);
        owner.json("POST", first + "/restore", null, 403);
        admin.json("POST", first + "/restore", null, 204);
        assertThat(owner.json("GET", "/api/companies", null, 200).toString()).contains("HSBKKZKX");
    }

    @Test
    void purgesOnlyConfirmedTestCompanyAndPreservesSharedAccounts() throws Exception {
        String testName = "Тест удаления компании";
        Session owner = register("OWNER", testName);
        Session otherOwner = register("OWNER", "Рабочая компания");
        Session worker = register("EMPLOYEE", null);
        Session admin = invitationAdmin();
        String company = companyPath(owner);
        String otherCompany = companyPath(otherOwner);
        long companyId = Long.parseLong(company.substring(company.lastIndexOf('/') + 1));
        String order = createOrderForExport(owner, company);
        long orderId = owner.json("GET", order, null, 200).at("/order/id").asLong();
        long tripId = owner.json("POST", order + "/trips", trip("Алматы", "Астана", 80000), 201).at("/trips/0/id").asLong();
        String otherOrder = createOrderForExport(otherOwner, otherCompany);
        for (String path : List.of(company, otherCompany)) {
            long role = admin.json("GET", path + "/roles", null, 200).get(0).get("id").asLong();
            admin.json("PUT", path + "/members", Map.of("email", worker.email, "roleId", role), 204);
        }
        owner.json("PUT", order + "/delegations", Map.of("email", worker.email, "hours", 24), 204);
        owner.json("POST", company + "/legal-entities", Map.of("name", "Учебный плательщик"), 201);
        long payer = owner.json("GET", company + "/legal-entities", null, 200).get(0).get("id").asLong();
        owner.json("PUT", order + "/trips/" + tripId + "/payment-plan", Map.of("payerId", payer), 200);
        owner.json("POST", company + "/directory", Map.of("kind", "CLIENT", "legalName", "Учебный клиент", "taxId", "012345678901"), 201);
        String settlement = order + "/trips/" + tripId + "/settlement";
        owner.json("POST", settlement + "/adjustments", Map.of("category", "DOWNTIME", "customerAmount", 5000,
                "carrierAmount", 1000, "explanation", "Тестовая доплата"), 201);
        owner.json("POST", settlement + "/payments", Map.of("direction", "CARRIER", "amount", 100, "currency", "KZT"), 201);
        db.sql("INSERT INTO signed_order_documents (company_id, order_id, pdf) VALUES (?, ?, ?)")
                .params(companyId, orderId, new byte[]{1, 2, 3}).update();
        String replacement = createOrderForExport(owner, company);
        long replacementId = owner.json("GET", replacement, null, 200).at("/order/id").asLong();
        db.sql("UPDATE transport_orders SET replaces_order_id = ? WHERE company_id = ? AND id = ?")
                .params(orderId, companyId, replacementId).update();

        owner.json("PUT", company + "/test-classification", Map.of("testCompany", true), 403);
        admin.json("POST", company + "/purge-test", Map.of("name", testName), 409);
        admin.json("PUT", company + "/test-classification", Map.of("testCompany", true), 204);
        owner.json("POST", company + "/purge-test", Map.of("name", testName), 403);
        admin.json("POST", company + "/purge-test", Map.of("name", "Неверное название"), 400);
        owner.json("GET", order, null, 200);
        owner.json("DELETE", company, null, 204);
        admin.json("POST", company + "/purge-test", Map.of("name", testName), 204);
        admin.json("POST", company + "/restore", null, 404);
        admin.json("POST", otherCompany + "/purge-test", Map.of("name", "Рабочая компания"), 409);
        admin.json("GET", otherOrder, null, 200);
        owner.json("GET", "/api/account", null, 200);
        var companies = worker.json("GET", "/api/companies", null, 200);
        assertThat(companies.size()).isEqualTo(1);
        assertThat(companies.get(0).get("name").asText()).isEqualTo("Рабочая компания");
        assertThat(db.sql("SELECT COUNT(*) FROM trip_payments WHERE trip_id = ?").param(tripId).query(Long.class).single()).isZero();
        assertThat(db.sql("SELECT COUNT(*) FROM trip_adjustments WHERE trip_id = ?").param(tripId).query(Long.class).single()).isZero();
    }

    @Test
    void showsDomesticRatesWithoutVatAndDisablesSignedPdfUpload() throws Exception {
        Session owner = register("OWNER", "Документы и ставки");
        String company = companyPath(owner);
        var detail = owner.json("POST", company + "/orders", Map.of("client", "Клиент", "origin", "Алматы",
                "destination", "Астана", "cargo", "Паллеты", "loadDate", "2026-12-10", "deliveryDate", "2026-12-12",
                "income", 116000, "domestic", true, "vatIncluded", true, "vatPercent", 16), 201);
        String order = company + "/orders/" + detail.at("/order/id").asLong();
        var trip = new java.util.HashMap<>(trip("Алматы", "Астана", 92800));
        trip.put("vatIncluded", true);
        detail = owner.json("POST", order + "/trips", trip, 201);
        assertThat(detail.at("/order/finance/incomeWithoutVat").decimalValue()).isEqualByComparingTo("100000");
        assertThat(detail.at("/order/finance/expenses").decimalValue()).isEqualByComparingTo("80000");
        long tripId = detail.at("/trips/0/id").asLong();
        trip.put("driver", "Новый водитель");
        detail = owner.json("PUT", order + "/trips/" + tripId, trip, 200);
        assertThat(detail.at("/trips/0/driver").asText()).isEqualTo("Новый водитель");
        String multipart = "--test\r\nContent-Disposition: form-data; name=\"pdf\"; filename=\"signed.pdf\"\r\n"
                + "Content-Type: application/pdf\r\n\r\n%PDF-1.7\r\n--test--\r\n";
        owner.json("PATCH", order + "/status", Map.of("status", "CONFIRMED"), 200);
        owner.send("PUT", order + "/signed-pdf", "multipart/form-data; boundary=test", multipart, 405);
        assertThat(owner.json("GET", order, null, 200).get("signedPdf").asBoolean()).isFalse();
    }

    @Test
    void capsActiveSessionsPerAccount() throws Exception {
        Session account = register("EMPLOYEE", null);
        HttpClient client = HttpClient.newHttpClient();
        Session firstTab = null;
        for (int i = 0; i < 19; i++) {
            var tab = new Session(account.email, client, true);
            tab.login(PASSWORD, 204);
            if (i == 0) firstTab = tab;
        }
        var extra = new Session(account.email, client, true);
        extra.login(PASSWORD, 409);
        extra.json("GET", "/api/account", null, 401);
        firstTab.json("POST", "/api/auth/logout", null, 204);
        extra.login(PASSWORD, 204);
    }

    @Test
    void keepsTwoTabSessionsIndependent() throws Exception {
        Session owner = register("OWNER", "Отдельный сеанс");
        Session worker = register("EMPLOYEE", null);
        var browser = HttpClient.newBuilder().cookieHandler(new CookieManager()).build();
        Session firstTab = new Session(owner.email, browser, true);
        Session secondTab = new Session(worker.email, browser, true);
        firstTab.login(PASSWORD, 204);
        secondTab.login(PASSWORD, 204);
        assertThat(firstTab.json("GET", "/api/account", null, 200).get("email").asText()).isEqualTo(owner.email);
        assertThat(secondTab.json("GET", "/api/account", null, 200).get("email").asText()).isEqualTo(worker.email);
        firstTab.json("POST", "/api/auth/logout", null, 204);
        firstTab.json("GET", "/api/account", null, 401);
        secondTab.json("GET", "/api/account", null, 200);
    }

    @Test
    void exportsThreeTransportDocumentsAsPdf() throws Exception {
        Session owner = register("OWNER", "Учебная логистика");
        String company = companyPath(owner);
        var order = owner.json("POST", company + "/orders", Map.of("client", "Учебный покупатель", "origin", "Алматы",
                "destination", "Астана", "cargo", "Паллеты", "loadDate", "2027-01-03", "deliveryDate", "2027-01-05",
                "income", 100000), 201);
        String route = company + "/orders/" + order.at("/order/id").asLong();
        long tripId = owner.json("POST", route + "/trips", trip("Алматы", "Астана", 80000), 201).at("/trips/0/id").asLong();
        Map<String, String> titles = Map.of("INVOICE", "Счёт на оплату", "REQUEST", "Договор-заявка на перевозку груза", "RETURN", "Возврат поставщику");
        var output = java.nio.file.Files.createDirectories(java.nio.file.Path.of("target", "pdf-preview"));
        for (var entry : titles.entrySet()) {
            var input = Map.of("kind", entry.getKey(), "number", "УЧ-001", "date", "2027-01-01", "companyName", "Учебная логистика",
                    "tripId", tripId, "quantity", 2, "unit", "шт.", "unitPrice", 12000, "terms", "Оплата по согласованному сроку.");
            byte[] data = owner.pdf(route + "/documents", input);
            try (var pdf = org.apache.pdfbox.Loader.loadPDF(data)) {
                String contents = new org.apache.pdfbox.text.PDFTextStripper().getText(pdf);
                assertThat(contents).contains(entry.getValue(), "Учебная логистика", "Подписи сторон");
                assertThat(pdf.getNumberOfPages()).isEqualTo(1);
                java.nio.file.Files.write(output.resolve(entry.getKey() + ".pdf"), data);
                var image = new org.apache.pdfbox.rendering.PDFRenderer(pdf).renderImageWithDPI(0, 100);
                javax.imageio.ImageIO.write(image, "png", output.resolve(entry.getKey() + ".png").toFile());
            }
        }
    }

    @Test
    void downloadsFilledWordFormsWithCompanyAndFinancePermissions() throws Exception {
        Session owner = register("OWNER", "Учебная логистика Word");
        Session outsider = register("OWNER", "Чужая организация");
        Session manager = register("EMPLOYEE", null);
        Session reader = register("EMPLOYEE", null);
        Session admin = new Session("admin@demo.example");
        admin.login("Admin-demo-7891", 204);
        String company = companyPath(owner);
        long managerRole = owner.json("GET", company + "/roles", null, 200).get(0).get("id").asLong();
        owner.json("PUT", company + "/members", Map.of("email", manager.email, "roleId", managerRole), 204);
        owner.json("POST", company + "/roles",
                Map.of("name", "Просмотр", "permissions", List.of("ORDERS_READ", "ORDERS_ALL")), 201);
        long readerRole = java.util.stream.StreamSupport.stream(owner.json("GET", company + "/roles", null, 200).spliterator(), false)
                .filter(role -> role.get("name").asText().equals("Просмотр")).findFirst().orElseThrow().get("id").asLong();
        owner.json("PUT", company + "/members", Map.of("email", reader.email, "roleId", readerRole), 204);
        var order = manager.json("POST", company + "/orders", Map.of("client", "Учебный покупатель", "origin", "Алматы",
                "destination", "Астана", "cargo", "Паллеты", "loadDate", "2027-01-03", "deliveryDate", "2027-01-05",
                "income", 116000, "domestic", true, "vatIncluded", true, "vatPercent", 16), 201);
        String route = company + "/orders/" + order.at("/order/id").asLong();
        long tripId = manager.json("POST", route + "/trips", trip("Алматы", "Астана", 80000), 201).at("/trips/0/id").asLong();
        String path = route + "/documents/word";
        String docx = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
        var base = Map.of("kind", "INVOICE", "number", "УЧ-001", "date", "2027-01-01", "companyName", "Учебная логистика");
        reader.json("GET", route, null, 200);
        reader.binary(path, base, 403, docx);
        outsider.binary(path, base, 404, docx);
        manager.binary(path, Map.of("kind", "REQUEST", "number", "УЧ-001", "date", "2027-01-01", "companyName", "Учебная логистика"), 400, docx);
        var output = java.nio.file.Files.createDirectories(java.nio.file.Path.of("target", "word-preview"));
        for (String kind : List.of("INVOICE", "REQUEST", "RETURN")) {
            var input = new java.util.HashMap<String, Object>(base);
            input.put("kind", kind);
            input.put("tripId", tripId);
            input.put("quantity", 2);
            input.put("unit", "шт.");
            input.put("unitPrice", 12000);
            input.put("terms", "Первое условие.\nВторое условие.");
            input.put("wordFields", Map.of("bic", "HSBKKZKX", "beneficiaryBank", "Учебный банк"));
            String[] expected = switch (kind) {
                case "INVOICE" -> new String[]{"Счёт на оплату", "Учебный покупатель", "116000,00", "16000,00", "HSBKKZKX"};
                case "REQUEST" -> new String[]{"Договор-заявка", "Алматы", "Астана", "80000,00", "Первое условие.", "Второе условие."};
                default -> new String[]{"Возврат поставщику", "Паллеты", "24000,00"};
            };
            byte[] data = (kind.equals("INVOICE") ? owner : kind.equals("REQUEST") ? manager : admin).binary(path, input, 200, docx);
            try (var document = new org.apache.poi.xwpf.usermodel.XWPFDocument(new java.io.ByteArrayInputStream(data));
                 var extractor = new org.apache.poi.xwpf.extractor.XWPFWordExtractor(document)) {
                assertThat(extractor.getText()).contains("УЧ-001", "Учебная логистика").contains(expected).doesNotContain("{{", "}}");
                java.nio.file.Files.write(output.resolve(kind + ".docx"), data);
            }
        }
        assertThat(manager.json("GET", route, null, 200).at("/order/documentsIssued").asBoolean()).isFalse();
    }

    @Test
    void exportsOnlyEligibleCarrierPaymentsForSelectedLegalEntities() throws Exception {
        Session owner = register("OWNER", "Платёжный реестр");
        Session outsider = register("OWNER", "Другая компания");
        String company = companyPath(owner);
        owner.json("POST", company + "/legal-entities", Map.of("name", "Учебное юрлицо"), 201);
        owner.json("POST", company + "/legal-entities", Map.of("name", "Запасное юрлицо"), 201);
        var entities = owner.json("GET", company + "/legal-entities", null, 200);
        long otherId = entities.get(0).get("id").asLong();
        long payerId = entities.get(1).get("id").asLong();
        String route = createOrderForExport(owner, company);
        long tripId = owner.json("POST", route + "/trips", trip("Алматы", "Астана", 80000), 201).at("/trips/0/id").asLong();
        String trip = route + "/trips/" + tripId;
        owner.json("PUT", trip + "/payment-plan", Map.of("payerId", payerId, "carrierAccount", "KZ001234567890123456",
                "carrierSwift", "HSBKKZKX", "paymentPlanKzt", "80250.50"), 200);
        owner.json("PUT", trip + "/tracking", Map.of("documentsReceived", "2027-01-05", "documentsSent", "2027-01-06",
                "carrierDueDate", "2027-01-12"), 200);
        String export = company + "/finance-register/export";
        assertThat(workbookRows(owner.binary(export, Map.of("payerIds", new long[0]), 200))).isZero();
        owner.json("PATCH", route + "/status", Map.of("status", "CLOSED"), 200);
        assertThat(workbookRows(owner.binary(export, Map.of("payerIds", new long[]{otherId}), 200))).isZero();
        assertThat(workbookRows(owner.binary(export, Map.of("payerIds", new long[0]), 200))).isEqualTo(1);
        outsider.binary(export, Map.of("payerIds", new long[0]), 404);
        byte[] file = owner.binary(export, Map.of("payerIds", new long[]{payerId}), 200);
        try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(file))) {
            var row = book.getSheetAt(0).getRow(1);
            assertThat(row.getCell(3).getStringCellValue()).isEqualTo("Учебное юрлицо");
            assertThat(row.getCell(5).getStringCellValue()).isEqualTo("KZ001234567890123456");
            assertThat(row.getCell(7).getNumericCellValue()).isEqualTo(80250.50);
            assertThat(row.getCell(8).getLocalDateTimeCellValue().toLocalDate()).isEqualTo(java.time.LocalDate.of(2027, 1, 12));
        }
        java.nio.file.Files.write(java.nio.file.Path.of("target", "payment-register-preview.xlsx"), file);
    }

    private String createOrderForExport(Session owner, String company) throws Exception {
        var order = owner.json("POST", company + "/orders", Map.of("client", "Учебный покупатель", "origin", "Алматы",
                "destination", "Астана", "cargo", "Паллеты", "loadDate", "2027-01-03", "deliveryDate", "2027-01-05",
                "income", 100000), 201);
        return company + "/orders/" + order.at("/order/id").asLong();
    }

    private static int workbookRows(byte[] data) throws Exception {
        try (var book = new org.apache.poi.xssf.usermodel.XSSFWorkbook(new java.io.ByteArrayInputStream(data))) {
            return book.getSheetAt(0).getLastRowNum();
        }
    }

    @Test
    void archivesCompanyAndRestoresCancelledOrderWithoutMixingCurrencies() throws Exception {
        Session owner = register("OWNER", "Архив тест");
        Session worker = register("EMPLOYEE", null);
        String company = companyPath(owner);
        long role = owner.json("GET", company + "/roles", null, 200).get(0).get("id").asLong();
        owner.json("PUT", company + "/members", Map.of("email", worker.email, "roleId", role), 204);
        owner.json("DELETE", company + "/roles/" + role, null, 409);
        worker.json("POST", "/api/companies", Map.of("name", "Запрещено"), 403);
        owner.json("POST", company + "/directory", Map.of("kind", "CLIENT", "legalName", "ТОО Проверка", "taxId", "012345678901"), 201);
        long client = owner.json("GET", company + "/directory?kind=CLIENT", null, 200).get(0).get("id").asLong();
        var fields = Map.of("client", "Черновик", "clientId", client, "origin", "Алматы", "destination", "Астана", "cargo", "Паллеты",
                "loadDate", "2027-01-03", "deliveryDate", "2027-01-05", "income", "500.21", "currency", "USD");
        var invalidOrder = new java.util.HashMap<>(fields);
        invalidOrder.put("clientId", -1L);
        owner.json("POST", company + "/orders", invalidOrder, 400);
        var order = owner.json("POST", company + "/orders", fields, 201);
        assertThat(order.at("/order/clientTaxId").asText()).isEqualTo("012345678901");
        String detail = company + "/orders/" + order.at("/order/id").asLong();
        worker.json("GET", detail, null, 404);
        var trip = new java.util.HashMap<>(trip("Алматы", "Астана", 80));
        trip.put("currency", "EUR");
        trip.put("vehicle", "А123bc");
        trip.put("routeDetails", "Заезд на склад");
        var invalidTrip = new java.util.HashMap<>(trip);
        invalidTrip.put("carrierId", -1L);
        owner.json("POST", detail + "/trips", invalidTrip, 400);
        var withTrip = owner.json("POST", detail + "/trips", trip, 201);
        assertThat(withTrip.at("/order/finance/margin").isNull()).isTrue();
        assertThat(withTrip.at("/trips/0/vehicle").asText()).isEqualTo("А123BC");
        long tripId = withTrip.at("/trips/0/id").asLong();
        String finance = detail + "/trips/" + tripId + "/finance";
        owner.json("PUT", finance, Map.of("fromCurrency", "EUR", "toCurrency", "USD",
                "exchangeSource", "Демо банк"), 400);
        owner.json("PUT", finance, Map.of("fromCurrency", "EUR", "toCurrency", "USD",
                "exchangeRecordedAt", "2027-01-05T14:30"), 400);
        owner.json("PUT", finance, Map.of("fromCurrency", "USD", "toCurrency", "EUR", "exchangeRate", "1.1234567891"), 409);
        owner.json("PUT", finance, Map.of("fromCurrency", "EUR", "toCurrency", "USD", "vatPercent", "100.0001"), 400);
        var rated = owner.json("PUT", finance, Map.of("fromCurrency", "EUR", "toCurrency", "USD", "exchangeRate", "1.1234567891",
                "exchangeSource", "Демо банк", "exchangeRecordedAt", "2027-01-05T14:30", "vatPercent", "16.1250", "incomeTaxPercent", "0"), 200);
        assertThat(rated.at("/tripFinance/0/exchangeRate").asText()).isEqualTo("1.1234567891");
        assertThat(rated.at("/order/finance/expenses").decimalValue()).isEqualByComparingTo("89.88");
        assertThat(rated.at("/order/finance/margin").decimalValue()).isEqualByComparingTo("410.33");
        owner.json("PUT", finance, Map.of("fromCurrency", "EUR", "toCurrency", "USD", "exchangeRate", "1.20",
                "exchangeSource", "Демо банк", "exchangeRecordedAt", "2027-01-05T14:30"), 409);
        assertThat(owner.json("GET", company + "/orders", null, 200).get(0).at("/finance/margin").decimalValue()).isEqualByComparingTo("410.33");
        var tracked = owner.json("PUT", detail + "/trips/" + tripId + "/tracking",
                Map.of("documentsReceived", "2027-01-05", "carrierBankDays", 5, "carrierPaid", true), 200);
        assertThat(tracked.at("/tracking/0/carrierPaid").asBoolean()).isTrue();
        var register = owner.json("GET", company + "/finance-register", null, 200);
        assertThat(register.get(0).get("tripId").asLong()).isEqualTo(tripId);
        assertThat(register.get(0).get("carrierPaid").asBoolean()).isTrue();
        worker.json("GET", company + "/finance-register", null, 403);
        owner.json("PATCH", detail + "/status", Map.of("status", "DELIVERED"), 200);
        owner.json("PATCH", detail + "/status", Map.of("status", "CANCELLED", "reason", "Проверка отмены"), 200);
        assertThat(owner.json("POST", detail + "/cancellation/confirm", null, 200).at("/order/status").asText()).isEqualTo("CANCELLED");
        assertThat(owner.json("DELETE", detail + "/cancellation", null, 200).at("/order/status").asText()).isEqualTo("DELIVERED");
        owner.json("DELETE", company + "/members/" + worker.json("GET", "/api/account", null, 200).get("id").asLong(), null, 204);
        owner.json("DELETE", company + "/roles/" + role, null, 204);
        owner.json("DELETE", company, null, 204);
        owner.json("GET", detail, null, 404);
        owner.json("POST", "/api/companies", Map.of("name", "После архива"), 201);
        assertThat(owner.json("GET", "/api/companies", null, 200).size()).isEqualTo(1);
    }

    private Session register(String type, String company) throws Exception {
        return register(new Session(UUID.randomUUID() + "@demo.example"), type, company);
    }

    private Session register(Session session, String type, String company) throws Exception {
        Map<String, String> input = new java.util.HashMap<>(Map.of("email", session.email, "fullName", "Тестовый пользователь",
                "password", PASSWORD, "type", type, "invitationCode", invite(session.email, type)));
        if (company != null) input.put("companyName", company);
        session.json("POST", "/api/auth/register", input, 201);
        session.login(PASSWORD, 204);
        return session;
    }

    private String invite(String email, String type) throws Exception {
        return invitationAdmin().json("POST", "/api/admin/invitations", Map.of("email", email, "type", type), 201).get("code").asText();
    }

    private Session invitationAdmin() throws Exception {
        if (inviter == null) {
            inviter = new Session("admin@demo.example");
            inviter.login("Admin-demo-7891", 204);
        }
        return inviter;
    }

    private String companyPath(Session owner) throws Exception {
        return "/api/companies/" + owner.json("GET", "/api/companies", null, 200).get(0).get("id").asLong();
    }

    @Test
    void settlesAdvanceAndProfitAndRequiresApprovalForReplacingIssuedOrder() throws Exception {
        Session owner = register("OWNER", "Согласование рейса");
        Session employee = register("EMPLOYEE", null);
        Session substitute = register("EMPLOYEE", null);
        String company = companyPath(owner);
        long role = owner.json("GET", company + "/roles", null, 200).get(0).get("id").asLong();
        for (Session worker : List.of(employee, substitute)) owner.json("PUT", company + "/members", Map.of("email", worker.email, "roleId", role), 204);
        String route = createOrderForExport(employee, company);
        long tripId = employee.json("POST", route + "/trips", trip("Алматы", "Астана", 80000), 201).at("/trips/0/id").asLong();
        String trip = route + "/trips/" + tripId;
        String settlement = trip + "/settlement";
        employee.json("PUT", trip + "/finance", Map.of("fromCurrency", "KZT", "toCurrency", "KZT", "domestic", false, "incomeTaxPercent", 20), 200);
        employee.json("POST", settlement + "/adjustments", Map.of("category", "DOWNTIME", "customerAmount", 5000,
                "carrierAmount", 1000, "explanation", "Дополнительное ожидание"), 201);
        employee.json("POST", settlement + "/payments", Map.of("direction", "CARRIER", "amount", 100, "currency", "USD", "kztPerUnit", 500), 400);
        employee.json("POST", settlement + "/payments", Map.of("direction", "CARRIER", "amount", 100, "currency", "USD", "kztPerUnit", 500, "paidOn", "2027-01-05"), 201);
        var summary = employee.json("GET", settlement, null, 200);
        assertThat(summary.at("/carrier/paid").decimalValue()).isEqualByComparingTo("50000");
        assertThat(summary.at("/carrier/remaining").decimalValue()).isEqualByComparingTo("31000");
        assertThat(summary.at("/profit/net").decimalValue()).isEqualByComparingTo("19200");
        substitute.json("GET", route, null, 404);
        employee.json("PUT", route + "/delegations", Map.of("email", substitute.email, "hours", 24), 204);
        assertThat(substitute.json("GET", company + "/orders", null, 200).size()).isEqualTo(1);
        substitute.json("GET", route, null, 200);
        var delegated = employee.json("GET", route + "/delegations", null, 200);
        employee.json("DELETE", route + "/delegations/" + delegated.get(0).get("accountId").asLong(), null, 204);
        substitute.json("GET", route, null, 404);
        employee.json("PUT", trip + "/tracking", Map.of("documentsReceived", "2027-01-05", "documentsSent", "2027-01-06"), 200);
        employee.json("PATCH", route + "/status", Map.of("status", "CLOSED"), 200);
        var now = java.time.LocalDate.now();
        var period = owner.json("GET", company + "/finance-register/period?from=" + now.minusDays(1) + "&to=" + now.plusDays(1), null, 200);
        assertThat(period.get(0).at("/net").decimalValue()).isEqualByComparingTo("19200");
        var invoice = Map.of("kind", "INVOICE", "number", "УЧ-002", "date", "2027-01-01", "companyName", "Учебная компания");
        employee.pdf(route + "/documents", invoice);
        var replacement = employee.json("POST", route + "/replacement", Map.of("reason", "Изменилась ставка"), 201);
        String newRoute = company + "/orders/" + replacement.at("/order/id").asLong();
        employee.binary(newRoute + "/documents", invoice, 409);
        employee.json("POST", route + "/cancellation/confirm", null, 403);
        owner.json("POST", route + "/cancellation/confirm", null, 200);
        employee.pdf(newRoute + "/documents", invoice);
    }

    @Test
    void extractsIncludedVatAndLeavesLossWithoutIncomeTax() {
        var internal = Settlements.profit(new java.math.BigDecimal("116000"), new java.math.BigDecimal("0"), true, true, false,
                new java.math.BigDecimal("16"), new java.math.BigDecimal("20"), Orders.Currency.KZT);
        assertThat(internal.vat()).isEqualByComparingTo("16000");
        assertThat(internal.net()).isEqualByComparingTo("80000");
        var loss = Settlements.profit(new java.math.BigDecimal("10000"), new java.math.BigDecimal("20000"), false, false, false,
                null, new java.math.BigDecimal("20"), Orders.Currency.KZT);
        assertThat(loss.incomeTax()).isEqualByComparingTo("0");
        assertThat(loss.net()).isEqualByComparingTo("-10000");
    }

    private Map<String, Object> trip(String origin, String destination, int cost) {
        return Map.of("origin", origin, "destination", destination, "carrier", "Демо-перевозчик", "driver", "Водитель", "vehicle", "012 АА 01", "cost", cost);
    }

    private class Session {
        final String email;
        final HttpClient client;
        final boolean tab;
        String sessionId = "-";
        String loginRetryAfter;

        Session(String email) { this(email, HttpClient.newBuilder().cookieHandler(new CookieManager()).build(), false); }

        Session(String email, HttpClient client, boolean tab) { this.email = email; this.client = client; this.tab = tab; }

        void login(String password, int expected) throws Exception {
            send("POST", "/api/auth/login", "application/x-www-form-urlencoded",
                    "email=" + URLEncoder.encode(email, StandardCharsets.UTF_8) + "&password=" + URLEncoder.encode(password, StandardCharsets.UTF_8), expected);
        }

        JsonNode json(String method, String path, Object body, int expected) throws Exception {
            return send(method, path, "application/json", body == null ? null : json.writeValueAsString(body), expected);
        }

        byte[] pdf(String path, Object input) throws Exception {
            return binary(path, input, 200, "application/pdf");
        }

        byte[] binary(String path, Object input, int status) throws Exception {
            return binary(path, input, status, "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
        }

        private byte[] binary(String path, Object input, int status, String mediaType) throws Exception {
            var token = json("GET", "/api/auth/csrf", null, 200);
            var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
                    .header(token.get("header").asText(), token.get("token").asText()).header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(input)));
            var response = client.send(builder.build(), HttpResponse.BodyHandlers.ofByteArray());
            assertThat(response.statusCode()).as("%s: %s", path, status == 200 ? "" : new String(response.body(), StandardCharsets.UTF_8)).isEqualTo(status);
            if (status == 200) assertThat(response.headers().firstValue("Content-Type").orElse("")).contains(mediaType);
            return response.body();
        }

        JsonNode send(String method, String path, String contentType, String body, int expected) throws Exception {
            var builder = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
            if (!method.equals("GET")) {
                var token = json("GET", "/api/auth/csrf", null, 200);
                builder.header(token.get("header").asText(), token.get("token").asText());
            }
            if (tab) builder.header("X-Tab-Session", sessionId);
            if (body != null) builder.header("Content-Type", contentType);
            var response = client.send(builder.method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(body)).build(), HttpResponse.BodyHandlers.ofString());
            if (path.equals("/api/auth/login")) loginRetryAfter = response.headers().firstValue("Retry-After").orElse(null);
            if (tab) response.headers().firstValue("X-Tab-Session").ifPresent(id -> sessionId = id.isEmpty() ? "-" : id);
            assertThat(response.statusCode()).as("%s %s: %s", method, path, response.body()).isEqualTo(expected);
            return response.body().isEmpty() ? null : json.readTree(response.body());
        }
    }
}
