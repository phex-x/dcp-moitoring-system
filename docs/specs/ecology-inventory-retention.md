# Блокеры, Kafka, инвентаризация и retention Ecology

Статус: контракт зафиксирован 19.12.2026 для общей ветки `feature/ecology-inventory-retention`, база `origin/main` `7ef2b8d`. Пользователь поручил исправить кодовые блокеры аудита, реализовать inventory/retention и явно включил Kafka. Изменять публичные сигнатуры, схему и семантику без сообщения оркестратору запрещено.

## 1. Объём и решения

Входят: безопасные ошибки/корреляция Monitoring, публичные age/dedup метрики, ограничение dashboard; надёжные measurement events Monitoring→Kafka→Ecology, inventory.completed Ecology→Kafka; автоматическое сканирование управляемого DEMO-хранилища; retention policies/evaluate/approve/execute с реальным перемещением/удалением тестового payload и атомарным аудитом.

Не входят: React, backup, Prometheus/Grafana, внешние счётчики/произвольные HTTP/CSV/SQL adapters, содержимое реальных банковских объектов, distributed transactions и глобальный аудит всех прежних CRUD. Kafka-транспорт включается явно, но запись outbox всегда выполняется в DB-транзакции независимо от транспортного флага.

Принятые допущения для демонстрации:

1. Источник Ecology `type=OTHER`, `externalRef=demo://default` обозначает принадлежащее приложению тестовое хранилище в `ecology_db`. Любая другая комбинация для inventory/retention execution отклоняется 422; никакого чтения локальных путей или сетевого доступа по externalRef.
2. Payload действительно хранится в bytea и сканируется адаптером. ARCHIVE переносит bytes в отдельную archive-таблицу и очищает active payload. DELETE удаляет archive payload и очищает active payload; остаётся только tombstone/каталожная история без содержимого. Это реальные операции над demo-источником, а не только смена recommendation status.
3. Каталожные `data_objects` физически не удаляются: исторические recommendations/lineage используют FK RESTRICT. После DELETE объект становится INACTIVE, после ARCHIVE — ARCHIVED. Сохранённые snapshots/index не переписываются.
4. Retention policy относится ровно к одному `sourceId`; sourceId после создания неизменяем. Это ограничивает блокировки и делает demo-политики проверяемыми. Глобальные политики оставлены дальнейшему расширению.
5. Инвентаризация и evaluate синхронные и ограничены 5000 объектами. Длительные фоновые inventory jobs/расписания не добавляются вместо завершённого ручного API. Повторный scan не создаёт дубликаты и не воскрешает удалённый payload.

Детализация первого независимого этапа: [project-blocker-fixes.md](project-blocker-fixes.md); его ownership новых blockers/** тестов и имена helper приоритетны при уточнениях таблицы ниже. Оба контракта фиксируются до запуска разработчиков.

## 2. Исправление блокеров

### 2.1 Monitoring errors и корреляция

Все application/security errors сохраняют HTTP-смысл существующего API и получают ProblemDetail JSON `{type:"about:blank",title,status,code,message,traceId,timestamp,details:[]}`. `details` — только `{field,message}`, без rejected values/SQL/stacktrace/текста парсера. Допустимо сохранить `detail` как безопасный alias message и прежний `fields` как необязательный compatibility alias; новые клиенты используют message/details.

Коды: 400 VALIDATION_ERROR, 401 AUTHENTICATION_ERROR, 403 AUTHORIZATION_ERROR, 404 NOT_FOUND, 409 RESOURCE_CONFLICT, 422 BUSINESS_RULE_VIOLATION, 500 INTERNAL_ERROR, 503 DEPENDENCY_UNAVAILABLE при явно распознанной недоступности БД. Ошибка некорректного JSON/UUID/query/enum/типа даёт безопасный общий текст, не `exception.getMessage()`. Generic Exception→500 с безопасным сообщением, полная ошибка только в серверном логе с traceId. Unsupported method/media сохраняют 405/415.

`MonitoringRequestContextFilter` до security нормализует X-Request-Id: `[A-Za-z0-9._:-]{1,128}` либо генерирует UUID, сохраняет `request.setAttribute("dcp.requestId",id)`, устанавливает response X-Request-Id, добавляет MDC traceId и очищает MDC в finally. Handler использует атрибут, затем нормализованный header, затем UUID. Существующая генерация Gateway остаётся источником requestId при routed calls; не доверять headers identity. Security writer интегрирует root с тем же helper/атрибутом без нарушения owned_paths.

### 2.2 Метрики Ecology

Новые nullable additive поля analysis document, RunSummary и Metrics: `avgAgeDays`, `maxAgeDays` (существующий расчёт возраста от lastAccessedAt); `redundantCopyCount` (число exact-duplicate object IDs кроме canonical); `deduplicationFactor=totalBytes/(totalBytes-duplicateBytes)` scale6 HALF_UP при известных числах и положительном знаменателе, иначе null; `categoryDuplicateBytes` (object category либо UNCATEGORIZED → сумма sizes только duplicate IDs, null в категории при неизвестном size). Пустая карта допустима; пустой run redundantCopyCount=0, age/factor=null.

Это модель deduplication, **не измеренный compression factor**. При неизвестных размерах число копий остаётся известным. Известный total>0 и duplicate=0 даёт factor1.000000. Для legacy stored documents новые поля выдаются null, сохранённый JSON не backfill/recompute; новые runs сохраняют их. RunSummary публично включает все пять полей, Metrics копирует их. API/OpenAPI additive: прежние поля не удалять.

### 2.3 Dashboard limits

Для summary и power-energy-series `from<=to`, период не более 366 суток. Для series дополнительно максимум 1000 UTC buckets: число между truncated(from) и truncated(to) включительно для существующих HOUR/DAY. Превышение даёт 400 до SQL. Равный from/to допустим как прежний API. Никакой тихой усечки и никакой замены гранулярности клиенту.

## 3. Схема и миграции

Не редактировать changesets001–003. Все FK только внутри локальной БД, UTC timestamps, UUID. SQL forward/rollback отдельными файлами. Root включает новые changesets в master и адаптирует существующие migration tests.

### 3.1 Monitoring004-outbox

`outbox_events` уже существует. Добавить `next_attempt_at timestamptz NOT NULL DEFAULT now()`, `last_error varchar(255) NULL`; индекс `(status,next_attempt_at,created_at,id)`. Существующие статусы PENDING/PUBLISHED/FAILED сохраняются. Payload JSONB хранит **весь envelope**, id строки равен eventId. Новые поля не требуют изменения существующей JPA entity, если writer/publisher используют JdbcTemplate. Rollback удаляет только добавленные колонки/индекс, сохраняет старую outbox-таблицу и measurements.

### 3.2 Ecology004-inventory

| Таблица | Поля и ограничения |
| --- | --- |
| `inventory_demo_sources` | `source_id uuid PK FK data_sources RESTRICT`, `seed_version int NOT NULL CHECK=1`, `seeded_at timestamptz NOT NULL` |
| `inventory_demo_objects` | `source_id uuid FK inventory_demo_sources RESTRICT`, `external_object_id varchar255`, composite PK(source_id,external_object_id), `catalog_object_id uuid UNIQUE NULL FK data_objects RESTRICT`, `storage_state varchar16 CHECK ACTIVE/ARCHIVED/DELETED`, `payload bytea NULL`, `document jsonb NOT NULL CHECK object`, `updated_at timestamptz NOT NULL`; CHECK ACTIVE→payload NOT NULL, ARCHIVED/DELETED→payload IS NULL |
| `inventory_demo_archives` | `(source_id,external_object_id)` composite PK/FK inventory_demo_objects RESTRICT, `payload bytea NOT NULL`, `archived_at timestamptz NOT NULL` |
| `inventory_jobs` | `id uuid PK`, `source_id uuid FK data_sources RESTRICT`, `request_key varchar128 NULL`, `actor_user_id uuid NOT NULL` opaque, `started_at/finished_at timestamptz`, `status varchar16 CHECK SUCCEEDED/FAILED`, `found_count/created_count/updated_count/deleted_count bigint NOT NULL CHECK>=0`, `error_message varchar255 NULL`, unique(source_id,request_key), индекс(source_id,started_at DESC,id) |

`document` demo-объекта хранит только управляемые metadata: name,dataType,category,ownerRef,createdAtSource,modifiedAtSource,lastAccessedAt,retentionUntil,recordCount. size/checksum вычисляются из payload при ACTIVE scan и сохраняются в каталоге. При ARCHIVED scan bytea читается из archives, статус каталога ARCHIVED; DELETED scan оставляет/устанавливает INACTIVE и никогда не создаёт новый object/payload.

Seed выполняется один раз под source row lock: marker+4 manifest rows одной транзакцией. Времена привязаны к seeded_at и не меняются при повторном scan. Данные: `demo-current` (свежий payload), `demo-copy-1`/`demo-copy-2` (одинаковые bytes, access старше120 суток), `demo-old` (другой payload, access старше400 суток). Всем задать created/modified не позже доступа; для старых — retentionUntil в прошлом; category REPORT/LOG, хотя бы один ownerRef отсутствует для демонстрации metadata quality. Размеры реальные, небольшие; не выдумывать гигабайты при payload в несколько байтов.

Existing manual catalog object с той же парой source/external ID и без связи catalog_object_id не захватывать: 409. В остальных случаях upsert сохраняет object UUID/discoveredAt и immutable externalId/sourceId; меняет только отличающиеся metadata/status, без лишних updatedAt на no-op. При подсчёте found считаются ACTIVE/ARCHIVED payloads, DELETED tombstones не считаются found; deletedCount — переходы managed catalog объектов в INACTIVE в этом scan. Ручные посторонние catalog rows не деактивировать.

Rollback004: jobs → archives → demo_objects → demo_sources; каталог001 и снимки002/003 сохраняются.

### 3.3 Ecology005-retention-audit

| Таблица | Поля и ограничения |
| --- | --- |
| `retention_policies` | `id uuid PK`, `source_id uuid NOT NULL FK data_sources RESTRICT`, `name varchar120 NOT NULL`, `category varchar100 NULL`, `retention_days int CHECK 1..36500`, `archive_after_days int NULL CHECK>=0`, `delete_after_days int NULL CHECK>=1`, `approval_required boolean NOT NULL`, `active boolean NOT NULL`, `version bigint NOT NULL CHECK>=1`, `created_at/updated_at timestamptz NOT NULL`; хотя бы один threshold, delete>=retention_days, при двух thresholds delete>=archive |
| `retention_actions` | `id uuid PK`, `policy_id uuid FK retention_policies RESTRICT`, `object_id uuid FK data_objects RESTRICT`, `source_id uuid FK data_sources RESTRICT`, `action varchar16 CHECK ARCHIVE/DELETE`, `status varchar24 CHECK PENDING_APPROVAL/APPROVED/EXECUTED/CANCELLED`, `policy_version bigint NOT NULL`, `basis jsonb NOT NULL CHECK object`, `created_at timestamptz`, `approved_by uuid NULL`, `approved_at/executed_at timestamptz NULL`, `result varchar255 NULL`; unique partial(policy_id,object_id,action) WHERE status IN(PENDING_APPROVAL,APPROVED), индекс(source_id,created_at DESC,id) |
| `audit_events` | `id uuid PK`, `actor_user_id uuid NOT NULL` opaque, `action varchar64 NOT NULL`, `resource_type varchar64 NOT NULL`, `resource_id uuid NULL`, `before_state/after_state jsonb NULL CHECK object`, `ip inet NULL`, `trace_id varchar128 NOT NULL`, `occurred_at timestamptz NOT NULL`; индекс(occurred_at DESC,id), индекс(resource_type,resource_id,occurred_at) |

Policy API defaults: retentionDays обязательный; approvalRequired defaulttrue, active defaulttrue. Source immutable. На PATCH null/отсутствие не меняют поле (как существующий API), version увеличивается только при действительном изменении. Удаление политик не добавляется: active=false. Audit строки append-only, API update/delete отсутствуют.

Rollback005: actions → policies → audit_events. Зависимость006 rollback прежде005/004; table001 не удаляется.

### 3.4 Ecology006-events

| Таблица | Поля и ограничения |
| --- | --- |
| `ecology_outbox_events` | `id uuid PK`, `aggregate_id uuid NOT NULL`, `event_type varchar128 NOT NULL`, `payload jsonb NOT NULL CHECK object`, `created_at timestamptz NOT NULL`, `published_at timestamptz NULL`, `status varchar16 CHECK PENDING/PUBLISHED/FAILED`, `attempts int NOT NULL CHECK>=0`, `next_attempt_at timestamptz NOT NULL`, `last_error varchar255 NULL`; индекс(status,next_attempt_at,created_at,id) |
| `event_inbox` | `event_id uuid PK`, `event_type varchar128 NOT NULL`, `received_at timestamptz NOT NULL` |
| `monitoring_server_latest` | `server_id uuid PK` opaque, `measurement_id uuid NOT NULL`, `source_id uuid NOT NULL` opaque, `measured_at timestamptz NOT NULL`, `event_id uuid NOT NULL`, `payload jsonb NOT NULL CHECK object`, `updated_at timestamptz NOT NULL` |

Rollback006: latest → inbox → ecology_outbox_events. Inventory/retention используют outbox и аудит в одной существующей caller-транзакции; окончательный runtime требует применённых004/005/006, промежуточные standalone тесты должны включать необходимые changesets.

## 4. Kafka контракт

Topics: `dcp.monitoring.measurement.v1`, `dcp.ecology.inventory-completed.v1`; DLT consumer — `dcp.monitoring.measurement.v1.DLT`. Key measurement=serverId, inventory=sourceId. Envelope `{eventId:uuid,eventType:<topic>,eventVersion:1,occurredAt:UTC,producer:<service>,correlationId:<safe request/job id>,causationId:null,payload:{...}}`.

Measurement payload: `{measurementId,serverId,sourceId,dataCenterId,rackId,measuredAt,powerW,energyIntervalKwh,qualityStatus}`. IDs UUID, measuredAt обязательный Instant, powerW>=0 decimal, energyIntervalKwh nullable>=0, qualityStatus из существующего enum. Inventory payload: `{jobId,sourceId,foundCount,createdCount,updatedCount,deletedCount,completedAt}` — без содержимого/персональных данных.

Capture measurement выполняется **всегда** после save/flush в той же транзакции для SINGLE, BULK и CollectorSyncService. HTTP replay не вызывает supplier повторно и не создаёт новое событие. Ошибка outbox insert откатывает measurement/import-key/job-success вместе с ним. В payload нет пароля/JWT/bytes источника. Inventory completion event создаётся только для SUCCEEDED job в той же транзакции с upsert; ошибка откатывает весь результат, а FAILED job сохраняется отдельно после rollback.

Publishers включаются `dcp.events.enabled=true` (defaultfalse); capture beans доступны всегда. Batch default50,max100; `SELECT FOR UPDATE SKIP LOCKED` по due PENDING. Producer send ждёт broker acknowledgement (acks=all, ограниченный timeout); только подтверждённая отправка ставит PUBLISHED. При ошибке attempts++, nextAttempt=exponential capped300s; maxAttempts default10, затем FAILED с безопасным lastError. Строка не удаляется. После исчерпания попыток оператор может явно сбросить status/attempts по документированной локальной административной процедуре; автоматический бесконечный replay не обещается. Commit failure после send приводит к допустимому дублю.

Ecology listener только при enabled=true; group `dcp-ecology-measurements-v1`, String key/value deserializers, собственная валидация envelope. Одна DB-транзакция: inbox insert ON CONFLICT DO NOTHING → если новый event обновить latest только при более новом measuredAt, при равном времени — большем eventId (детерминированный UUID порядок); старое событие всё равно заносится в inbox. Measurement read model не создаёт data_sources/data_objects и не обращается к monitoring_db.

Неподдерживаемые type/version, некорректный JSON/UUID/value и DB errors после ограниченных retry отправляются в DLT. Offset признаётся восстановленным только после **подтверждённой** DLT публикации; если DLT недоступен, сообщение не ack/skip. Контракт не обещает exactly-once между Kafka и БД. Тесты должны использовать настоящий Kafka broker; mocks не заменяют delivery/retry/DLT проверки.

## 5. Inventory flow

`POST /sources/{id}/inventory` без body, optional `Idempotency-Key` длина1..128 из `[A-Za-z0-9._:-]`. Под source `FOR UPDATE` проверить ACTIVE и точный demo connector; unknown404/inactive422/unsupported422. Если key уже завершён — вернуть тот же job без scan/audit/event; другой пользователь с разрешённой ролью может получить тот же результат, ключ scoped source. Без key каждый вызов создаёт новый job.

Порядок успешного scan: source lock → seed once → manifest/archive read → size/checksum/date normalization → managed catalog upsert → финальный SUCCEEDED job/counters → AuditService.record → EcologyEventOutbox.enqueue → commit. Все изменения атомарны. Время/metadata сравнивать в UTC. Сбой после начала операции откатывает seed/catalog/outbox/audit; после завершения rollback отдельная транзакция сохраняет FAILED job с generic errorMessage и нулём committed counters. Domain exception сохраняет соответствующий4xx; unexpected→безопасный500. Не удерживать source lock при отдельной записи failed job.

## 6. Retention flow и invariants

Базовое время возраста: lastAccessedAt, иначе modifiedAtSource, иначе createdAtSource. Все неизвестны→не кандидат. Future base→age0. Категория policy null=любая; иначе case-insensitive exact. Только связанные с DEMO manifest объекты данного source со статусом ACTIVE/ARCHIVED; ручные посторонние объекты evaluate пропускает, explicit execute для неуправляемого объекта422.

Eligibility на единый `asOf`:

- DELETE: deleteAfterDays задан, возраст>=deleteAfterDays и >=retentionDays, retentionUntil отсутствует или<=asOf, payload не DELETED; поддерживается удаление ACTIVE и ARCHIVED payload.
- Иначе ARCHIVE: archiveAfterDays задан, возраст>=archiveAfterDays, object ACTIVE и storage ACTIVE. DELETE имеет приоритет; существующий ARCHIVED не архивируется повторно.
- Source и policy должны быть ACTIVE; unsupported connector422. Никакого автоматического execute из evaluate.

`evaluate(policyId)` под source lock и shared lock policy создаёт actions с basis `{objectUpdatedAt,checksumSha256,sizeBytes,status,storageState,policyVersion}`. Existing matching pending/approved action переиспользуется; если basis/eligibility изменились, прежний незавершённый action помечается CANCELLED и допускается новый кандидат. Повтор evaluate без изменений не создаёт дублей. Terminal executed actions не переписываются. approvalRequired=true→PENDING_APPROVAL, false→APPROVED (approvedBy/approvedAt null означает approval не требуется).

Approve/execute получают sourceId scalar projection до загрузки action; порядок source FOR UPDATE → policy FOR SHARE → action FOR UPDATE → demo/archive/catalog. Этот порядок совместим с каталогом и scan. Policy PATCH берёт только policy row lock и никогда не ждёт source lock. Источники одной политики один, multi-source deadlocks не вводятся.

Approve: только PENDING_APPROVAL→APPROVED, actor/время сохраняются; повтор APPROVED/EXECUTED возвращает существующий результат без новой записи аудита. CANCELLED→422. Execute: APPROVED обязателен, PENDING→422; повтор EXECUTED возвращает тот же результат без повторного перемещения/deletion/audit. Повторно проверить активность source/policy, version, basis и eligibility **до изменения bytes**; stale/изменившийся object/policy→422 без side effects, клиент запускает evaluate заново для отмены устаревшего action. PATCH policy после создания action требует reevaluate/reapprove.

ARCHIVE: insert archive bytea из active payload, затем manifest payload=null/storage=ARCHIVED, catalog status=ARCHIVED. DELETE: delete archive row если есть, manifest payload=null/storage=DELETED, catalog status=INACTIVE. Metadata/history сохраняются. Затем action EXECUTED/result/executedAt и audit before/after в **той же БД-транзакции**. Сбой записи action/audit откатывает и реальные bytes. После delete повтор inventory не seed/resurrect. Самовольный PATCH каталога не создаёт payload и не обходит provenance checks.

## 7. HTTP API и RBAC

Префикс `/api/v1/ecology`. Existing34 операций сохраняются; новые12 операций ниже. Поля unknown/immutable и неверные типы→400; отсутствие ресурса404; conflict409; invalid state422; unsafe exception500. Стандартный Ecology ProblemDetail сохраняется. Pagination0/20,size1..100, стабильный order timeDESC,idASC.

| Method/path | Request / query | Success | Roles |
| --- | --- | --- | --- |
| POST `/sources/{id}/inventory` | no body; optional Idempotency-Key | 201 Job (replay200) | ADMIN,DATA_STEWARD |
| GET `/inventory/jobs` | sourceId?,status?,page,size | 200 PageResponse Job | ADMIN,DATA_STEWARD,AUDITOR |
| GET `/inventory/jobs/{id}` | — | 200 Job | ADMIN,DATA_STEWARD,AUDITOR |
| GET `/retention-policies` | sourceId?,page,size | 200 PageResponse Policy | ADMIN,DATA_STEWARD |
| POST `/retention-policies` | PolicyRequest | 201 Policy | ADMIN,DATA_STEWARD |
| PATCH `/retention-policies/{id}` | PolicyPatchRequest | 200 Policy | ADMIN,DATA_STEWARD |
| POST `/retention/evaluate` | `{policyId}` | 200 Evaluation | ADMIN,DATA_STEWARD |
| GET `/retention/actions` | sourceId?,policyId?,status?,page,size | 200 PageResponse Action | ADMIN,DATA_STEWARD,STORAGE_ADMIN,AUDITOR |
| POST `/retention/actions/{id}/approve` | no body | 200 Action | ADMIN,STORAGE_ADMIN |
| POST `/retention/actions/{id}/execute` | no body | 200 Action | ADMIN,STORAGE_ADMIN |
| GET `/audit/events` | actorUserId?,action?,resourceType?,resourceId?,from?,to?,page,size | 200 PageResponse Audit | ADMIN,AUDITOR |
| GET `/monitoring/server-latest/{serverId}` | — | 200 measurement payload/read model,404 unknown | все5известных ролей |

Таблица содержит **12** новых method/path, итог Ecology **46** операций. Root сверяет actual mappings с YAML, не копирует counts механически. Gateway и Ecology проверяют exact method/path независимо; неизвестные paths/methods закрыты. ActorUserId берётся из JWT sub(UUID), ip — transport/gateway model существующего приложения, traceId — безопасный request id; body не принимает actor/approvedBy/status/timestamps.

Job: `{id,sourceId,actorUserId,startedAt,finishedAt,status,foundCount,createdCount,updatedCount,deletedCount,errorMessage}`. Policy: `{id,sourceId,name,category,retentionDays,archiveAfterDays,deleteAfterDays,approvalRequired,active,version,createdAt,updatedAt}`. Action: `{id,policyId,objectId,sourceId,action,status,policyVersion,basis,createdAt,approvedBy,approvedAt,executedAt,result}`. Evaluation: `{policyId,asOf,scannedCount,createdCount,reusedCount,cancelledCount}`. Audit: `{id,actorUserId,action,resourceType,resourceId,beforeState,afterState,ip,traceId,occurredAt}`. Audit never содержит payload bytes/JWT/пароли. IP invalid→null, не raw text exception.

## 8. Точные Java-сигнатуры

Nested records request-моделей, JSON responses через existing JsonNode и PageResponse по стилю AnalysisService. Все классы public, методы public. Корень `com.bank.dcp.ecology`:

```java
// inventory.InventoryService — inventory developer
JsonNode run(UUID sourceId, String idempotencyKey, UUID actorUserId, String ip, String traceId);
PageResponse<JsonNode> jobs(UUID sourceId, String status, int page, int size);
JsonNode job(UUID id);
// run response replay detection: поле JSON replayed:boolean; HTTP controller проверяет его,
// поле остаётся в Job response как server-owned additive metadata.

// retention.RetentionModels — retention developer
record PolicyRequest(UUID sourceId, String name, String category, Integer retentionDays,
 Integer archiveAfterDays, Integer deleteAfterDays, Boolean approvalRequired, Boolean active) {}
record PolicyPatchRequest(String name, String category, Integer retentionDays,
 Integer archiveAfterDays, Integer deleteAfterDays, Boolean approvalRequired, Boolean active) {}
record EvaluationRequest(UUID policyId) {}

// retention.RetentionService — retention developer
JsonNode createPolicy(RetentionModels.PolicyRequest request, UUID actorUserId, String ip, String traceId);
JsonNode patchPolicy(UUID id, RetentionModels.PolicyPatchRequest request, UUID actorUserId, String ip, String traceId);
PageResponse<JsonNode> policies(UUID sourceId, int page, int size);
JsonNode evaluate(RetentionModels.EvaluationRequest request, UUID actorUserId, String ip, String traceId);
PageResponse<JsonNode> actions(UUID sourceId, UUID policyId, String status, int page, int size);
JsonNode approve(UUID id, UUID actorUserId, String ip, String traceId);
JsonNode execute(UUID id, UUID actorUserId, String ip, String traceId);

// audit.AuditService — retention developer; record joins caller tx (MANDATORY)
void record(UUID actorUserId, String action, String resourceType, UUID resourceId,
 JsonNode beforeState, JsonNode afterState, String ip, String traceId);
PageResponse<JsonNode> history(UUID actorUserId, String action, String resourceType,
 UUID resourceId, Instant from, Instant to, int page, int size);

// events.EcologyEventOutbox — kafka developer; enqueue joins caller tx (MANDATORY)
void enqueue(String eventType, UUID aggregateId, JsonNode payload, String correlationId);
// events.MeasurementReadModelService — kafka developer
JsonNode latest(UUID serverId);
```

Корень Monitoring `com.bank.dcp.monitoring`: `kafka.MeasurementEventOutbox.enqueue(EnergyMeasurement measurement)` присоединяется к caller tx и сам извлекает безопасный request/job correlation id (request attribute dcp.requestId, либо нормализованный X-Request-Id, иначе UUID). Writer не читает чужую БД. Publisher/consumer внутренние классы свободны внутри owned_paths.

Audit action codes: INVENTORY_SUCCEEDED, INVENTORY_FAILED (после rollback в собственной failed-job tx), POLICY_CREATED, POLICY_UPDATED, RETENTION_EVALUATED, RETENTION_APPROVED, RETENTION_EXECUTED. ResourceType: INVENTORY_JOB/RETENTION_POLICY/RETENTION_ACTION. `record` не открывает REQUIRES_NEW при успехе: audit failure должен откатывать действие. No-op replay не создаёт повторный audit.

## 9. Owned paths и порядок интеграции

`E=services/ecology-service/src/main/java/com/bank/dcp/ecology`, `M=services/monitoring-service/src/main/java/com/bank/dcp/monitoring`, `ET/MT` соответствующие test/java roots. Разработчики работают в отдельных child branches/worktree от общей ветки; не main, не чужой worktree. Каждый сохраняет чужие изменения. Никакие production placeholders для отсутствующего соседнего модуля не коммитятся.

| Исполнитель | Только owned_paths | Зависимости |
| --- | --- | --- |
| blockers | `M/common/MonitoringExceptionHandler.java`, новые `M/common/MonitoringRequestContextFilter.java`, `M/common/MonitoringProblems.java`; `M/dashboard/DashboardService.java`; `E/analytics/AnalysisService.java`, `E/scoring/ScoringService.java`; `MT/common/**`, `MT/dashboard/**`, `ET/analytics/**`, `ET/scoring/**` | Без общих migration/config/security/YAML изменений |
| kafka | `M/kafka/**`, `M/measurement/service/MeasurementService.java`, `M/collector/CollectorSyncService.java`, monitoring SQL migration/rollback `004-outbox.sql`; `E/events/**`, ecology SQL migration/rollback `006-events.sql`; `MT/kafka/**`, `ET/events/**` | Root POM/config/master; не меняет monitoring errors/dashboard или Ecology catalog |
| inventory | `E/inventory/**` **кроме controller/**, ecology SQL migration/rollback `004-inventory.sql`; `ET/inventory/**` | Fixed AuditService и EcologyEventOutbox; каталог обновляет JDBC по договорённой локальной схеме, старые catalog classes не меняет |
| retention | `E/retention/**` **кроме controller/**, `E/audit/**` **кроме controller/**, ecology SQL migration/rollback `005-retention-audit.sql`; `ET/retention/**`, `ET/audit/**` | Таблицы DEMO из004, AuditService владеет этим модулем; bytes operations выполняет JDBC по схеме004 |
| root edge integration | Все POM/application.yml/master changelogs; все новые controllers, существующие security classes Gateway/Monitoring/Ecology; ручные OpenAPI; existing migration/OpenAPI tests; README/docs/runbook/status | Только после контрактов, координация для добавления master+deps до meaningful full tests |
| QA | Новые `ET/acceptance/inventoryretention/**`, `MT/acceptance/**`; `docs/reviews/ecology-inventory-retention.md` | Независимые regressions и полный clean verify после всех merges |

Конкретные новые SQL-файлы находятся в existing `src/main/resources/db/changelog/sql/{migration,rollback}/`. Root не редактирует worker-owned service во время fan-out. Если нужно изменить shared contract — остановиться и сообщить root, а не расширять owned_paths молча.

Порядок: контракт commit → параллельные четыре core задачи → root сводит и интегрирует dependencies/migrations/HTTP/security/YAML → independent QA → исправления владельцами → полный Java21Docker clean verify → PR общей feature→main без автоматического merge. При временной недоступности соседнего класса worker может подготовить код, затем попросить root merge зависимость для компиляции; локальные duplicate stubs запрещены.

## 10. Критерии приёмки

1. Monitoring malformed JSON/query/path/validation/conflict/unexpected exceptions имеют безопасный единый envelope и корреляцию, без внутреннего текста/SQL; положительные API не регрессируют. Dashboard over-limit400 до репозитория, границы1000/1001 buckets и366суток проверены.
2. Новые age/dedup/category поля доступны HTTP summary/metrics, legacy null не нарушает snapshots; known/unknown/empty fixture и модельный factor1/2 проверены.
3. Все три write paths измерений атомарно создают outbox, import replay не дублирует; принудительная ошибка outbox insert откатывает measurement и ключ. Disabled transport не требует broker и не выключает capture.
4. Настоящие PostgreSQL+Kafka: publisher delivery, брокерный retry/recovery, duplicate event inbox, out-of-order/tie latest, bad JSON/version→DLT; DLT send failure не приводит к подтверждению offset. Producer publish mark только после ack.
5. DEMO source scan автоматически получает metadata реальных fixture payloads; повторные scan/idempotency-key стабильны, collision manual externalId409, unsupported422, failed run сохраняет журнал после rollback и не оставляет частичный каталог/outbox/audit.
6. Policies validation/PATCH/version; evaluate duplicate reuse/stale cancellation; category/time/future retention guard; ручные/чужие objects не исполняются.
7. Pending execute422; allowed approval; archive действительно переносит bytes, delete действительно убирает bytes; repeats idempotent; stale policy/object422; audit failure откатывает bytes/action; scan после удаления не resurrect.
8. Approval/execute races сериализованы source→policy→action; audit actor берётся из JWT; матрица ролей всех12 новых method/path проверяется напрямую и Gateway. Чужие identity headers не подменяют actor.
9. Liquibase upgrade001–003 с данными→004/005/006→rollback новых→reapply сохраняет старые данные; Monitoring004 аналогично. Новые DB constraints и FK работают.
10. OpenAPI46 Ecology mappings, плюс прежние Monitoring/Auth/Gateway без регрессий, JSON/YAML/source equality/UI/disabled. Полный Java21Docker `mvn -B -ntp -f pom.xml clean verify` с нулём failures/errors/skipped; QA report фиксирует реальные counts и границы. Runbook показывает inventory→analysis→policy→evaluate→approve→archive/delete→audit и measurement→Kafka→latest, включая opt-in settings.
