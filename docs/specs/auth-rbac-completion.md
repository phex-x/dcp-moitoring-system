# Завершение Auth/RBAC: исправления и проверка

**Статус:** контракт зафиксирован для реализации. Дополнение к [auth-rbac.md](auth-rbac.md), без изменения публичных API и согласованных решений безопасности.

## 1. Результат обследования

Ветка `feature/auth-rbac` (`e013653`) содержит реализацию Auth, Gateway и конфигурацию защиты Monitoring, но не содержит тестов. Старые worktree `/private/tmp/dcp-auth-rbac*` отсутствуют; Git refs сохранены. Продолжение выполняется в `feature/auth-rbac-completion` от актуальной `origin/main` с интеграцией существующей Auth-ветки и существующей реализации `feature/monitoring-dashboard`. Коммит `15ff649` объединил обе реализации; это общий baseline разработки и тестов. Пользовательский checkout `feature/monitoring-dashboard` и его незакоммиченные файлы не меняются.

Контракт Auth уже согласован: открытая регистрация с USER, bootstrap ADMIN, RS256, access 15 минут, refresh 7 дней с ротацией, Argon2id, Redis fail-closed, аудит и защита последнего активного ADMIN. Ecology catalog отложен и не входит в эту задачу.

## 2. Схема БД и миграции

Изменения структуры таблиц не требуются. Сохраняются существующие Liquibase changeset-ы `users`, `roles`, `user_roles`, `refresh_tokens`, `auth_audit_events`; новые миграции без обнаруженного дефекта схемы не добавляются. Проверить создание чистой PostgreSQL-базы, ограничения уникальности, сохранение ролей/refresh digest и воспроизводимость миграций. Если обнаружится необходимое изменение схемы, разработчик сообщает оркестратору до изменения контракта.

Блокировки выполняются транзакционно на существующих строках. Ветка persistence содержит ещё не включённый в общую Auth-ветку коммит `f1d39dd`, добавляющий `UserRepository.lockActiveAdmins()`. Метод необходимо интегрировать и реально использовать до проверки и изменения последнего ADMIN. Блокировки всех активных ADMIN берутся в стабильном порядке; проверки не должны использовать устаревшее состояние persistence context после ожидания конкурентной транзакции. Одного вызова `count` без общей блокировки недостаточно.

## 3. API и инварианты

Все Request/Response, HTTP методы, пути, поля JWT и RBAC-матрица остаются согласно разделам 4–8 `auth-rbac.md`. Новых endpoints нет. Основные проверяемые ответы:

| Условие | HTTP / code |
|---|---|
| Невалидный JSON, UUID, DTO, page/sort | 400 / VALIDATION_ERROR |
| Неверные credentials, отсутствующий JWT, недействующий refresh | 401 / AUTHENTICATION_ERROR |
| Валидный JWT без нужной роли | 403 / AUTHORIZATION_ERROR |
| Неизвестный пользователь | 404 / NOT_FOUND |
| Дублирование нормализованных username/email | 409 / RESOURCE_CONFLICT |
| Блокировка/снятие роли последнего активного ADMIN | 422 / BUSINESS_RULE_VIOLATION |
| Превышение лимита | 429 / RATE_LIMIT_EXCEEDED + Retry-After |
| Redis недоступен для защищённой лимитом операции | 503 / DEPENDENCY_UNAVAILABLE |

Дополнительные условия реализации и QA:

- Успешная ротация refresh одноразовая, конкурентное предъявление не создаёт две новые сессии. Block/replaceRoles отзывают refresh и не допускают выдачу новой действующей refresh-сессии из устаревшего состояния пользователя при конкурентном запросе.
- Две конкурентные операции над разными ADMIN не могут оставить систему без активного ADMIN. Проверить блокировку, замену ролей и их сочетание.
- Неуспешный login сохраняет аудит после отката основной операции. Успешные события не должны фиксировать действие, которое затем откатилось; проверить транзакционные границы аудита и отсутствие секретов в DTO/ошибках.
- Публичная регистрация не позволяет задать роли/status. Пароли хешируются Argon2id, refresh хранится как SHA-256 digest; login для неизвестного/заблокированного пользователя даёт единый 401.
- Gateway удаляет поддельные X-User-* и IP-заголовки, передаёт JWT и корреляционный идентификатор. Monitoring самостоятельно проверяет JWT и роли, включая прямые HTTP вызовы в обход Gateway.
- Проверка JWT охватывает подпись, issuer, audience и срок действия. Неизвестные API-пути закрыты согласно исходному контракту.

## 4. Совместимость с Monitoring dashboard

В `main` присутствует только каркас Monitoring, тогда как `feature/monitoring-dashboard` содержит инфраструктуру, измерения, simulator и dashboard. Ограничение исходной спецификации Auth на импорт Monitoring относилось к первоначальной задаче разработчика 3 от baseline `main`. Для текущего продолжения всего существующего проекта оркестратор зафиксировал объединение обеих реализаций в общей completion-ветке; эта часть дополнения заменяет прежнее ограничение применительно к текущей интеграционной работе. Слияние уже выполнено в `15ff649`; ветка `main` не изменяется.

Проверить соответствие security matchers фактическим путям и методам уже объединённых контроллеров. Сохранить RBAC для `/api/v1/data-centers`, `/api/v1/racks`, `/api/v1/servers`, `/api/v1/measurements`, `/api/v1/sources`, `/api/v1/collector/jobs`, `/api/v1/dashboard` и вложенных путей согласно матрице Auth. Фактический путь заданий — `/api/v1/collector/jobs`, а не `/collector-jobs`. Dashboard содержит GET `/api/v1/dashboard/data-centers/{dataCenterId}/summary`, `/power-energy-series`, `/server-status`; действующие Request/Response и фильтры описаны в `docs/api/monitoring-dashboard.md` и сохраняются.

Тестовый baseline — объединённое приложение: HTTP-тесты Monitoring используют реальные production-контроллеры с подменёнными сервисами/репозиториями там, где БД не нужна. Изолированные тестовые контроллеры допустимы для отдельных security-правил, но не заменяют проверку фактических путей. Сохранить зависимости Monitoring (Liquibase, PostgreSQL, MapStruct/Lombok), конфигурацию БД и существующие бизнес-контракты; security-зависимости добавляются к ним, а не заменяют их. Общий прогон проверяет сборку объединённой реализации и фактическую доступность существующих endpoints по ролям.

## 5. Декомпозиция и строгие owned_paths

Каждый разработчик работает в отдельном worktree и дочерней ветке от общей `feature/auth-rbac-completion`. Другие участники работают одновременно; изменять или откатывать чужие файлы запрещено.

| Исполнитель | owned_paths | Задача |
|---|---|---|
| dev-auth | `services/auth-service/src/main/java/**`; `services/auth-service/src/test/**`; `services/auth-service/pom.xml` | Интегрировать метод из f1d39dd, исправить обнаруженные дефекты транзакций/валидации; тесты Auth API, токенов, аудита, ADMIN-инвариантов; PostgreSQL/Liquibase integration tests. Файлы миграций и application.yml не менять без сообщения оркестратору. |
| dev-edge | `gateway/api-gateway/src/main/java/**`; `gateway/api-gateway/src/test/**`; `gateway/api-gateway/pom.xml`; `services/monitoring-service/src/main/java/com/bank/dcp/monitoring/security/**`; `services/monitoring-service/src/test/**`; `services/monitoring-service/pom.xml` | Проверка и исправления Gateway/Monitoring JWT/RBAC; позитивные и негативные HTTP-тесты ролей и IP/header sanitization на объединённом baseline, включая реальные пути collector/jobs и dashboard. |
| Оркестратор | `pom.xml`; `docs/**`; `README.md`; конфигурационные файлы вне owned_paths разработчиков только при необходимости интеграции | Maven test runner/toolchain, интеграция веток, документация запуска/ключей/env, общий прогон, отчёт и PR в main. |
| qa_reviewer после завершения разработчиков | Review всего diff; тестовые пути Auth/Gateway/Monitoring после передачи владения | Независимое ревью, дополнительные регрессии по найденным дефектам, запуск тестов. Production-исправления возвращаются ответственному разработчику. |

## 6. Критерии готовности

Обязательны реальный запуск Maven-тестов (не только compile/package с skipTests), проверка токенов/авторизации/ошибок и тест транзакционной защиты последнего ADMIN. PostgreSQL integration tests запускаются при доступном Docker; недоступность инфраструктуры фиксируется явно и не выдаётся за успешный прогон. Все выявленные блокирующие ошибки устранены и проверены. Изменения сохранены в общей feature-ветке и представлены PR в main без слияния в main. Пользовательские незакоммиченные файлы не включены в коммиты.

## 7. Уточнение после полного запуска Monitoring

Интеграционный тест выявил несоответствие `energy_measurements.checksum`: существующая SQL-миграция создаёт `CHAR(64)`, а JPA ожидает `VARCHAR(64)`, из-за чего `ddl-auto: validate` останавливает запуск. Схема и API сохраняются. Дополнительный `owned_path` dev-edge — `services/monitoring-service/src/main/java/com/bank/dcp/monitoring/measurement/entity/EnergyMeasurement.java`: привести JDBC/column mapping checksum к существующему `CHAR(64)`. Остальные файлы measurement не входят в задачу.

## 8. Уточнение после независимой проверки CORS

Реальный Gateway возвращает два одинаковых `Access-Control-Allow-Origin`, если downstream Auth уже добавил этот заголовок своим CorsFilter. Браузер блокирует такой ответ. Дополнительный `owned_path` dev-edge — `gateway/api-gateway/src/main/resources/application.yml`: добавить дедупликацию CORS response headers для маршрутов Gateway. Разрешённый origin, public API и схема БД сохраняются; тест должен проверять ровно один ACAO в ответе на actual запрос с Origin, а не только preflight.
