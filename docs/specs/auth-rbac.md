# Спецификация: Auth и RBAC

**Статус:** решения разделов 11.1–11.5 согласованы пользователем; контракт зафиксирован для реализации. Типы и статусы будущего каталога Ecology (§11.6) отложены и не входят в текущую фичу.
**Очередность:** этап 1; затем каталог Ecology (ручной CRUD, soft delete с пометкой неактуальности).
**Источник требований:** `DCP_Energy_Monitoring_TZ (3).pdf`, разделы 6, 7, 10, 17, 18, 29 и 30; анализ текущего кода.

## 1. Цель и границы

Реализовать Auth Service с регистрацией и входом, короткоживущим JWT access token, обновляемым refresh token, управлением пользователями и ролями, а также применить RBAC на Gateway и в Monitoring Service для уже существующих REST endpoints. Auth DB остаётся собственной БД; другие сервисы получают идентификатор пользователя и роли из подписанного JWT и не читают Auth DB.

В Auth Service входят users, roles, user_roles, refresh_tokens, аудит Auth-операций, конфигурация безопасности и Auth REST API. Для полноты требования RBAC задача также включает маршрутизацию и проверку JWT в Gateway и защиту существующих Monitoring endpoints на стороне Monitoring Service. UI и Ecology endpoints в эту спецификацию не входят. Интеграцию с внешним IAM/Keycloak ТЗ не требует.

## 2. Обследование репозитория

- `services/auth-service` содержит только `AuthServiceApplication`, минимальный `application.yml` (имя и порт) и `pom.xml` с Web, Actuator, Validation. Нет Spring Security, JPA, PostgreSQL driver, Liquibase, пользовательских классов или тестов.
- `gateway/api-gateway` содержит стартовый класс, минимальную конфигурацию имени/порта/Actuator и Gateway-зависимость. В `application.yml` нет routes, CORS или JWT security. `pom.xml` уже имеет незакоммиченное изменение `relativePath` на `../../pom.xml`; при дальнейшей работе это существующее изменение следует сохранить.
- `services/monitoring-service` содержит API контроллеры, JPA и Liquibase. В `pom.xml` нет Spring Security; конфигурации `SecurityFilterChain` / method security не найдено. Контроллеры ЦОД, стоек, серверов, measurements, sources, collector jobs и dashboard сейчас не имеют авторизационных аннотаций.
- PostgreSQL init script создаёт `auth_db`, `monitoring_db`, `ecology_db`; миграции Auth пока отсутствуют. Docker Compose поднимает PostgreSQL, Redis и Kafka, но не запускает приложения.
- Общий обработчик ошибок Monitoring Service создаёт Spring `ProblemDetail`, кодирует `code`, но не добавляет указанные PDF `traceId` и `timestamp`; формат Auth в настоящем черновике следует PDF. Унификация ошибок всех сервисов является отдельным сквозным решением, она не должна незаметно менять текущие Monitoring ответы.
- Существующие типы источников Monitoring (`SIMULATOR`, `HTTP_API`, `CSV`, `POSTGRESQL`) и статусы (`ACTIVE`, `INACTIVE`, `UNAVAILABLE`) уже заданы enum-классами. Это не автоматически задаёт типы и статусы Ecology catalog.

## 3. Требования из PDF

1. Пароли сохранять только как salted password hash; разрешены Argon2id/BCrypt, рекомендация ТЗ — Argon2id.
2. Auth Service отвечает за идентификацию, выпуск/отзыв токенов, аккаунты и роли; БД сервиса называется `auth_db`.
3. Модель включает users, roles, user_roles и хеши refresh tokens; статус пользователя — `ACTIVE` или `BLOCKED`.
4. JWT access token короткоживущий; refresh token хранится только как хеш. Login DTO в PDF показывает `expiresIn: 900` секунд.
5. Роли: `ADMIN`, `DATA_STEWARD`, `STORAGE_ADMIN`, `AUDITOR`, опционально `USER`.
6. API включает 14 endpoints: регистрацию, login, refresh, logout, me, admin CRUD пользователей/блокировку, чтение/назначение ролей и Auth audit.
7. RBAC проверяется и на Gateway, и на стороне сервисов для критичных операций. Нельзя считать Gateway единственной защитой Monitoring API.
8. Ошибки используют коды 400/401/403/404/409/422/429/500/503; секреты и токены не логируются; login и чувствительные endpoints ограничиваются по частоте.
9. Не коммитить реальные секреты; использовать HTTPS/TLS снаружи.

PDF не задаёт регистрацию первого ADMIN, поведение refresh rotation, алгоритм подписи JWT, срок refresh token, точный login rate limit, enum допустимых ролей/статусов кроме примеров и поля таблицы auth-аудита.

## 4. Согласованный контракт безопасности

Пункты ниже отражают решения пользователя; реализации должны им соответствовать.

- JWT: асимметричная подпись RS256; Auth Service хранит private key через mount/secret/config вне Git, Gateway и Monitoring используют public key. Рекомендуется установить `iss=dcp-auth`, `aud=dcp-api`, `exp=iat+900s`, уникальный `jti`; значения конфигурируемы.
- Claims: `sub` — UUID пользователя, `preferred_username`, `roles` — массив кодов ролей без префикса (`ADMIN` и т. п.), `iss`, `aud`, `iat`, `exp`, `jti`. Spring Security переводит role codes в authorities с `ROLE_` prefix. Consumer проверяет подпись, issuer, audience и срок.
- Refresh: криптографически случайный opaque token (32 bytes, URL-safe); в БД хранится SHA-256 digest. Refresh одноразовый: успешное обновление отзывает предъявленный токен и создаёт новый. Рекомендуемый TTL 7 дней, настраиваемый.
- Logout отзывает переданный refresh token. Выданный access JWT остаётся действителен до `exp` (максимум 15 минут), так как access-token denylist в этот MVP не предлагается.
- Изменение набора ролей отзывает refresh tokens пользователя; текущий JWT с прежними role claims остаётся действителен не дольше своего `exp` (до 15 минут). Немедленное применение block/role change к ранее выпущенному access token требует отдельной проверки статуса/версии сессии на запрос или denylist.
- Password hashing: Argon2id; plaintext никогда не хранится и не выводится в логах/ошибках. Пароль — 12–128 символов. Username/email trim + case-insensitive uniqueness.
- Public register не принимает поле ролей; каждому зарегистрировавшемуся назначается только роль `USER`.
- Блокированный пользователь не может войти и не может обновить refresh token; его активные refresh tokens отзываются при блокировке. JWT уже выданного access token действует до exp, если не будет выбрана немедленная ревокация.
- Секреты и ключи передаются через environment/mounted secret; локальные development значения не должны считаться production defaults.

### RBAC матрица (из PDF, применяемая к endpoint groups Monitoring)

`ADMIN` имеет доступ ко всем группам. Отсутствие валидного JWT → 401, валидный JWT без нужной роли → 403.

| Resource / operation | Разрешённые роли |
|---|---|
| `/api/v1/auth/register`, `/login`, `/refresh` | public |
| `/api/v1/auth/logout`, `/api/v1/auth/me` | любой authenticated principal с назначенной ролью; конкретная роль не требуется |
| `/api/v1/users/**`, `/api/v1/roles` (кроме audit) | `ADMIN` |
| `/api/v1/audit/auth` | `AUDITOR`, `ADMIN` |
| Monitoring GET data-centers, racks, servers | `STORAGE_ADMIN`, `ADMIN`, `AUDITOR` |
| Monitoring POST/PATCH/DELETE data-centers, racks, servers | `STORAGE_ADMIN`, `ADMIN` |
| Monitoring GET measurements, aggregate/series, measurement by ID | `STORAGE_ADMIN`, `ADMIN`, `AUDITOR`, `DATA_STEWARD` |
| Monitoring POST measurements and bulk | `STORAGE_ADMIN`, `ADMIN` |
| Monitoring GET sources and collector jobs | `STORAGE_ADMIN`, `ADMIN`, `AUDITOR` |
| Monitoring create/update/delete/test/sync sources | `STORAGE_ADMIN`, `ADMIN` |
| Monitoring dashboard overview/power/energy/server-health | `STORAGE_ADMIN`, `ADMIN`, `AUDITOR` |

Роль `USER` включена как базовая роль публичной регистрации. Она не получает доступ к административным и Monitoring операциям, перечисленным ниже.

Gateway route access rules are deny-by-default for API paths: explicitly public auth register/login/refresh and actuator health only; other `/api/v1/**` routes require JWT. The Monitoring service validates JWT itself and enforces the role matrix by HTTP method and path, so direct calls cannot bypass authorization. On the `main` baseline the Monitoring controllers are not present yet; implement route-level rules in its SecurityFilterChain for these API paths (not controller annotations), and verify the rules with HTTP security tests. Do not import the separate, unmerged Monitoring feature branch into this PR. `X-User-*` headers are never trusted as identity; downstream security depends on validated JWT claims, not caller-provided headers.

## 5. Схема Auth DB и Liquibase

Все таблицы находятся только в `auth_db`; PostgreSQL `timestamptz` хранит UTC. UUID первичные ключи. Поля `created_at`/`updated_at` изменяются сервером. `password_hash` и `token_hash` не имеют API-проекций.

### `users`

| Column | Type | Constraint |
|---|---|---|
| `id` | uuid | PK |
| `username` | varchar(64) | NOT NULL, unique (предлагается unique lower-case normalized) |
| `email` | varchar(254) | NOT NULL, unique (предлагается case-insensitive normalized) |
| `password_hash` | varchar(255) | NOT NULL |
| `first_name`, `last_name` | varchar(100) | NOT NULL |
| `status` | varchar(20) | NOT NULL, `ACTIVE`/`BLOCKED` |
| `created_at`, `updated_at` | timestamptz | NOT NULL |
| `last_login_at` | timestamptz | NULL |

### `roles`, `user_roles`, `refresh_tokens`

- `roles(id uuid PK, code varchar(32) UNIQUE NOT NULL, name varchar(100) NOT NULL, description text NULL)`; Liquibase idempotently seeds `ADMIN`, `DATA_STEWARD`, `STORAGE_ADMIN`, `AUDITOR` and `USER`.
- `user_roles(user_id uuid FK users, role_id uuid FK roles, PRIMARY KEY(user_id, role_id))`.
- `refresh_tokens(id uuid PK, user_id uuid FK users, token_hash varchar(64) UNIQUE NOT NULL, expires_at timestamptz NOT NULL, revoked_at timestamptz NULL, created_at timestamptz NOT NULL)`; digest length 64 is proposed for SHA-256 hex (PDF gives varchar(255)). Index `(user_id, revoked_at)` and expiry cleanup index.

### Предлагаемое дополнение для API аудита: `auth_audit_events`

В PDF есть `GET /api/v1/audit/auth`, но таблица Auth Audit не описана. Согласованная таблица: `auth_audit_events(id uuid PK, actor_user_id uuid NULL, username_snapshot varchar(64) NULL, event_type varchar(40) NOT NULL, outcome varchar(16) NOT NULL, ip inet NULL, occurred_at timestamptz NOT NULL, details jsonb NULL)`. Записывать успешные и неуспешные login, logout, register, создание/изменение пользователя, block/unblock и назначение ролей. В details не включать пароль, JWT, refresh token, password hash. Для неуспешного login `actor_user_id` может быть NULL и сохраняется только нормализованный username snapshot. Индексы по `occurred_at DESC`, `actor_user_id`, `event_type`.

Таблицы создаются Liquibase master changelog и упорядоченными changeset-ами; каждый changeset имеет rollback. Возможные уже зарегистрированные миграции не перезаписываются. Схема `auth_audit_events` согласована пользователем как часть реализации Auth audit.

Persistence interface для параллельной разработки: использовать классы `UserEntity`, `RoleEntity`, `UserRoleEntity`, `RefreshTokenEntity` и `AuthAuditEventEntity` в соответствующих пакетах `entity`, а Spring Data репозитории — в соответствующих пакетах `repository`. `UserEntity` хранит нормализованные lowercase значения `username` и `email`; `user_roles` использует составной ключ `(user_id, role_id)`. Репозитории должны поддерживать поиск username/email без учёта регистра, поиск роли по коду, поиск refresh token по SHA-256 digest и постраничные фильтруемые запросы пользователей/аудита. Связи по умолчанию lazy; API DTO не сериализуют JPA связи напрямую.

### Bootstrap ADMIN

Idempotent bootstrap через конфигурацию `AUTH_BOOTSTRAP_ADMIN_*`: создать ADMIN, если ещё нет административной учётной записи; пароль задаётся через secret/env, хешируется тем же password encoder, plaintext не сохраняется. После первичного запуска секрет можно удалить/rotate; значения не задаются в committed config.

## 6. REST API Request/Response

Base path: `/api/v1`. JSON camelCase. UUID — canonical string. Все response объекты исключают password/hash/token-digest. Pagination `page` (0-based, default 0), `size` (default 20, max 100), `sort` (allowlist per resource); список возвращает `{items, page, size, totalElements, totalPages}`. Error body соответствует RFC 9457 `ProblemDetail`-форме PDF: `{type,title,status,code,message,traceId,timestamp,details}`.

### Auth endpoints

| Method / path | Auth | Request | Success response |
|---|---|---|---|
| `POST /auth/register` | public | `{username,email,password,firstName,lastName}`; не принимает `roles` или `status`; назначает `USER` | 201 `UserResponse` |
| `POST /auth/login` | public | `{username,password}` | 200 `TokenResponse` |
| `POST /auth/refresh` | public | `{refreshToken}` | 200 `TokenResponse`; старый refresh token отзывается, выдаётся новый |
| `POST /auth/logout` | Bearer JWT | `{refreshToken}` | 204; refresh token отозван |
| `GET /auth/me` | Bearer JWT | — | 200 `UserResponse` текущего `sub` |

`UserResponse`: `{id,username,email,firstName,lastName,status,roles,createdAt,updatedAt,lastLoginAt}`.

`TokenResponse` (соответствует примеру PDF):

```json
{
  "accessToken": "<signed-jwt>",
  "tokenType": "Bearer",
  "expiresIn": 900,
  "refreshToken": "<opaque-random-token>",
  "user": {"id":"<uuid>","username":"operator","roles":["USER"]}
}
```

### Администрирование пользователей и ролей

| Method / path | Auth / role | Request | Success response |
|---|---|---|---|
| `GET /users?page=0&size=20&sort=username,asc&search=...&status=ACTIVE` | ADMIN | query parameters | 200 page of `UserResponse` |
| `GET /users/{id}` | ADMIN | — | 200 `UserResponse` |
| `POST /users` | ADMIN | `{username,email,password,firstName,lastName,roles:["STORAGE_ADMIN"]}` | 201 `UserResponse` |
| `PATCH /users/{id}` | ADMIN | `{email?,firstName?,lastName?}`; null/absent fields are not changed | 200 `UserResponse` |
| `POST /users/{id}/block` | ADMIN | optional `{reason}` for audit only | 200 `UserResponse` with status `BLOCKED`; revoke that user's refresh tokens |
| `POST /users/{id}/unblock` | ADMIN | no body | 200 `UserResponse` with status `ACTIVE` |
| `GET /roles` | ADMIN | — | 200 `[{code,name,description}]` |
| `PUT /users/{id}/roles` | ADMIN | `{roles:["DATA_STEWARD","AUDITOR"]}`; full replace, empty array prohibited for active user unless decision explicitly allows | 200 `UserResponse` |
| `GET /audit/auth?page=0&size=20&sort=occurredAt,desc&eventType=&userId=&from=&to=` | AUDITOR/ADMIN | filters optional | 200 page of AuthAudit DTOs |

`AuthAuditResponse`: `{id,actorUserId,username,eventType,outcome,ip,occurredAt,details}`. Details exclude secrets and are allowlisted per event type. Audit reads are read-only.

### Ошибки и статус-коды

| HTTP | `code` | Условия |
|---:|---|---|
| 400 | `VALIDATION_ERROR` | invalid JSON, missing/invalid required fields, malformed UUID, invalid page/sort |
| 401 | `AUTHENTICATION_ERROR` | wrong username/password (generic message), missing/invalid/expired JWT; invalid/expired/revoked refresh token |
| 403 | `AUTHORIZATION_ERROR` | valid principal without required role; blocked account attempting login (если выбрана семантика 403; по умолчанию login даёт общий 401) |
| 404 | `NOT_FOUND` | requested user missing; never reveal password/token state |
| 409 | `RESOURCE_CONFLICT` | normalized username/email already exists; duplicate role code/assignment conflict |
| 422 | `BUSINESS_RULE_VIOLATION` | invalid state transition or attempt to block/remove the role from the last active ADMIN |
| 429 | `RATE_LIMIT_EXCEEDED` | rate limiter rejects login/sensitive operation; include `Retry-After` |
| 500 | `INTERNAL_ERROR` | unexpected error, generic body only |
| 503 | `DEPENDENCY_UNAVAILABLE` | database/JWT key configuration unavailable or required Redis rate limiter unavailable, according to chosen fail behavior |

Failed login should return the same 401 message regardless of unknown user, wrong password, or blocked user to reduce account enumeration. Never return exception internals, SQL constraint names, password hashes, access/refresh tokens, or signing key data.

## 7. Схема интеграции и конфигурация

- Gateway направляет `/api/v1/auth/**`, `/api/v1/users/**`, `/api/v1/roles` и `/api/v1/audit/auth` в Auth Service; только `/api/v1/auth/register`, `/login`, `/refresh` и health endpoint публичны. Остальные пути `/api/v1/**` направляются в Monitoring Service и требуют валидный Bearer JWT. Маршрут Monitoring должен быть fallback после явных Auth routes; target и порты берутся из env/config.
- Auth Service подписывает JWT. Gateway и Monitoring Service проверяют JWT public key и валидируют issuer/audience/expiration. Оба слоя применяют ограничения по ролям. В Monitoring авторизация задаётся по HTTP method/path в SecurityFilterChain, так как текущая ветка `main` ещё не содержит контроллеры Monitoring. Прямые вызовы сервиса должны оставаться защищёнными.
- CORS allowlist is configured from `FRONTEND_ORIGIN`; no wildcard when credentials are enabled.
- Ограничивать login и чувствительные Auth endpoints через Redis; политика настраиваемая и ограниченная, превышение даёт 429 и `Retry-After`. При недоступном Redis эти endpoints отвечают 503 (fail closed). Не логировать bodies этих запросов.
- `traceId` must be stable from Gateway through service if present; never treat arbitrary incoming identity headers as authenticated identity.
- Gateway removes caller-supplied `X-Forwarded-For` and `X-Auth-Client-IP`, then sets `X-Auth-Client-IP` from the TCP peer address. Auth rate limiting uses only this gateway-generated header (and falls back to the direct peer address for internal calls); Auth must not trust raw caller-supplied forwarding headers. Auth Service is not exposed publicly outside Gateway.
- Secrets are externalized (`AUTH_JWT_PRIVATE_KEY`, public key / JWK path, bootstrap password, DB credentials). Add config validation so service fails fast on missing production key material, while health checks do not expose secrets.

## 8. Критерии приёмки и тестирования

1. Clean `auth_db` starts via Liquibase; schema has FK/unique constraints and rollback for every new changeset. Role rows are deterministic/idempotent.
2. Registration/login never persist or log plaintext passwords; password verifier matches configured Argon2id parameters and rejects invalid password.
3. Login issues verifiable JWT with expected issuer, audience, role claims and 900-second expiry; response matches TokenResponse.
4. Refresh rotates token, stores only hash, rejects replay/expired/revoked token; logout revokes; blocked user cannot get new tokens.
5. Admin user/role endpoints require `ADMIN`; Auth audit requires `AUDITOR` or `ADMIN`; anonymous receives 401 and authenticated insufficient role receives 403.
6. Monitoring API matches RBAC matrix: permitted role succeeds; missing JWT returns 401; wrong role returns 403; direct service calls also enforce authorization.
7. Self-register cannot set roles/status; unique username/email conflicts return 409; DTOs never serialize password/token hashes.
8. Blocking revokes refresh sessions; role replacement is transactional and cannot leave user with unintended roles. Blocking the last active ADMIN or removing their ADMIN role is rejected with 422 if the operation would leave zero active ADMIN users.
9. Rate limit produces 429 with `Retry-After`; failed-login responses do not disclose whether an account exists; audit captures appropriate outcome without secrets.
10. Tests: unit tests for hashing/token rotation/role mapping; repository + Liquibase test against PostgreSQL Testcontainers; MockMvc/HTTP tests for every Auth endpoint's request/status; Gateway + Monitoring security tests for positive and negative role cases. The later QA reviewer owns independent review/test additions and execution.

## 9. Декомпозиция на три независимые задачи

Решения §11.1–§11.5 согласованы; контракт §4–§8 заморожен. Ниже — непересекающиеся пути для работы в отдельных дочерних ветках. Ни один исполнитель не меняет файлы вне своего `owned_paths`; тестовые файлы выделены QA после реализации.

| Разработчик | Строгие `owned_paths` | Результат |
|---|---|---|
| 1 — схема и хранилище Auth | `services/auth-service/src/main/resources/db/changelog/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/user/entity/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/user/repository/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/role/entity/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/role/repository/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/refresh/entity/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/refresh/repository/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/audit/entity/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/audit/repository/**` | Liquibase, JPA entities/repositories, идемпотентный seed ролей и индексы по разделу 5. Соблюдать закреплённые названия сущностей и полей, чтобы разработчик 2 мог параллельно использовать этот persistence-контракт. |
| 2 — Auth API и бизнес-логика | `services/auth-service/src/main/java/com/bank/dcp/auth/auth/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/security/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/user/service/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/user/controller/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/user/dto/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/role/service/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/role/controller/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/role/dto/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/refresh/service/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/audit/service/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/audit/controller/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/audit/dto/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/common/**`; `services/auth-service/src/main/java/com/bank/dcp/auth/AuthServiceApplication.java`; `services/auth-service/src/main/resources/application.yml`; `services/auth-service/pom.xml` | Auth controllers/DTO, register/login/refresh/logout/me, admin users/roles/audit, пароль/JWT, bootstrap ADMIN, обработка ошибок, Redis rate limit, конфигурация Auth. Использует persistence API из раздела 5; не меняет entity/repository или Liquibase. |
| 3 — Gateway и защита Monitoring | `gateway/api-gateway/src/main/java/**`; `gateway/api-gateway/src/main/resources/application.yml`; `gateway/api-gateway/pom.xml`; `services/monitoring-service/src/main/java/com/bank/dcp/monitoring/security/**`; `services/monitoring-service/src/main/resources/application.yml`; `services/monitoring-service/pom.xml`; `services/ecology-service/pom.xml` (только настройка `<relativePath>` родительского POM для Maven reactor) | Gateway routes/CORS/JWT и JWT verification/role enforcement в Monitoring по согласованным HTTP path/method. На baseline `main` Monitoring controllers отсутствуют; добавить deny-by-default правила SecurityFilterChain для путей из RBAC-матрицы, не импортируя незамерженную Monitoring feature-ветку. Выравнять relativePath модулей так, чтобы reactor build не блокировался пустым Ecology-модулем; Ecology runtime/dependencies не менять. |

Все новые пакеты из перечней отсутствуют в baseline `main`, кроме классов запуска, конфигураций и POM. Текущий checkout содержит незакоммиченное изменение Gateway POM `<relativePath>../../pom.xml</relativePath>`; оно не является частью новой ветки и должно остаться нетронутым. Граница тестов выделена QA после реализации, чтобы тестовые классы не стали общей редактируемой зоной трёх разработчиков.

## 10. Выбор типов/статусов для последующего каталога Ecology

Это отдельное открытое решение для следующей фичи; оно **не входит в Auth JWT/API контракт** и не должно кодироваться в ролях Auth. Ручной CRUD и пометка удалённых записей как неактуальных уже выбраны.

Для согласования предлагаются значения:

- `data_sources.type`: `DATABASE`, `OBJECT_STORAGE`, `FILE_SYSTEM`, `API`, `OTHER` (альтернатива — взять существующие Monitoring-типы `SIMULATOR`, `HTTP_API`, `CSV`, `POSTGRESQL`, но они описывают телеметрический коннектор, а не каталог Ecology).
- `data_sources.status`: `ACTIVE`, `INACTIVE`, `UNAVAILABLE` (аналог enum Monitoring sources).
- `data_objects.status`: `ACTIVE`, `INACTIVE`, `ARCHIVED`; при soft delete устанавливать `INACTIVE`, сохраняя строку и историю. Альтернатива: отдельный `is_current`/`deleted_at` и сохранять domain `status` отдельно.

Пользователь должен выбрать предпочтительный набор и подтвердить, считается ли soft-deleted object `INACTIVE` или требуется отдельный признак/статус `DELETED`. Реализация каталога ждёт выбора.

## 11. Решения, которые нужно согласовать до разработки

Решения пользователя зафиксированы ниже. Разработчики должны реализовать выбранные варианты и не менять их без согласования с оркестратором.

### 11.1 Регистрация и первый ADMIN (обязательно)

**Согласовано:** открытая регистрация; public register всегда назначает роль `USER`; первый ADMIN создаётся одноразовым bootstrap secret/env при старте. Self-registration не принимает роли.

Отложенный вариант закрытой регистрации не выбран. PDF и исходное ТЗ не редактировать.

### 11.2 JWT signing/TTL (обязательно для корректной межсервисной проверки)

**Согласовано:** RS256; private key хранится только в Auth, Gateway и Monitoring получают public key; access TTL — 15 минут; refresh TTL — 7 дней с одноразовой ротацией. После logout/block/смены ролей refresh-токен отзывается, а уже выданный access JWT остаётся действителен до истечения, не более 15 минут. Немедленная ревокация через общий Redis `jti` denylist/session version не входит в эту реализацию.

### 11.3 Enforcement scope

**Согласовано:** включить Gateway и серверные проверки ролей для всех существующих Monitoring endpoints по матрице §4. Не ограничиваться выпуском JWT claims.

### 11.4 Auth audit и rate limiting

**Согласовано:** включить таблицу `auth_audit_events`, API аудита логинов/ошибок и административных действий, а также настраиваемый rate limit через Redis с ответом 429.

### 11.5 Срок отзыва access token и ротации прав

**Согласовано: вариант 1.** Допустимо окно до 15 минут: ранее выданный access JWT действует до `exp`, но не дольше 15 минут; refresh-токены пользователя отзываются при блокировке или смене ролей. Немедленная ревокация с Redis-проверкой каждого запроса не включается.

### 11.6 Каталог Ecology (отдельно, не блокирует Auth API)

**Отложено пользователем.** Типы источников и статусы объектов из §10 согласуются отдельно перед реализацией Ecology catalog. Это решение не блокирует Auth API и не входит в текущую фичу.

### 11.7 Сохранение последнего активного ADMIN

**Согласовано:** запрещать блокировку последнего активного пользователя с ролью `ADMIN` и запрещать замену его ролей, если после операции не останется ни одного активного `ADMIN`. Возвращать `422 BUSINESS_RULE_VIOLATION`; проверку и изменение ролей выполнять транзакционно.

