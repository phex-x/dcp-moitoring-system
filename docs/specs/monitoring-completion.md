# Завершение Monitoring: расписание, импорт без дублей и агрегаты

## Объём и исходное состояние

Контракт фиксирует согласованный этап: автоматический сбор SIMULATOR, защита ручного и автоматического sync от параллельного запуска одного источника между экземплярами приложения, идемпотентный HTTP-импорт и `GET /api/v1/measurements/aggregate`. CI выполняет девопс; контракт Ecology выбирает пользователь. Kafka publisher/consumer, Redis cache, новые внешние collectors и frontend не входят в этап.

Основа: `origin/main` + готовая Swagger-ветка (PR #10). Существующие DTO и маршруты сохраняются. Фактический sync находится в `source/service/MeasurementSourceService` и пишет измерения через `EnergyMeasurementRepository`, без вызова `MeasurementService`; эта граница сохраняется. Между разработчиками нет новых обязательных Java-интерфейсов: методы `MeasurementService.create(request)` и `createBulk(request)`, а также `MeasurementSourceRepository.getMeasurementSourceById(UUID)` остаются совместимыми.

## 1. Сбор по расписанию

### Настройки и выбор источников

| Свойство | ENV | По умолчанию |
|---|---|---|
| `monitoring.collector.scheduling.enabled` | `MONITORING_COLLECTOR_SCHEDULING_ENABLED` | `false` — явное включение автоматической записи измерений |
| `monitoring.collector.scheduling.fixed-delay-ms` | `MONITORING_COLLECTOR_FIXED_DELAY_MS` | `1000`, положительное число |
| `monitoring.collector.scheduling.batch-size` | `MONITORING_COLLECTOR_BATCH_SIZE` | `100`, диапазон 1–1000 |

ASSUMPTION: расписание включается явно при запуске; это сохраняет поведение существующих установок и тестов. При включении выполняется опрос активных поддерживаемых источников без дополнительного HTTP-запроса. Один tick обрабатывает ограниченное число источников последовательно; ошибка одного источника не прерывает остальные.

Выбираются `type=SIMULATOR`, `status IN (ACTIVE,UNAVAILABLE)`, у которых `last_attempt_at IS NULL` либо `last_attempt_at + COALESCE(poll_interval_sec,60) секунд <= now(UTC)`. `INACTIVE` и неподдерживаемые типы пропускаются без jobs и изменений состояния. `UNAVAILABLE` допускается для автоматической повторной попытки и восстановления; фактического enum `ERROR` нет. Упорядочение: `last_attempt_at ASC NULLS FIRST, id ASC`. Проверка due повторяется внутри защищённой транзакции: выбор кандидата сам по себе не даёт права запускать сбор.

Используется один sample на сервер, существующий `DEFAULT_SAMPLES_PER_SERVER=1`. Интервал — частота запуска, без восполнения каждого пропущенного периода. Перезапуск приложения не сбрасывает срок следующей попытки. Ручной sync игнорирует due и обновляет тот же `last_attempt_at`; следующее расписание отсчитывается от этой попытки.

### Распределённая защита и транзакции

1. И ручной, и автоматический sync используют общий orchestration path и PostgreSQL `pg_try_advisory_xact_lock` с одинаковым стабильным ключом, полученным из UUID источника. Нельзя использовать JVM-only lock или держать session lock на возвращаемом в pool connection. Коллизия hash может лишь лишний раз сериализовать разные источники; не должна нарушать эксклюзивность одного источника.
2. Lock охватывает повторную проверку статуса/due, создание job, вызов локального simulator и сохранение измерений/результата. При занятом lock ручной sync получает `409 RESOURCE_CONFLICT`, scheduler пропускает источник. Jobs для отклонённого запуска не создаются.
3. Принятая попытка устанавливает `last_attempt_at=startedAt`. Успех фиксирует `SUCCEEDED`, timestamps и точные counters, измерения и source state в одной транзакции. При нуле активных серверов успешный job имеет нулевые counters.
4. Ошибка collector даёт `FAILED`, `finishedAt`, безопасное сообщение, `recordsSaved=0`; ошибка и last attempt сохраняются. Существующее поведение source `recordSyncFailure` переводит источник в `UNAVAILABLE`; scheduler повторит попытку после интервала. Успех вернёт `ACTIVE`. Нельзя перезаписать явную деактивацию более поздним результатом sync: изменения статуса источника сериализуются с sync (например, row lock при patch/deactivate/test).
5. Ошибка persistence не должна приводить к частично записанным измерениям или ложному `SUCCEEDED`. После отката транзакции отдельный failure recorder сохраняет терминальный FAILED job и last attempt, когда БД доступна; обновление source учитывает, что могла начаться более новая попытка. Нельзя ловить ошибку flush и продолжать запись в уже rollback-only transaction. Обычная ошибка collector возвращается как существующий `200 CollectorJobResponse(status=FAILED)`; persistence failure допускается как `5xx`, после которого журнал отражает отказ.
6. Все advisory locks автоматически освобождаются при rollback/commit/разрыве DB-соединения. Незавершённый `RUNNING` не коммитится отдельно: crash откатывает попытку целиком, поэтому вечных RUNNING и ручной очистки locks нет. Сбор от незавершённой попытки после crash может быть выполнен заново. Если БД недоступна, долговечный журнал создать невозможно; ошибка логируется, после восстановления снова выполняется due-проверка.

### HTTP-совместимость

`POST /api/v1/sources/{id}/sync` сохраняет необязательное тело `CollectorSyncRequest`, default samples, синхронный ответ `200 CollectorJobResponse` и роли `ADMIN,STORAGE_ADMIN`. Для ручного запуска источник обязан быть `ACTIVE`, иначе существующий `422 BUSINESS_RULE_VIOLATION`. Новая ошибка: занятый источник → `409 RESOURCE_CONFLICT` в действующем ProblemDetail. Отсутствующий источник →404; неверный samples →400. Scheduler внутренний и JWT не требует; он не открывает новые публичные endpoints.

## 2. Идемпотентный импорт

### HTTP-контракт

| Операция | Запрос | Успех |
|---|---|---|
| `POST /api/v1/measurements` | Прежний `EnergyMeasurementRequest`; необязательный `Idempotency-Key` | Прежний `201 EnergyMeasurementResponse` |
| `POST /api/v1/measurements/bulk` | Прежний `MeasurementBulkRequest` из 1–1000 элементов; необязательный `Idempotency-Key` | Прежний `201 MeasurementBulkResponse` |

Роли обеих операций — `ADMIN,STORAGE_ADMIN`, текущая JWT/RBAC-проверка выполняется и при replay. Без header сохраняется прежнее поведение: каждый запрос создаёт новые записи; естественная уникальность `(server,source,time)` не вводится, поскольку она могла бы запретить допустимые записи и поменять действующий API.

Если header присутствует, он содержит 1–128 ASCII-символов `[A-Za-z0-9._:-]`, без пробелов и trim; пустое/неверное значение → `400 VALIDATION_ERROR`. Повторяющийся header с несколькими значениями отклоняется как400. Namespace ключа: `(JWT subject, operation=SINGLE|BULK, Idempotency-Key)`. Другой пользователь или другая операция имеет независимый ключ. JWT subject передаётся из проверенной аутентификации, не из клиентского identity header.

Одинаковый namespace/key и семантически одинаковое тело возвращают сохранённый успешный DTO с прежними UUID, `createdAt`, counters и порядком ID; HTTP остаётся201. Ключ с другим телом → `409 RESOURCE_CONFLICT`; база измерений не меняется. Результат replay читается из сохранённого ответа, а не заново из изменяемых связей.

Fingerprint — SHA-256 канонического представления распарсенного DTO: фиксированный порядок полей, UUID и Instant нормализованы, BigDecimal сравниваются по числовому значению (`1`, `1.0`, `1e0` равны), отсутствующее необязательное поле равно явному null. Порядок элементов bulk значим. Строковые значения сохраняются точно, checksum case не нормализуется. JSON whitespace/порядок свойств не меняют fingerprint. Валидация полей и существования связей сохраняется для нового импорта; replay не требует повторного существования исходных связей, поскольку возвращает уже совершённую операцию.

### Атомарность и конкуренция

Key claim, создание всех измерений и сохранение ответа выполняются в одной DB-транзакции. При неизвестном server/source, невалидной записи или ошибке persistence откатываются весь bulk и key claim. Исправленный запрос может затем использовать этот ключ. Транзакция, завершившаяся ошибкой, не кэшируется как успешная.

Рекомендуемый механизм: уникальная составная PK и `INSERT ... ON CONFLICT DO NOTHING`, затем чтение существующей записи на READ COMMITTED. Конкурентный запрос того же namespace/key ждёт исходную транзакцию: после commit возвращает тот же результат либо409 при несовпавшем fingerprint; после rollback может сам стать первым успешным. Промежуточный placeholder `response_json=NULL` существует только внутри незавершённой транзакции и не коммитится. Нельзя ловить unique violation внутри rollback-only JPA-транзакции и пытаться прочитать результат в ней. Не использовать только in-memory map.

Ключи пока хранятся без TTL/автоматического удаления: гарантия повторения действует, пока сохранена запись. Ограничение длительности хранения и очистка — отдельная задача; ключ не содержит секреты или пароль.

## 3. Агрегаты измерений

`GET /api/v1/measurements/aggregate` принимает те же отдельные query-параметры, что `MeasurementFilter`: необязательные `from,to,dataCenterId,rackId,serverId,sourceId,minPower,maxPower,qualityStatus`. Пагинации, сортировки и request body нет. Bounds `from/to` включительные, как у существующего списка; фильтры комбинируются через AND. Пустой фильтр агрегирует все записи. Для неверного диапазона времени/мощности, UUID, enum и отрицательной мощности → `400 VALIDATION_ERROR`. Неизвестный UUID фильтра даёт пустой результат, а не404, как существующий list.

Роли: `ADMIN,STORAGE_ADMIN,AUDITOR,DATA_STEWARD`. Ответ200, `application/json`, `MeasurementAggregateResponse`:

```json
{"count":3,"minPowerW":100.000,"maxPowerW":300.000,"averagePowerW":200.000000,"totalEnergyKwh":0.050000}
```

`count` — количество всех выбранных измерений (long). Мощность — MIN/MAX/AVG значений `power_w` по выбранным записям, W. AVG возвращается BigDecimal, округление HALF_UP до6 десятичных знаков. `totalEnergyKwh` — сумма `energy_interval_kwh`, null пропускаются/эквивалентны0; никакого восстановления энергии из мощности и временных промежутков. По умолчанию участвуют все quality statuses; `qualityStatus` явно сужает набор. Это статистика измерений, а не сумма средних мощностей серверов из dashboard; dashboard не меняется.

Для пустого набора: `count=0`, `minPowerW=maxPowerW=averagePowerW=null`, `totalEnergyKwh=0`. SQL/Criteria aggregate выполняется в PostgreSQL и возвращает одну строку; запрещено загружать все entities и агрегировать Java stream. API не создаёт временные buckets и не обещает вычисление PUE.

## 4. Миграции и Java-границы

Новые changesets добавляются после001; старый SQL001 не меняется. Оркестратор подключает оба SQL-файла и rollback в общий changelog.

**002-collector-scheduling**, разработчик collector:

```sql
ALTER TABLE measurement_sources ADD COLUMN last_attempt_at TIMESTAMPTZ;
CREATE INDEX idx_measurement_sources_due
  ON measurement_sources (last_attempt_at, id)
  WHERE type = 'SIMULATOR' AND status IN ('ACTIVE','UNAVAILABLE');
```

Migration: `db/changelog/sql/migration/002-collector-scheduling.sql`; rollback: `sql/rollback/002-collector-scheduling-rollback.sql` — удалить index, затем column. Существующие записи получают null и становятся due. Entity `MeasurementSource.lastAttemptAt` не включается в существующие публичные DTO, mapper игнорирует новое поле при create/patch. При `UNAVAILABLE` автоматическое восстановление разрешено, `INACTIVE` никогда не запускается.

**003-measurement-import-keys**, разработчик measurement:

```sql
CREATE TABLE measurement_import_keys (
  subject VARCHAR(255) NOT NULL,
  operation VARCHAR(16) NOT NULL CHECK (operation IN ('SINGLE','BULK')),
  idempotency_key VARCHAR(128) NOT NULL,
  request_hash CHAR(64) NOT NULL,
  response_json JSONB,
  created_at TIMESTAMPTZ NOT NULL,
  PRIMARY KEY (subject, operation, idempotency_key)
);
```

Migration: `db/changelog/sql/migration/003-measurement-import-keys.sql`; rollback: `sql/rollback/003-measurement-import-keys-rollback.sql` — удалить таблицу. Данные измерений не удаляются, но после rollback теряется гарантия replay прежних ключей. Внешнего ключа на Auth DB нет. При финальном commit `response_json` обязан содержать успешный DTO; JSONB хранится/читается с корректным Hibernate/JDBC mapping. Существующие параметры импорта и DTO не переименовываются.

Совместимые публичные Java-методы `MeasurementService.create(EnergyMeasurementRequest)`/`createBulk(MeasurementBulkRequest)` остаются; для HTTP ключа можно добавить overload/service orchestration с `(request, String subject, String idempotencyKey)`. Collector не вызывает эти новые overload и не требует Idempotency-Key. Новая агрегация может быть `MeasurementService.aggregate(MeasurementFilter)` с возвратом `MeasurementAggregateResponse`.

Оркестратор до запуска разработки добавляет общий `com.bank.dcp.monitoring.common.exception.ResourceConflictException extends RuntimeException` с конструктором `(String message)` и handler → `409 RESOURCE_CONFLICT`. Разработчики используют его для source busy и несовпадения fingerprint; `DataIntegrityViolationException` не используется как control flow. Оркестратор также добавляет `Constants.Api.AGGREGATE="/aggregate"` и `Constants.Api.IDEMPOTENCY_KEY="Idempotency-Key"`, а malformed JSON/query/binding ошибки отображает на `400 VALIDATION_ERROR`. Глобальный handler не меняется разработчиками.

## 5. Декомпозиция и owned_paths

| Исполнитель | Только разрешённые пути | Результат |
|---|---|---|
| developer-collector | `services/monitoring-service/src/main/java/com/bank/dcp/monitoring/collector/**`; `.../source/service/**`, `.../source/entity/**`, `.../source/repository/**`, `.../source/mapper/**`; SQL migration/rollback002 из раздела4; новые `src/test/java/com/bank/dcp/monitoring/collector/**` | Расписание, due state, guard manual/scheduled, journal/failure handling и тесты. Scheduler properties/config располагаются внутри collector. Без изменений DTO/source controller |
| developer-measurement | `services/monitoring-service/src/main/java/com/bank/dcp/monitoring/measurement/**`; SQL migration/rollback003 из раздела4; новые `src/test/java/com/bank/dcp/monitoring/measurement/**` | Ключи/канонизация/replay, aggregate, аннотации Swagger, unit/integration tests |
| Оркестратор | monitoring `application.yml`, master changelog, `common/Constants.java`, `common/MonitoringOpenApiConfiguration.java`, при необходимости common handler; существующий `security/MonitoringApplicationIntegrationTest.java`; gateway `application.yml` и его security tests; README/runbook/status docs | Подключение миграций/настроек,409 sync и aggregate docs без ложного404, Swagger count31→32, CORS `Idempotency-Key`, интеграция |
| qa_reviewer | Отдельно согласованные тестовые файлы и `docs/reviews/monitoring-completion.md` после завершения разработчиков | Независимое ревью и регрессионные проверки, полный verify |

Каждый разработчик работает в дочерней ветке `feature/monitoring-completion-<collector|measurement>` и отдельном worktree. Изменять чужие файлы, переключать чужую ветку и молча менять этот контракт запрещено. В завершении предоставить SHA, список changeset/file paths, точные property names, результаты тестов и ограничения. Root POM и CI не входят в owned_paths разработчиков.

## 6. Приёмка

1. Liquibase создаёт002/003 на чистой PostgreSQL и применяет поверх001; Hibernate validate проходит. SQL rollback документирован,001 checksum не меняется.
2. Due определяется из persisted last attempt; неподдерживаемый тип/INACTIVE/future-due не создаёт jobs. Manual sync переносит следующий due, UNAVAILABLE повторяется не чаще интервала, success восстанавливаетACTIVE. Несколько экземпляров/потоков не собирают один source одновременно; busy manual409 без лишнего job.
3. Collector failure и ошибка записи не оставляют частичных измерений/ложных succeeded; ошибка сохраняется, следующий source обрабатывается. После rollback/crash lock не остаётся занят. Проверить конкуренцию sync с деактивацией.
4. Single/bulk: replay возвращает прежние UUID/createdAt/counts, общее количество измерений не растёт. Проверить числовую канонизацию, JSON property order, разные subjects/endpoints, конфликт payload409, пустой/длинный/повторный header400.
5. Конкурентные одинаковые ключи создают один набор записей, конфликтующие payload не создают второй. Ошибка одного элемента откатывает весь bulk и key, исправленный retry проходит.
6. Aggregate проверяется на точном наборе данных с разными серверами/источниками/status, null energy, пустой выборкой и граничными timestamp. Фильтры совпадают с list; AVG — статистика строк, а не dashboard formula. Нет GET body/Pageable и in-memory scan.
7. HTTP RBAC: anonymous401, insufficient-role403, DATA_STEWARD может читать aggregate и не может импортировать. Gateway пропускает новый GET по существующему measurements rule; CORS preflight разрешает `Idempotency-Key` только с действующим allowed origin.
8. Swagger документирует32 операции Monitoring, header у обеих POST, aggregate response/filter/error,409 у sync и импорта. Сохраняются JSON/YAML/UI/disable tests.
9. После интеграции выполнить полный `mvn -B -ntp clean verify` на Java21 с Docker; unit/integration проверки не должны скрываться skips. README/runbook объясняют включение scheduler и ограничения гарантий идемпотентности.
