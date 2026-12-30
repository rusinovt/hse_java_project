# Структура и архитектура Logistic Only

## Где основной код

- [LogisticOnlyApplication.java](../src/main/java/kz/logisticonly/LogisticOnlyApplication.java) — точка входа. Метод `main` запускает Spring Boot.
- [Orders.java](../src/main/java/kz/logisticonly/order/Orders.java) — проверки доступа и общие операции с заказами. HTTP-запросы на создание и изменение заказа принимает [OrderApi.java](../src/main/java/kz/logisticonly/order/OrderApi.java).
- [app.js](../src/main/resources/static/app.js) — запуск интерфейса и общие обработчики событий. Экраны и формы лежат в [static/js](../src/main/resources/static/js/).

## Как работает приложение

Spring Boot раздаёт HTML, CSS и JavaScript, а также обслуживает REST API. Например, при сохранении рейса браузер отправляет JSON в API компании. Java-код проверяет сессию, права пользователя и данные рейса, затем сохраняет изменения в MySQL через JDBC. По ответу сервера интерфейс обновляет карточку.

Компании используют одну базу MySQL. При работе с данными сервер определяет компанию по идентификатору в запросе и проверяет доступ к ней. Сессия вкладки хранится в браузерном `sessionStorage`, её идентификатор передаётся в заголовке `X-Tab-Session`.

## Карта папок

```text
src/
  main/
    java/kz/logisticonly/  Серверный код Java
    resources/
      application.yml     Настройки Spring Boot и подключения к базе
      static/             Интерфейс браузера
        index.html        Входная страница
        style.css         Внешний вид и адаптивная раскладка
        app.js            Запуск интерфейса
        js/               Экраны, формы и вызовы API
      db/migration/       SQL-миграции Flyway
  test/
    java/kz/logisticonly/  Интеграционные тесты
docs/                     Гайд и описание архитектуры
target/                   Результаты сборки Maven
.local-tools/             Локальные инструменты, база, журналы и резервные копии
```

## Как найти нужный код

Путь запроса на примере добавления рейса

1. В `static/js/tripForm.js` логист заполняет форму. Функция `request` из `core.js` отправляет данные.
2. В пакете `order` метод `TripApi.addTrip` принимает запрос. Формат полей задан в `OrderRequests.TripInput`.
3. `SaveTrip` проверяет права через `Orders` и `Companies`, сохраняет рейс и добавляет событие в историю в одной транзакции.
4. `OrderRepository` читает данные карточки. `MarginCalculator` рассчитывает маржу. В браузере результат показывает `detail.js`.

Внутри пакетов классы разделены по задачам. Репозитории и класс `OrderPersistence` выполняют SQL, привязывают параметры и читают результаты. Сервисы работают с готовыми записями, проверяют права и управляют транзакциями. Flyway отвечает за изменения схемы.

| Пакет | Где искать |
| --- | --- |
| `order` | `SaveOrder`, `SaveTrip`, `RemoveTrip`, `TrackTrip`, `ChangeStatus`, `CancelOrder`, `ReplaceOrder` |
| `order` | `TripFinanceApi`, `SavePaymentPlan`, `SaveTripFinance`, `ExchangeRateValidator` |
| `company` | `Companies` проверяет доступ, `CompanyOwnership` управляет владельцами и лимитами, `CompanyArchive` отвечает за архив, `RoleService` управляет ролями |
| `finance` | `PeriodReport` считает итоги, `PeriodWorkbook` и `PaymentWorkbook` формируют Excel |
| `document` | `WordDocuments` собирает значения, `WordTemplate` подставляет их в файл, `TransportPdfRenderer` и `PdfForm` формируют PDF |
| `notification` | `Notifications` принимает запрос, `NotificationService` проверяет получателей, `NotificationRepository` выполняет SQL |

## Серверные файлы по функциям

Все файлы таблицы лежат в `src/main/java/kz/logisticonly/`.

| Функция | Файлы |
| --- | --- |
| Приглашения, регистрация, профили, создание администраторов и восстановление доступа | [AccountApi.java](../src/main/java/kz/logisticonly/account/AccountApi.java), [Accounts.java](../src/main/java/kz/logisticonly/account/Accounts.java), [Invitations.java](../src/main/java/kz/logisticonly/account/Invitations.java) |
| Вход, ограничение попыток и независимые сессии вкладок | [SecurityConfig.java](../src/main/java/kz/logisticonly/security/SecurityConfig.java), [LoginAttempts.java](../src/main/java/kz/logisticonly/security/LoginAttempts.java), [TabSessions.java](../src/main/java/kz/logisticonly/security/TabSessions.java) |
| Компании, участники, роли и проверка разрешений | [CompanyApi.java](../src/main/java/kz/logisticonly/company/CompanyApi.java), [Companies.java](../src/main/java/kz/logisticonly/company/Companies.java) |
| Заказы, рейсы, статусы, закрытие, отмена и замена заказа | [OrderApi.java](../src/main/java/kz/logisticonly/order/OrderApi.java), [Orders.java](../src/main/java/kz/logisticonly/order/Orders.java) |
| Временный доступ коллеги к заказу | [Delegations.java](../src/main/java/kz/logisticonly/order/Delegations.java) |
| Справочники заказчиков и перевозчиков, реквизиты юрлиц | [DirectoryApi.java](../src/main/java/kz/logisticonly/directory/DirectoryApi.java), [LegalEntities.java](../src/main/java/kz/logisticonly/directory/LegalEntities.java) |
| Частичные оплаты, пересчёт в тенге, доплаты и чистая прибыль | [Settlements.java](../src/main/java/kz/logisticonly/finance/Settlements.java) |
| Реестр финдиректора, аналитика за период и Excel через Apache POI | [FinanceRegister.java](../src/main/java/kz/logisticonly/finance/FinanceRegister.java) |
| Выгрузка счёта, заявки и возврата в Word по шаблонам через Apache POI | [WordDocuments.java](../src/main/java/kz/logisticonly/document/WordDocuments.java), [шаблоны](../src/main/resources/templates/transport) |
| Совместимость с прежним API выпуска PDF | [TransportDocuments.java](../src/main/java/kz/logisticonly/document/TransportDocuments.java) |
| Ошибки API и преобразование их в HTTP-ответы | [ApiException.java](../src/main/java/kz/logisticonly/common/ApiException.java) |

## База, тесты и запуск

- [SQL-миграции Flyway](../src/main/resources/db/migration) описывают схему базы. `V1` создаёт основные таблицы, `V2–V5` добавляют изменения рабочего кабинета, справочники, отслеживание рейсов и финансы. `V6` добавляет расчёты и процессы по заказам, `V7` — реквизиты и роли. [Java-миграция V8](../src/main/java/db/migration/V8__company_limits_and_documents.java) вводит лимиты компаний, БИК, тип перевозки, НДС заказа и хранение подписанных PDF.
- [OrderWorkflowTest.java](../src/test/java/kz/logisticonly/OrderWorkflowTest.java) проверяет работу через HTTP. По умолчанию тесты используют отдельную H2, запуск на тестовой MySQL описан в [гайде](guide.md).
- [pom.xml](../pom.xml) задаёт версию Java, зависимости и сборку Maven. Команда `mvn package` создаёт запускаемый JAR в `target/`.
- [Dockerfile](../Dockerfile) описывает образ приложения, [compose.yaml](../compose.yaml) запускает приложение и MySQL, а [.env.example](../.env.example) перечисляет переменные окружения для Docker.
- [start-local.ps1](../start-local.ps1) запускает приложение и MySQL на подготовленном ноутбуке. Ngrok работает отдельно и проксирует запросы к порту 8080.
- [README.md](../README.md) содержит быстрый старт. [guide.md](guide.md) описывает настройку, работу с приложением и запуск проверок. Папки `.local-tools/` и `target/` исключены из Git.
