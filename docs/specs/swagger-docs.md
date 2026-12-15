# Swagger/OpenAPI для всех сервисов

## Цель и границы

Добавить интерактивную Swagger UI и генерируемое OpenAPI-описание фактически реализованных HTTP API в `auth-service`, `monitoring-service`, `ecology-service`, `api-gateway`. Операции, схемы DTO, ограничения, успешные ответы и применимые ошибки описываются на русском. Источник истины — действующие контроллеры, DTO, валидаторы и security-конфигурации из `origin/main` (`f3cf152`). Поведение бизнес API, роли, форматы ответов, коды HTTP и БД не меняются.

ASSUMPTION: документация включена по умолчанию для локальной разработки; в окружении её можно полностью отключить через `API_DOCS_ENABLED=false`. Это соответствует запросу подключить Swagger для каждого сервиса.

## Технологическое решение

- Единая версия `org.springdoc`: `2.10.2`, управляется свойством родительского `pom.xml`. Совместимость с Boot `3.5.x` подтверждена [официальной документацией springdoc v2](https://springdoc.org/v2/#what-is-the-compatibility-matrix-of-springdoc-openapi-with-spring-boot).
- MVC-сервисы используют `springdoc-openapi-starter-webmvc-ui`; реактивный gateway — `springdoc-openapi-starter-webflux-ui`.
- Включить сохранение имён параметров компилятором (`parameters=true`) на общем уровне, если это ещё не сделано.
- Документация не создаёт пользовательские бизнес endpoint и не публикует планируемые операции.
- У каждого модуля своё название и описание OpenAPI; версия API `v1`.

## Контракт документации

| Запрос | Результат при включённой документации |
|---|---|
| `GET /swagger-ui.html` | Перенаправление на Swagger UI |
| `GET /swagger-ui/index.html` и ресурсы `/swagger-ui/**` (MVC); `/webjars/swagger-ui/index.html` и `/webjars/swagger-ui/**` (WebFlux) | HTML/JS/CSS Swagger UI по фактическому перенаправлению |
| `GET /v3/api-docs` | `200 application/json`, OpenAPI с `info`, `paths`, `components` |
| `GET /v3/api-docs.yaml` | `200`, то же описание в YAML |
| `GET /v3/api-docs/swagger-config` | `200 application/json`, конфигурация Swagger UI |

`springdoc.api-docs.enabled` и `springdoc.swagger-ui.enabled` получают `${API_DOCS_ENABLED:true}`. При `false` UI и спецификации не доступны. Swagger UI не обращается к Petstore; `disable-swagger-default-url=true`. По возможности сортировать операции и теги для удобства поиска.

В auth, monitoring и gateway добавить разрешение только `GET` к перечисленным путям документации до общего `denyAll`, сохранив все существующие правила бизнес API. Для реактивных webjar-ресурсов разрешать только конкретный используемый префикс Swagger. Не разрешать `/api/v1/**` для доступа к документации.

## Gateway и выполнение запросов

Swagger UI gateway предлагает выбор `api-gateway`, `auth-service`, `monitoring-service`, `ecology-service`. Собственное описание gateway сообщает, что он маршрутизирует запросы и проверяет JWT; отсутствие собственных бизнес-контроллеров отражается честно.

| Путь gateway | Upstream |
|---|---|
| `/v3/api-docs/auth-service` | `${AUTH_SERVICE_URI:http://localhost:8081}/v3/api-docs` |
| `/v3/api-docs/monitoring-service` | `${MONITORING_SERVICE_URI:http://localhost:8082}/v3/api-docs` |
| `/v3/api-docs/ecology-service` | `${ECOLOGY_SERVICE_URI:http://localhost:8083}/v3/api-docs` |

Proxy возвращает реальный JSON upstream, заменяя только `servers` на `[{"url":"/"}]`. Благодаря этому Try it out обращается к адресу gateway и исходному `/api/v1/...`, а не к адресу backend. Можно использовать существующие Gateway routes и фильтр преобразования JSON; нельзя подменять схемы DTO или перечень операций. Ошибки подключения upstream остаются ошибками `5xx`, а не пустым успешным описанием.

Документные маршруты должны отсутствовать при `API_DOCS_ENABLED=false`, включая proxy-алиасы, даже если upstream документация включена. Их `GET` можно анонимно читать при включённой документации. Существующие auth и monitoring маршруты передают `/api/v1/...` без изменения префикса; `StripPrefix` к ним не добавляется. В ecology пока нет бизнес-маршрутов, поэтому их придумывать не требуется.

## Схема БД и миграции

Изменений схем, таблиц, сущностей, миграций Liquibase и данных нет. `ecology-service` пока содержит только приложение и зависимости, без доменных сущностей и REST API. Его OpenAPI содержит корректные `info` и пустой `paths`; описание прямо указывает отсутствие бизнес API. Для работоспособного запуска документации разрешено минимально отключить неиспользуемую JDBC/JPA auto-configuration в этом модуле: сейчас зависимость JPA без datasource препятствует запуску. Не подключать фиктивную БД и не создавать заглушки бизнес API.

## Auth: операции, DTO и доступ

| Метод и путь | Request / Response | Успех | Доступ |
|---|---|---|---|
| `POST /api/v1/auth/register` | `RegisterRequest` → `UserResponse` | 201 | Публичный |
| `POST /api/v1/auth/login` | `LoginRequest` → `TokenResponse` | 200 | Публичный |
| `POST /api/v1/auth/refresh` | `RefreshRequest` → `TokenResponse` | 200 | Публичный |
| `POST /api/v1/auth/logout` | `LogoutRequest` → без тела | 204 | Bearer JWT |
| `GET /api/v1/auth/me` | → `UserResponse` | 200 | Bearer JWT |
| `GET /api/v1/users` | `search,status,page,size,sort` → `PageResponse<UserResponse>` | 200 | ADMIN |
| `GET /api/v1/users/{id}` | UUID → `UserResponse` | 200 | ADMIN |
| `POST /api/v1/users` | `CreateUserRequest` → `UserResponse` | 201 | ADMIN |
| `PATCH /api/v1/users/{id}` | `UpdateUserRequest` → `UserResponse` | 200 | ADMIN |
| `POST /api/v1/users/{id}/block` | необязательный `BlockUserRequest` → `UserResponse` | 200 | ADMIN |
| `POST /api/v1/users/{id}/unblock` | → `UserResponse` | 200 | ADMIN |
| `PUT /api/v1/users/{id}/roles` | `ReplaceRolesRequest` → `UserResponse` | 200 | ADMIN |
| `GET /api/v1/roles` | → `RoleResponse[]` | 200 | ADMIN |
| `GET /api/v1/audit/auth` | `eventType,userId,from,to,page,size,sort` → `PageResponse<AuditEventResponse>` | 200 | AUDITOR, ADMIN |

Схема безопасности — HTTP Bearer, `bearerFormat=JWT`, алгоритм RS256 описать текстом. Публичные операции явно не требуют JWT. `Jwt`, `HttpServletRequest` и другие служебные аргументы не показывать как входные поля API. Роли указать в описаниях операций, не как OAuth scopes.

DTO выводятся из реальных классов. Добавить понятные русские описания и безопасные примеры; для паролей/refresh token использовать `writeOnly` во входных моделях, пароли с `format=password`. Не публиковать реальные токены, ключи и секреты. Объяснить, что регистрация не принимает роли и возвращает пользователя, а не токены; login принимает username или email; refresh вращает токен; logout отзывает refresh token. В token response показать `accessToken`, `tokenType`, `expiresIn` в секундах, `refreshToken`, `user`.

Применимые ответы: `400 VALIDATION_ERROR`, `401 AUTHENTICATION_ERROR`, `403 AUTHORIZATION_ERROR`, `404 NOT_FOUND`, `409 RESOURCE_CONFLICT`, `422 BUSINESS_RULE_VIOLATION`, `429 RATE_LIMIT_EXCEEDED`, `503 DEPENDENCY_UNAVAILABLE`, `500 INTERNAL_ERROR`. Выбрать ответы для каждой операции по фактической реализации; не добавлять бизнес-ошибки к несвязанным операциям. Для login/register/refresh показать ограничение частоты и заголовок `Retry-After`, сверив фактический код в `RedisRateLimitFilter`.

Ошибки auth — `application/problem+json`: стандартные `type,title,status,detail,instance`, расширения `code,message,traceId,timestamp,details`; при валидации `details` является объектом с полями и сообщениями, для остальных ошибок — пустым массивом. Не унифицировать фактические модели ошибок кодом ради документации.

## Monitoring: операции, DTO и доступ

| Группа | Операции и ответы |
|---|---|
| `/api/v1/data-centers`, `/api/v1/racks`, `/api/v1/servers` | `GET` список `Page<...Response>`; `GET /{id}` → DTO; `POST ...Request` → DTO, 201; `PATCH /{id} ...PatchRequest` → DTO, 200; `DELETE /{id}` → 204, логическая деактивация |
| `/api/v1/sources` | Те же операции с `MeasurementSource*`; `POST /{id}/test` → `SourceAvailabilityResponse`, 200; `POST /{id}/sync` с необязательным `CollectorSyncRequest` → `CollectorJobResponse`, 200 |
| `/api/v1/measurements` | `GET` список `Page<EnergyMeasurementResponse>`; `GET /series` → `Page<MeasurementSeriesPointResponse>`; `GET /{id}` → `EnergyMeasurementResponse`; `POST EnergyMeasurementRequest` → DTO, 201; `POST /bulk MeasurementBulkRequest` → `MeasurementBulkResponse`, 201 |
| `/api/v1/collector/jobs` | `GET` → `Page<CollectorJobResponse>` |
| `/api/v1/dashboard/data-centers/{dataCenterId}/summary` | `GET` с обязательными `from,to`, необязательным `facilityEnergyKwh` → `DashboardSummaryResponse` |
| `/api/v1/dashboard/data-centers/{dataCenterId}/power-energy-series` | `GET` с обязательными `from,to`, `interval=HOUR` → `DashboardSeriesPointResponse[]` |
| `/api/v1/dashboard/data-centers/{dataCenterId}/server-status` | `GET` → `DashboardServerStatusResponse` |

Все операции требуют Bearer JWT. Чтение инфраструктуры, источников, задач и dashboard: `STORAGE_ADMIN`, `ADMIN`, `AUDITOR`. Чтение measurements дополнительно разрешено `DATA_STEWARD`. Запись: `STORAGE_ADMIN`, `ADMIN`. Правила совпадают в gateway и monitoring.

Для всех DTO и полей описать единицы измерения (W, kWh, проценты, °C), UUID, ISO-8601 Instant, nullable и enum. Ограничения брать из Jakarta Validation и пользовательских валидаторов, не дублировать противоречивыми значениями. PATCH описать как частичное обновление с пропуском null. `Pageable` и `MeasurementFilter` должны отображаться отдельными query-параметрами (`@ParameterObject`), а не вложенным JSON body. Указать реальные значения по умолчанию page/size/sort и ограничения пагинации; список measurements по умолчанию 50, series 100, остальные списки 20.

Применимые ошибки: `400 VALIDATION_ERROR`, `404 NOT_FOUND`, `409 RESOURCE_CONFLICT`, `422 BUSINESS_RULE_VIOLATION` из `MonitoringExceptionHandler`; `401 AUTHENTICATION_ERROR`, `403 AUTHORIZATION_ERROR` из security. Для 204 тело отсутствует. Ошибки приложения — ProblemDetail с `code`, у валидации возможен объект `fields`; security использует расширения `message,traceId,timestamp,details`. Не заявлять, что все ошибки имеют одинаковые расширения.

## Декомпозиция и границы записи

| Исполнитель | owned_paths | Результат и зависимости |
|---|---|---|
| developer-monitoring | Только `services/monitoring-service/**` | MVC springdoc, OpenAPI info/security, аннотации контроллеров/DTO/query, разрешение docs GET, тесты. Зависит от данной спецификации и свойства версии springdoc в root POM |
| developer-auth | Только `services/auth-service/**` | То же для auth с публичными auth операциями, правильными ошибками и ролями |
| developer-edge-ecology | Только `gateway/api-gateway/**`, `services/ecology-service/**` | WebFlux UI, выбор сервисов, proxy JSON и servers, отключение; MVC UI ecology и запуск без неиспользуемого datasource |
| Оркестратор | Только `pom.xml`, `README.md`, `docs/runbooks/swagger.md`, данный spec | Единая версия, настройки компилятора, инструкция запуска/ссылки/переменные, интеграция веток |
| qa_reviewer | По согласованным с оркестратором отдельным тестовым файлам после завершения разработки | Проверка итогового diff и тестов, регрессии по фактическим дефектам |

Разработчики работают в дочерних ветках `feature/swagger-docs-<подзадача>` и отдельных worktree от общей `feature/swagger-docs`. Изменения контракта сначала сообщаются оркестратору. Запрещены одновременные записи в один файл и перенос посторонних пользовательских изменений.

## Приёмка и проверки

1. Собрать четыре модуля на Java 21; выполнить существующие тесты без изменения бизнес-ожиданий.
2. HTTP-проверки каждого модуля: JSON и YAML возвращают описание с ожидаемым `info.title`; UI redirect и HTML/ресурсы доступны без токена. Auth/monitoring должны проверяться с включённым настоящим security filter chain.
3. В JSON auth присутствуют все 14 операций из таблицы; public auth операции не имеют требования JWT; защищённые — имеют. Проверить 201, 204 без тела, schemas request/response, обязательные поля, enum и примеры.
4. В JSON monitoring присутствуют все 31 операции из таблицы; проверить query `page,size,sort`, фильтры, `from,to,interval`, отсутствие служебных аргументов и тел у GET; реальные response DTO и ошибки.
5. Без токена защищённый бизнес API auth/monitoring/gateway всё ещё возвращает 401; с недостаточной ролью — 403. Добавление Swagger не ослабляет RBAC.
6. В gateway `/v3/api-docs/swagger-config` содержит все четыре выбора. Proxy каждого сервиса возвращает его `info` и операции, `servers[0].url=/`; upstream URL изменяется через перечисленные env. Проверить передачу бизнес URL `/api/v1/...` без StripPrefix.
7. При `API_DOCS_ENABLED=false` UI, JSON, YAML и gateway proxy-алиасы недоступны; upstream с включённой документацией не обходит отключение на gateway.
8. Ecology запускается без БД для текущего пустого приложения; JSON корректен и не содержит вымышленных бизнес операций. Actuator не требуется включать в OpenAPI.
9. Runbook содержит адреса по умолчанию: gateway 8080, auth 8081, monitoring 8082, ecology 8083; требуемые инфраструктурные зависимости и RSA-настройки auth/monitoring/gateway берутся из действующего runbook. Описать получение accessToken через login и ввод в Authorize без префикса Bearer.
