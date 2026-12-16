# Каталог Ecology: ручные источники и объекты данных

Статус: контракт зафиксирован для реализации. Основа — `origin/main` (`2727688`), PDF ТЗ §9.1–9.3 и согласованный этап ручного каталога. Пользователь подтвердил перечисления ниже и soft delete: запись сохраняется, `DELETE` устанавливает `INACTIVE`.

## 1. Объём и решения

Реализовать десять REST-операций для источников и объектов каталога, собственную `ecology_db`, Liquibase, фильтры и серверную пагинацию, JWT/RBAC в Ecology и Gateway, ручной OpenAPI. Базовый путь **`/api/v1/ecology`** исключает конфликт с Monitoring `/api/v1/sources`.

Внешние коннекторы, inventory jobs, Kafka, анализ/qualityScore, индекс, retention execution, внешнее удаление, аудит и кеширование в этот этап не входят. `ARCHIVED` — только ручная отметка метаданных; приложение не перемещает внешние данные.

Зафиксированные enum (строгое написание, неизвестное значение даёт 400):

- `DataSourceType`: `DATABASE`, `OBJECT_STORAGE`, `FILE_SYSTEM`, `API`, `OTHER`.
- `DataSourceStatus`: `ACTIVE`, `INACTIVE`, `UNAVAILABLE`.
- `DataObjectStatus`: `ACTIVE`, `INACTIVE`, `ARCHIVED`.

У новых записей статус `ACTIVE`. При `DELETE` статус становится `INACTIVE`; повторный `DELETE` существующей неактуальной записи даёт 204. Неизвестный UUID — 404. Строки и внешние ключи сохраняются. Источник не удаляет и не меняет статусы своих объектов каскадно. `PATCH status=ACTIVE` позволяет вернуть запись в актуальное состояние.

ASSUMPTION, принято оркестратором: название источника не уникально; внешний ID объекта обязателен и уникален внутри источника среди всех статусов. Это сохраняет идентичность soft-deleted объекта: повторное создание той же пары даёт 409, восстановление выполняется PATCH существующей записи.

## 2. Схема БД и миграция

Все таблицы только в `ecology_db`; UUID PK генерируются приложением. UTC timestamps — `timestamptz`. Доступа к БД Auth/Monitoring и межбазовых FK нет.

### `data_sources`

| Поле | Тип | Правило |
| --- | --- | --- |
| `id` | uuid | PK |
| `name` | varchar(150) | NOT NULL, trim, непустое |
| `type` | varchar(32) | NOT NULL, CHECK по `DataSourceType` |
| `external_ref` | varchar(255) | nullable; только метаданные, URL не вызывается |
| `owner_user_id` | uuid | nullable opaque Auth reference, без проверки существования пользователя |
| `department` | varchar(150) | nullable |
| `status` | varchar(20) | NOT NULL, CHECK по `DataSourceStatus` |
| `created_at`, `updated_at` | timestamptz | NOT NULL, серверное время |

Индексы: `(status, name, id)`, `(type, status)`, `(owner_user_id)`. Уникального индекса на name нет.

### `data_objects`

| Поле | Тип | Правило |
| --- | --- | --- |
| `id` | uuid | PK |
| `source_id` | uuid | NOT NULL FK `data_sources(id)`, ON DELETE RESTRICT |
| `external_object_id` | varchar(255) | NOT NULL, trim, непустое; UNIQUE `(source_id, external_object_id)` |
| `name` | varchar(255) | NOT NULL, trim, непустое |
| `data_type` | varchar(64) | NOT NULL, trim, непустое; произвольный тип данных, не enum источника |
| `category` | varchar(100) | nullable |
| `owner_ref` | varchar(255) | nullable непрозрачный идентификатор владельца |
| `size_bytes`, `record_count` | bigint | nullable = неизвестно; CHECK >= 0 |
| `created_at_source`, `modified_at_source`, `last_accessed_at`, `retention_until` | timestamptz | nullable, сведения источника |
| `checksum_sha256` | varchar(64) | nullable, ровно 64 hex символа; сохраняется lowercase |
| `parent_object_id` | uuid | nullable FK `data_objects(id)`, ON DELETE RESTRICT |
| `version_no` | integer | nullable = неизвестно; CHECK >= 1 |
| `is_derived` | boolean | NOT NULL, default false |
| `metadata` | jsonb | nullable JSON object, CHECK jsonb_typeof(metadata) = 'object' |
| `discovered_at`, `updated_at` | timestamptz | NOT NULL, серверное время; discoveredAt неизменяемо |
| `status` | varchar(20) | NOT NULL, CHECK по `DataObjectStatus` |

Индексы: уникальный `(source_id, external_object_id)`; `(source_id, status, id)`; `(status, name, id)`; `(checksum_sha256)`; `(last_accessed_at)`; `(created_at_source)`; `(parent_object_id)`. FK и CHECK обеспечивают базовую целостность при прямой записи. Правила активности источника/родителя проверяются сервисом под lock.

`sourceId`, `externalObjectId`, `parentObjectId` задаются только при создании и не меняются PATCH. Родитель должен существовать, иметь тот же sourceId и статус ACTIVE. Новая запись с UUID ещё не существует, поэтому ссылка на существующего родителя и неизменяемость parent исключают циклы. Удаление родителя сохраняет детей и связи; внешний объект не затрагивается.

Расширение PDF: `data_objects.updated_at` добавлено для времени изменения ручных метаданных. Неизвестные размеры/времена/версия не заменяются фиктивными нулями/текущим временем.

Liquibase: `src/main/resources/db/changelog/db.changelog-master.yaml` и отдельный changeset `001-ecology-catalog` с forward SQL и rollback SQL. Rollback удаляет сначала data_objects, затем data_sources; PostgreSQL удаляет индексы/constraints вместе с таблицами. Требует остановленного Ecology; уничтожает только каталог этой фичи. Интеграционный тест проверяет apply → rollback → reapply. Существующие миграции других модулей не меняются.

## 3. REST-контракт

Content-Type запросов/ответов — `application/json`, UUID canonical strings, Instant ISO-8601 с offset, выдача UTC. Никаких JPA entities в ответах.

| Метод и URI | Request | Успех |
| --- | --- | --- |
| GET `/api/v1/ecology/sources` | фильтры и пагинация ниже | 200 `PageResponse<DataSourceResponse>` |
| POST `/api/v1/ecology/sources` | `DataSourceCreateRequest` | 201 `DataSourceResponse` |
| GET `/api/v1/ecology/sources/{id}` | `includeInactive=false` | 200 `DataSourceResponse` |
| PATCH `/api/v1/ecology/sources/{id}` | `DataSourcePatchRequest` | 200 `DataSourceResponse` |
| DELETE `/api/v1/ecology/sources/{id}` | без тела | 204 без тела |
| GET `/api/v1/ecology/data-objects` | фильтры и пагинация ниже | 200 `PageResponse<DataObjectResponse>` |
| POST `/api/v1/ecology/data-objects` | `DataObjectCreateRequest` | 201 `DataObjectResponse` |
| GET `/api/v1/ecology/data-objects/{id}` | `includeInactive=false` | 200 `DataObjectResponse` |
| PATCH `/api/v1/ecology/data-objects/{id}` | `DataObjectPatchRequest` | 200 `DataObjectResponse` |
| DELETE `/api/v1/ecology/data-objects/{id}` | без тела | 204 без тела |

### DTO и поля

`DataSourceCreateRequest`: `{name, type, externalRef?, ownerUserId?, department?}`. Обязательны name/type. Ответ `DataSourceResponse`: `{id,name,type,externalRef,ownerUserId,department,status,createdAt,updatedAt}`.

`DataSourcePatchRequest`: `{name?,type?,externalRef?,ownerUserId?,department?,status?}`.

`DataObjectCreateRequest`: `{sourceId,externalObjectId,name,dataType,category?,ownerRef?,sizeBytes?,recordCount?,createdAtSource?,modifiedAtSource?,lastAccessedAt?,retentionUntil?,checksumSha256?,parentObjectId?,versionNo?,isDerived?,metadata?}`. Обязательны sourceId/externalObjectId/name/dataType. isDerived по умолчанию false. Ответ `DataObjectResponse`: те же поля + `{id,discoveredAt,updatedAt,status}`. Значения optional полей могут быть JSON null.

`DataObjectPatchRequest`: `{name?,dataType?,category?,ownerRef?,sizeBytes?,recordCount?,createdAtSource?,modifiedAtSource?,lastAccessedAt?,retentionUntil?,checksumSha256?,versionNo?,isDerived?,metadata?,status?}`. sourceId/externalObjectId/parentObjectId в PATCH запрещены.

PATCH использует действующее соглашение Auth/Monitoring: отсутствующее поле или JSON null **не меняет** значение, `{}` возвращает текущий DTO. Optional строки trim; строка только из пробелов нормализуется в null (таким образом optional строки можно очистить пустой строкой). Обязательные строки не могут быть blank. `metadata: {}` очищает содержимое JSON object; `metadata: null` не меняет поле. Числа/UUID/временные поля нельзя очистить null в этом MVP. Это частичный update, не JSON Merge Patch.

Неизвестные JSON-поля запросов и попытка передать immutable/server-controlled поля отклоняются 400; никаких тихо проигнорированных sourceId/id/status при create. Не требуется глобально менять Jackson во всех сервисах: настройка strict unknown properties только Ecology.

Валидация: длины соответствуют БД; числовые поля неотрицательны, versionNo >= 1, checksum = 64 hex (normalization lowercase), metadata только JSON object. При наличии createdAtSource и modifiedAtSource требуется createdAtSource <= modifiedAtSource; после PATCH проверяется совокупное состояние. Другие временные метки могут отсутствовать, в том числе будущий retentionUntil. Нет автоматического вычисления checksum, размера, доступа или derived lineage. isDerived и parentObjectId самостоятельные метаданные, без неописанных дополнительных ограничений.

### Списки, фильтры и неактуальные записи

Оба списка: `page=0`, `size=20` (1..100), один `sort=field,asc|desc` (default `name,asc`). Невалидная page/size/direction/число частей/неподдерживаемое поле сортировки → 400. В конце всегда добавляется `id ASC` для устойчивого порядка. Пагинация, count, sort и фильтры выполняются в SQL, не в памяти.

`PageResponse<T>`: `{items:[...],page:0,size:20,totalElements:0,totalPages:0}`. page за пределами выборки возвращает пустые items и реальные totals. Пустая выборка totalPages=0.

Источники: `name`, `type`, `ownerUserId`, `department`, `status`, `includeInactive=false`.

Объекты: `sourceId`, `name`, `category`, `dataType`, `owner`, `checksum`, `createdFrom`, `createdTo`, `modifiedFrom`, `modifiedTo`, `minSizeBytes`, `maxSizeBytes`, `lastAccessedFrom`, `lastAccessedTo`, `status`, `includeInactive=false`.

Для обоих списков без status и includeInactive=false выбираются только ACTIVE; явный status выбирает указанное значение; includeInactive=true без status включает все статусы. Явный status имеет приоритет над includeInactive. GET карточки без includeInactive для любого не-ACTIVE статуса возвращает 404; includeInactive=true открывает существующую неактуальную карточку тем же read-ролям. Объекты фильтруются по своему статусу; деактивация источника не скрывает и не изменяет его объекты автоматически.

Строковые name/category/department/owner — trim + case-insensitive substring; dataType — trim + case-insensitive equality. Символы `%`/`_` трактуются буквально, пользователь не задаёт SQL LIKE wildcard. Пустой строковый фильтр игнорируется. checksum — точное сравнение после lowercase и проверки 64 hex. UUID/enum/Instant parse ошибки дают 400. Диапазоны включительные, lower <= upper, min/max size >= 0; неизвестные NULL значения не совпадают с range-фильтром. Фильтры комбинируются AND, неизвестный sourceId в фильтре даёт пустой список.

Sort источников: `name`, `type`, `status`, `department`, `createdAt`, `updatedAt`.

Sort объектов: `name`, `sizeBytes`, `recordCount`, `createdAtSource`, `modifiedAtSource`, `lastAccessedAt`, `discoveredAt`, `updatedAt`, `status`, `versionNo`. `qualityScore` отсутствует до реализации анализа и даёт 400 как неподдерживаемая сортировка. Для nullable-полей действует порядок PostgreSQL (ASC NULLS LAST, DESC NULLS FIRST).

Пример:

```json
{"sourceId":"75a21891-b5db-4a55-9115-6401c106ca44","externalObjectId":"reports/2026.csv","name":"Отчёт 2026","dataType":"CSV","sizeBytes":1048576,"metadata":{"origin":"manual"}}
```

## 4. Транзакции и конкуренция

Все записи меняются в `@Transactional`. Любая операция записи source/object сначала блокирует строку источника `PESSIMISTIC_WRITE` до окончания транзакции. Это намеренно простая сериализация ручных изменений одного источника; разные источники независимы.

1. Source PATCH/DELETE: `DataSourceRepository.findByIdForUpdate(id)` → изменение → flush/commit. Source POST создаёт новую строку без предварительного lock.
2. Object POST: lock source → проверить ACTIVE → проверить внешний ID → проверить родителя → сохранить объект.
3. Object PATCH/DELETE: **сначала scalar projection** `DataObjectRepository.findSourceIdById(id)` (не загрузка managed entity), затем lock source, только затем `findById(id)` объекта. Это исключает устаревшее состояние из persistence context и lost update после ожидания lock.
4. Object POST/PATCH требуют ACTIVE source; inactive/unavailable → 422. Object DELETE разрешён при любом статусе существующего source, чтобы можно было помечать устаревшие метаданные неработающего источника.
5. Неактуальный объект можно PATCH/реактивировать, если source ACTIVE. Source DELETE не каскадирует объекты. Повтор DELETE остаётся 204, timestamps не нужно искусственно обновлять при no-op.
6. Уникальность пары охраняет DB constraint, включая конкурентные транзакции; conflict переводится в безопасный 409 без SQL/constraint текстов. Проверки приложения не заменяют constraints. Parent immutable + source lock защищают одновременную проверку/деактивацию родителя.

Не добавлять distributed lock/Redis/Kafka или общую блокировку всей таблицы. Внутренний @Version не требуется при обязательной описанной сериализации всех write paths.

## 5. JWT, роли и ошибки

GET обеих групп: `ADMIN`, `DATA_STEWARD`, `AUDITOR`. POST/PATCH/DELETE: `ADMIN`, `DATA_STEWARD`. `STORAGE_ADMIN` и `USER` без дополнительной роли доступа не имеют. Это PDF §9.2, не матрица телеметрии Monitoring.

Gateway добавляет route `/api/v1/ecology/**` к `${ECOLOGY_SERVICE_URI:http://localhost:8083}` **перед** общим Monitoring route `/api/v1/**`, без StripPrefix. Правила ролей для точных collections и `/{id}` добавляются до denyAll; новые неподдерживаемые подпути не открываются. Старый `/api/v1/sources/**` сохраняет Monitoring target и роли.

Ecology независимо проверяет RS256 signature, issuer, audience, обязательный exp и срок с нулевым skew по образцу Monitoring. Claims roles преобразуются в `ROLE_*`. Параметры `auth.jwt.public-key-location=${AUTH_JWT_PUBLIC_KEY_FILE:file:/run/secrets/auth-jwt-public.pem}`, issuer `dcp-auth`, audience `dcp-api`. Caller-supplied X-User headers не используются. JWT security stateless, CSRF для bearer API отключён, CORS сохраняется на Gateway.

GET `/actuator/health` и `/actuator/info` доступны как в Monitoring. GET документации доступен анонимно только при docs.enabled=true. При false закрыты docs/UI/assets, в том числе при JWT и versioned WebJar URL. Непредусмотренные HTTP/API пути deny by default.

Ecology ProblemDetail имеет единый контракт для security и application: `{type:"about:blank",title,status,code,message,traceId,timestamp,details:[]}`; content-type `application/problem+json`. traceId = непустой X-Request-Id либо сгенерированный UUID; timestamp UTC. Validation details — массив `{field,message}` без rejectedValue и внутренних исключений. Не включать SQL, пароли/токены или stacktrace. Рефакторить общий формат других сервисов не требуется.

| HTTP | code | Ситуация |
| --- | --- | --- |
| 400 | VALIDATION_ERROR | поля/JSON/query/UUID/date/enum/page/sort, immutable/unknown поля |
| 401 | AUTHENTICATION_ERROR | нет JWT, неверная подпись/iss/aud/exp |
| 403 | AUTHORIZATION_ERROR | валидный JWT без роли |
| 404 | NOT_FOUND | source/object/parent отсутствует; non-ACTIVE карточка без includeInactive |
| 409 | RESOURCE_CONFLICT | дубликат source/externalObjectId либо нарушение DB целостности |
| 422 | BUSINESS_RULE_VIOLATION | source не ACTIVE для create/patch object; parent другой source или не ACTIVE |
| 500 | INTERNAL_ERROR | непредвиденная ошибка без внутренних подробностей |

Неподдерживаемые методы/Content-Type остаются стандартными 405/415 с ProblemDetail если проходят security; пользовательские бизнес-операции PUT не добавляются.

## 6. Точные Java-контракты между исполнителями

Пакет корня `com.bank.dcp.ecology`. Public классы и record, без Lombok/MapStruct: существующий Ecology POM не требует новых processor зависимостей.

Persistence владеет enum в `common.enums`: `DataSourceType`, `DataSourceStatus`, `DataObjectStatus` с указанными значениями. JPA entity `source.entity.DataSource`, `catalog.entity.DataObject`: поля соответствуют DTO camelCase; UUID ссылки скалярные (`sourceId`, `parentObjectId`), без JPA relationship/cascade. Java типы: UUID, String, enum, Long, Integer, primitive boolean isDerived, Instant; metadata `Map<String,Object>` с Hibernate JSON mapping. Нужны public no-arg constructor, обычные getters/setters, в том числе `isDerived()`/`setDerived(boolean)`. IDs и серверные timestamps инициализируются lifecycle callbacks; сервису разрешено явно задать UUID до save. `getId()`, `getSourceId()`, `getStatus()` и остальные getters именуются стандартно; для boolean используется `isDerived()`.

`source.repository.DataSourceRepository extends JpaRepository<DataSource,UUID>, JpaSpecificationExecutor<DataSource>`:

```java
@Lock(LockModeType.PESSIMISTIC_WRITE)
@Query("select s from DataSource s where s.id = :id")
Optional<DataSource> findByIdForUpdate(@Param("id") UUID id);
```

`catalog.repository.DataObjectRepository extends JpaRepository<DataObject,UUID>, JpaSpecificationExecutor<DataObject>`:

```java
boolean existsBySourceIdAndExternalObjectId(UUID sourceId, String externalObjectId);
@Query("select o.sourceId from DataObject o where o.id = :id")
Optional<UUID> findSourceIdById(@Param("id") UUID id);
```

Core владеет всеми DTO records в `source.dto` и `catalog.dto`. Названия/поля Request/Response ровно из §3 (порядок record constructor — порядок перечисления полей); enum Java типы импортируются из `common.enums`. Optional nullable числовые/boolean поля Request используют wrappers; Response isDerived — primitive boolean. DTO не содержит io.swagger. Строгий Jackson unknown-field режим включается edge настройкой для Ecology; core не вводит собственный ObjectMapper bean.

Query filters — mutable bean классы для `@ModelAttribute`: `source.dto.DataSourceFilter` с `String name`, `DataSourceType type`, `UUID ownerUserId`, `String department`, `DataSourceStatus status`, `boolean includeInactive=false`; `catalog.dto.DataObjectFilter` с `UUID sourceId`, `String name/category/dataType/owner/checksum`, `Instant createdFrom/createdTo/modifiedFrom/modifiedTo/lastAccessedFrom/lastAccessedTo`, `Long minSizeBytes/maxSizeBytes`, `DataObjectStatus status`, `boolean includeInactive=false`. Стандартные getters/setters, временные поля `@DateTimeFormat(iso=DATE_TIME)`.

Сервисы — `source.service.DataSourceService`, `catalog.service.DataObjectService`; constructor injection, public методы:

```java
PageResponse<DataSourceResponse> list(DataSourceFilter filter, int page, int size, String sort);
DataSourceResponse getById(UUID id, boolean includeInactive);
DataSourceResponse create(DataSourceCreateRequest request);
DataSourceResponse patch(UUID id, DataSourcePatchRequest request);
void deactivate(UUID id);
// те же имена методов в DataObjectService с DataObject* типами
```

`common.PageResponse<T>` — record `(List<T> items, int page, int size, long totalElements, int totalPages)`; core реализует conversion из Spring Page. Контроллеры `source.controller.DataSourceController`, `catalog.controller.DataObjectController` используют сервисы; page/size/sort — явные `@RequestParam` с defaults §3, фильтры `@ModelAttribute`; PATCH/POST `@Valid @RequestBody`. Фильтрация через Specifications в core пакетах `source.service`/`catalog.service`, pagination helper в `common.validation`. Не создавать зависимости persistence -> DTO/service/security.

`common.exception`: `InvalidRequestException`, `ResourceNotFoundException`, `ResourceConflictException`, `BusinessRuleViolationException`, все RuntimeException с public constructor `(String message)`. `common.EcologyExceptionHandler` и `common.ProblemResponses` (public helper для записи security ProblemDetail при необходимости) принадлежат core; edge может реализовать свой security writer без зависимости на helper, сохраняя один JSON-контракт. Другие имена общих helper допустимы только внутри ownership core и не меняют перечисленные публичные интерфейсы.

## 7. Runtime и ручной OpenAPI

Ecology POM: добавить Liquibase, PostgreSQL runtime, Spring Security/resource server, testcontainers PostgreSQL/JUnit и spring-security-test для тестов; версии из Spring Boot BOM. Не добавлять Swagger Java dependencies. Сохранить существующий WebJar и Jackson YAML.

application.yml: убрать исключения JDBC/JPA, настроить `ECOLOGY_DB_URL` (default `jdbc:postgresql://localhost:5432/ecology_db`), `ECOLOGY_DB_USERNAME`/`ECOLOGY_DB_PASSWORD` с existing POSTGRES fallbacks, ddl-auto=validate, open-in-view=false, timezone UTC, Liquibase master. Сохранить `spring.web.resources.add-mappings=false`, docs.enabled и все документационные HTTP адреса. Kafka/Redis connection не нужен каталогу и не должен стать условием запуска.

`services/ecology-service/src/main/resources/openapi/ecology-service.yaml` редактируется вручную: 10 операций с русскими summary/tags/descriptions, схемы DTO/page/problem, все фильтры/defaults/enum/ограничения, includeInactive, PATCH null semantics, роли и реальные ответы. OAS 3.0.3, servers `/`, локальные разрешимые `$ref`, уникальные operationId. Никаких аннотаций/генерации по Java. Gateway Swagger proxy уже существует и должен продолжать работать.

## 8. Декомпозиция и строгие owned_paths

Общая ветка `feature/ecology-catalog`; child ветки от неё в отдельных worktree. Каждый разработчик сохраняет только свои изменения и сообщает о необходимости изменения контракта оркестратору. Никто не редактирует файлы вне owned_paths и не откатывает чужие изменения.

| Исполнитель | owned_paths | Результат |
| --- | --- | --- |
| persistence | `services/ecology-service/src/main/resources/db/changelog/**`; `services/ecology-service/src/main/java/com/bank/dcp/ecology/common/enums/**`; `.../source/entity/**`; `.../source/repository/**`; `.../catalog/entity/**`; `.../catalog/repository/**`; тесты `services/ecology-service/src/test/java/com/bank/dcp/ecology/persistence/**` | schema/rollback, enum, entities, repository methods, DB constraints и миграционные тесты |
| core-api | `services/ecology-service/src/main/java/com/bank/dcp/ecology/source/{dto,service,controller}/**`; `.../catalog/{dto,service,controller}/**`; `.../common/PageResponse.java`; `.../common/EcologyExceptionHandler.java`; `.../common/ProblemResponses.java`; `.../common/exception/**`; `.../common/validation/**`; тесты `services/ecology-service/src/test/java/com/bank/dcp/ecology/catalog/**` | CRUD, DTO, фильтры/sort/page, транзакции/locks, business validation, безопасные ошибки и интеграционные тесты |
| edge-security-docs | `gateway/api-gateway/**`; `services/ecology-service/pom.xml`; `services/ecology-service/src/main/resources/application.yml`; `services/ecology-service/src/main/resources/openapi/**`; `services/ecology-service/src/main/java/com/bank/dcp/ecology/security/**`; `services/ecology-service/src/main/java/com/bank/dcp/ecology/docs/**`; тесты `services/ecology-service/src/test/java/com/bank/dcp/ecology/security/**`, два существующих `EcologyOpenApiIntegrationTest.java`, `EcologyOpenApiDisabledTest.java` и новый `AbstractEcologyIntegrationTest.java` в их пакете; `README.md`; `docs/implementation-status.md`; `docs/runbooks/ecology-catalog.md`; `docs/runbooks/swagger.md`; `docs/runbooks/auth-monitoring-local.md` | runtime dependencies/config, JWT/RBAC+Gateway route, ручной YAML, адаптация прежних docs tests под реальную БД/security, инструкция запуска |
| analyst | `docs/specs/ecology-catalog.md` | настоящий контракт |

Относительные `.../` в таблице продолжают `services/ecology-service/src/main/java/com/bank/dcp/ecology`. Core не владеет common/enums. Persistence не меняет POM/config. Edge не меняет DTO/entities/services. Корневой POM не меняется без конкретной необходимости и решения оркестратора. Разработчики могут собирать свои части после интеграции зависимостей оркестратором; временный недостающий код не заменять дублирующими заглушками в финальной ветке.

Шаги: (1) persistence создаёт schema и Java contracts; (2) core реализует CRUD по интерфейсам, edge параллельно готовит runtime/security/routes/YAML; (3) оркестратор объединяет дочерние ветки последовательно; (4) QA проверяет стыковку и полный reactor. Критический путь — контракты → persistence/core интеграция → DB/HTTP tests → PR. Оценка относительного объёма: persistence 3 SP, core 5 SP, edge 3 SP, QA 3 SP; это планирование, не обещание календарного срока.

## 9. Критерии приёмки и meaningful проверки

1. PostgreSQL Testcontainers: Liquibase clean apply, JPA validate, rollback/reapply; CHECK/FK/unique constraints работают, таблицы других сервисов не меняются.
2. Реальный HTTP CRUD обеих групп: status201/200/204, DTO поля/timestamps, roundtrip JSON metadata, null unknown values; request invalid JSON/types/required fields/unknown/immutable fields даёт безопасный400.
3. Soft delete: строки и FK сохраняются; default lists/items скрывают non-ACTIVE, явные status/includeInactive читают их; повтор DELETE204, unknown404, PATCH ACTIVE восстанавливает, source deletion не каскадирует детей.
4. Object create/patch запрещены для inactive/unavailable source; parent nonexistent404, другой source/non-ACTIVE422; duplicate external identity409 даже для soft-deleted; недопустимые размеры/checksum/date ranges400.
5. Фильтры работают вместе, literal `%`/`_`, case-insensitive matching, inclusive time/size ranges, DB pagination/totals/tie-break; unsupported qualityScore/sort/page/size400.
6. Отдельные DB-транзакции: конкурентное создание одной пары даёт одну строку и409 второму; source deactivation и object create сериализуются; конкурентные PATCH разных полей сохраняют оба изменения (scalar lookup перед lock, без stale managed entity).
7. JWT: missing/expired/noexp/wrong issuer/audience/signature →401; роли проверены и напрямую Ecology, и на Gateway; AUDITOR только read, DATA_STEWARD/ADMIN write, USER/STORAGE_ADMIN denied. X-User-* не подменяют identity.
8. Gateway действительно направляет `/api/v1/ecology/...` в Ecology без rewrite, `/api/v1/sources` остаётся Monitoring; CORS и документационный proxy не регрессируют.
9. Прежние EcologyOpenApi integration/disabled тесты переходят с каркаса без БД на PostgreSQL и JWT; JSON/YAML/source equality, 10 бизнес mappings, refs/operationId/security, local UI initializer/assets, disabled анонимно и с JWT/versioned WebJar. Глобальный ObjectMapper strict unknown не ломает преобразование YAML.
10. Полный Java21 `mvn -B -ntp -f pom.xml clean verify` с Docker проходит. QA пишет конкретные результаты/ограничения в `docs/reviews/ecology-catalog.md`; PR из общей feature в main, без автоматического merge.

Runbook содержит команды запуска инфраструктуры и Ecology с public key, получение токена DATA_STEWARD/ADMIN, создание source/object, фильтр, деактивацию и чтение includeInactive. README и карта реализации отражают готовый каталог; оставшиеся Kafka/analysis/retention/frontend не объявляются готовыми.
