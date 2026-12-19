# Структура и архитектура Logistic Only

## Где основной код

- [LogisticOnlyApplication.java](../src/main/java/kz/logisticonly/LogisticOnlyApplication.java) — точка входа. Метод `main` запускает Spring Boot.
- [Orders.java](../src/main/java/kz/logisticonly/Orders.java) — основная серверная логика заказов и рейсов. HTTP-запросы к ней принимает [OrderApi.java](../src/main/java/kz/logisticonly/OrderApi.java).
- [app.js](../src/main/resources/static/app.js) — основной код интерфейса. Здесь находятся экраны, формы, обработчики действий и запросы к серверу.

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
        app.js            Экраны, формы и вызовы API
      db/migration/       SQL-миграции Flyway
  test/
    java/kz/logisticonly/  Интеграционные тесты
docs/                     Гайд и описание архитектуры
target/                   Результаты сборки Maven
.local-tools/             Локальные инструменты, база, журналы и резервные копии
```

## Серверные файлы по функциям

Все файлы таблицы лежат в `src/main/java/kz/logisticonly/`.

| Функция | Файлы |
| --- | --- |
| Приглашения, регистрация, профили, создание администраторов и восстановление доступа | [AccountApi.java](../src/main/java/kz/logisticonly/AccountApi.java), [Accounts.java](../src/main/java/kz/logisticonly/Accounts.java), [Invitations.java](../src/main/java/kz/logisticonly/Invitations.java) |
| Вход, ограничение попыток и независимые сессии вкладок | [SecurityConfig.java](../src/main/java/kz/logisticonly/SecurityConfig.java), [LoginAttempts.java](../src/main/java/kz/logisticonly/LoginAttempts.java), [TabSessions.java](../src/main/java/kz/logisticonly/TabSessions.java) |
| Компании, участники, роли и проверка разрешений | [CompanyApi.java](../src/main/java/kz/logisticonly/CompanyApi.java), [Companies.java](../src/main/java/kz/logisticonly/Companies.java) |
| Заказы, рейсы, статусы, закрытие, отмена и замена заказа | [OrderApi.java](../src/main/java/kz/logisticonly/OrderApi.java), [Orders.java](../src/main/java/kz/logisticonly/Orders.java) |
| Временный доступ коллеги к заказу | [Delegations.java](../src/main/java/kz/logisticonly/Delegations.java) |
| Справочники заказчиков и перевозчиков, реквизиты юрлиц | [DirectoryApi.java](../src/main/java/kz/logisticonly/DirectoryApi.java), [LegalEntities.java](../src/main/java/kz/logisticonly/LegalEntities.java) |
| Частичные оплаты, пересчёт в тенге, доплаты и чистая прибыль | [Settlements.java](../src/main/java/kz/logisticonly/Settlements.java) |
| Реестр финдиректора, аналитика за период и Excel через Apache POI | [FinanceRegister.java](../src/main/java/kz/logisticonly/FinanceRegister.java) |
| Выгрузка счёта, заявки и возврата в Word по шаблонам через Apache POI | [WordDocuments.java](../src/main/java/kz/logisticonly/WordDocuments.java), [шаблоны](../src/main/resources/templates/transport) |
| Совместимость с прежним API выпуска PDF | [TransportDocuments.java](../src/main/java/kz/logisticonly/TransportDocuments.java) |
| Ошибки API и преобразование их в HTTP-ответы | [ApiException.java](../src/main/java/kz/logisticonly/ApiException.java) |

## База, тесты и запуск

- [SQL-миграции Flyway](../src/main/resources/db/migration) описывают схему базы. `V1` создаёт основные таблицы, `V2–V5` добавляют изменения рабочего кабинета, справочники, отслеживание рейсов и финансы. `V6` добавляет расчёты и процессы по заказам, `V7` — реквизиты и роли. [Java-миграция V8](../src/main/java/db/migration/V8__company_limits_and_documents.java) вводит лимиты компаний, БИК, тип перевозки, НДС заказа и хранение подписанных PDF.
- [OrderWorkflowTest.java](../src/test/java/kz/logisticonly/OrderWorkflowTest.java) проверяет работу через HTTP. По умолчанию тесты используют отдельную H2, запуск на тестовой MySQL описан в [гайде](guide.md).
- [pom.xml](../pom.xml) задаёт версию Java, зависимости и сборку Maven. Команда `mvn package` создаёт запускаемый JAR в `target/`.
- [Dockerfile](../Dockerfile) описывает образ приложения, [compose.yaml](../compose.yaml) запускает приложение и MySQL, а [.env.example](../.env.example) перечисляет переменные окружения для Docker.
- [start-local.ps1](../start-local.ps1) запускает приложение и MySQL на подготовленном ноутбуке. Ngrok работает отдельно и проксирует запросы к порту 8080.
- [README.md](../README.md) содержит быстрый старт. [guide.md](guide.md) описывает настройку, работу с приложением и запуск проверок. Папки `.local-tools/` и `target/` исключены из Git.
