# Анализ Ecology, индекс и рекомендации

Статус: контракт зафиксирован 19.12.2026. База `origin/main` 16d683e, ТЗ §9/13/21, ручной каталог из PR13. Решения ниже приняты оркестратором для этапов 2+3. Изменять контракт без сообщения оркестратору запрещено.

## Границы и допущения

Ручной синхронный анализ метаданных Ecology без чтения контента, внешних коннекторов, Kafka, автоматического расписания, retention execution и React. Результат ограничен 5000 ACTIVE объектов ACTIVE источников; превышение 422, не усечённый успешный результат. `sourceId=null` означает глобальную область. Явный неизвестный source404, не ACTIVE422. Исторический снимок не переписывается при изменении каталога. Расчёт времени и все timestamps UTC, Java Instant. `asOf` задаётся сервером один раз в начале транзакции. Числа BigDecimal, HALF_UP, rates scale6, scores scale3, cost/energy scale6. Переполнение long отклоняется 422 с безопасной ошибкой. Результаты моделируют состояние каталога на момент запуска, а не физически измеренный эффект.

Quality basis=METADATA; counters реальных строк (`totalRecords`, `invalidRecordCount`) всегда null. Отсутствие известной величины не превращается в 0 или score100. Профиль качества и коэффициенты задаются явно; запуск без них разрешён с null соответствующих показателей. `volumeBudgetBytes` — явный параметр нормирования, не физический закон. Веса default V=.20,R=.30,F=.25,Q=.25; версия `metadata-v1`. Метод обосновывается формулами ниже.

Вместо отдельных duplicate_groups/members/dark/quality_results таблиц PDF результаты хранятся bounded JSONB документом неизменяемого запуска. Это явная адаптация схемы; страницы bounded arrays формируются в памяти, история runs/snapshots — SQL pagination. Полная metadata объектов не копируется, только результаты и необходимая проекция. qualityScore сортируется в `/quality/results` конкретного run; прежний catalog сортировку по qualityScore не получает: смешение текущих объектов и исторических scores исключено.

## API и роли

Все пути начинаются `/api/v1/ecology`. Существующие 10 операций каталога сохраняются.

| Метод/суффикс | Тело или query | Ответ |
|---|---|---|
| POST `/analysis/run` | AnalysisRequest |201 RunSummary|
| POST `/analysis/duplicates/run` | AnalysisRequest |201 RunSummary (тот же полный run)|
| POST `/analysis/dark-data/run` | AnalysisRequest |201 RunSummary (тот же полный run)|
| POST `/quality/check` | AnalysisRequest |201 RunSummary (тот же полный run)|
| GET `/analysis/runs` | sourceId?,page,size |200 PageResponse RunSummary|
| GET `/analysis/runs/{id}` | — |200 RunSummary|
| GET `/duplicates` | runId!,page,size |200 PageResponse DuplicateGroup|
| GET `/versions` | runId!,page,size |200 PageResponse VersionGroup|
| GET `/dark-data` | runId!,page,size |200 PageResponse DarkCandidate|
| GET `/quality/results` | runId!,page,size,sort=objectId,asc |200 PageResponse QualityResult|
| GET `/quality-profiles` | page,size |200 PageResponse QualityProfile|
| POST `/quality-profiles` | QualityProfileRequest |201 QualityProfile|
| POST `/recalculate` | RecalculateRequest |201 Metrics (создаёт run+metrics+index+recommendations атомарно)|
| GET `/metrics/current` | sourceId? |200 Metrics или 404|
| GET `/metrics/history` | sourceId?,page,size |200 PageResponse Metrics|
| GET `/index/current` | sourceId? |200 Index или 404|
| GET `/index/history` | sourceId?,page,size |200 PageResponse Index|
| GET `/storage-cost-profiles` | page,size |200 PageResponse CostProfile|
| POST `/storage-cost-profiles` | CostProfileRequest |201 CostProfile|
| GET `/energy-factors` | page,size |200 PageResponse EnergyFactor|
| POST `/energy-factors` | EnergyFactorRequest |201 EnergyFactor|
| GET `/recommendations` | snapshotId!,page,size |200 PageResponse Recommendation|
| POST `/recommendations/{id}/apply` | без тела |200 Recommendation (идемпотентная отметка)|
| GET `/reports/ecology` | snapshotId! |200 Report|

Page defaults0/20, size1..100, невалидные query400. Sort только quality results: objectId или qualityScore, asc/desc; null всегда last, tie objectId ASC. Остальные списки стабильны по createdAt DESC,id ASC; группы/кандидаты по id/objectId ASC. История current/latest по createdAt DESC,id DESC; sourceId фильтрует область точно, отсутствие sourceId означает global scope, не смешение всех source-specific runs.

POST run/recalculate/profiles: ADMIN,DATA_STEWARD. GET analysis/results: ADMIN,DATA_STEWARD,AUDITOR. GET quality-profiles/cost-profiles/energy-factors: ADMIN,DATA_STEWARD. GET metrics/index/recommendations: все 5 известных ролей USER,STORAGE_ADMIN,DATA_STEWARD,AUDITOR,ADMIN. Apply: ADMIN,DATA_STEWARD,STORAGE_ADMIN. Report: ADMIN,AUDITOR. Ecology и Gateway независимо проверяют точные method/path matchers; неизвестные пути denyAll. Существующие JWT/docs правила не ослаблять.

Обычный ProblemDetail существующего Ecology:400 VALIDATION_ERROR,401/403 security,404 NOT_FOUND,409 RESOURCE_CONFLICT,422 BUSINESS_RULE_VIOLATION,500 INTERNAL_ERROR. Неверные типы/unknown JSON/immutable поля 400; отсутствующая выбранная запись 404, неактивный профиль, scope mismatch, коэффициент вне периода, лимит/переполнение 422. Отсутствующие snapshots current404. Успешный пустой анализ разрешён, ratios/scores/indexnull. POST не обещает идемпотентность: каждый run новый. Apply никогда не удаляет объекты и не меняет снимок/индекс.

## Точные Java-контракты между разработчиками

Корень `com.bank.dcp.ecology`. Контроллеры принадлежат edge в `analytics.controller` и `scoring.controller`; бизнес-код разработчикам respective module. DTO намеренно используют JsonNode для immutable JSONB документов с точной структурой ниже; requests — records. Не вводить Java Swagger annotations. PageResponse — существующий common.PageResponse.

Analysis владеет `analytics.AnalysisModels` (public final class с nested public records):

```java
record AnalysisRequest(UUID sourceId, Integer staleDays, UUID qualityProfileId) {}
record QualityProfileRequest(String name, List<String> requiredFields,
 List<String> requiredMetadataKeys, List<String> allowedDataTypes, Long maxSizeBytes) {}
record AnalysisSnapshot(UUID id, UUID sourceId, Instant createdAt, JsonNode document) {}
```

`analytics.AnalysisService` public методы:

```java
AnalysisSnapshot run(AnalysisModels.AnalysisRequest request);
AnalysisSnapshot get(UUID id);
JsonNode summary(AnalysisSnapshot snapshot);
PageResponse<JsonNode> history(UUID sourceId, int page, int size);
PageResponse<JsonNode> results(UUID runId, String kind, int page, int size, String sort);
// kind duplicates, versions, darkData, qualityResults; sort null кроме qualityResults
JsonNode createProfile(AnalysisModels.QualityProfileRequest request);
PageResponse<JsonNode> profiles(int page, int size);
```

Scoring владеет `scoring.ScoringModels` nested public records:

```java
record Weights(BigDecimal volume, BigDecimal redundancy, BigDecimal freshness, BigDecimal quality) {}
record RecalculateRequest(UUID sourceId, Integer staleDays, UUID qualityProfileId,
 Instant periodStart, Instant periodEnd, Long volumeBudgetBytes, Weights weights,
 UUID costProfileId, UUID energyFactorId) {}
record CostProfileRequest(String name, String storageType, BigDecimal costPerGbMonth,
 String currency, String sourceReference, LocalDate validFrom, LocalDate validTo) {}
record EnergyFactorRequest(String name, BigDecimal energyKwhPerGbMonth,
 String sourceReference, LocalDate validFrom, LocalDate validTo) {}
```

`scoring.ScoringService` public методы:

```java
JsonNode recalculate(ScoringModels.RecalculateRequest request);
JsonNode current(UUID sourceId, String kind); // metrics,index
PageResponse<JsonNode> history(UUID sourceId, String kind, int page, int size);
JsonNode createCostProfile(ScoringModels.CostProfileRequest request);
PageResponse<JsonNode> costProfiles(int page, int size);
JsonNode createEnergyFactor(ScoringModels.EnergyFactorRequest request);
PageResponse<JsonNode> energyFactors(int page, int size);
PageResponse<JsonNode> recommendations(UUID snapshotId, int page, int size);
JsonNode apply(UUID recommendationId);
JsonNode report(UUID snapshotId);
```

Scoring вызывает analysis.run в собственной `@Transactional(isolation=REPEATABLE_READ)`; analysis.run standalone имеет ту же isolation. Не создавать REQUIRES_NEW: rollback scoring откатывает run вместе со всем расчётом. AnalysisSnapshot.document полностью описан ниже; scoring не читает живой каталог и не обращается к чужим repositories.

## Формулы и JSON документов

AnalysisRequest staleDays default90,1..3650. Профиль: name trim1..120; requiredFields whitelist `name,dataType,category,ownerRef,sizeBytes,recordCount,createdAtSource,modifiedAtSource,lastAccessedAt,retentionUntil,checksumSha256`; списки distinct максимум 32 элемента, metadata keys простые верхнего уровня непустые<=100. allowedDataTypes case-insensitive exact, список максимум 32. maxSizeBytes>=0. Пустые отсутствующие списки трактуются как[]; хотя бы одно правило обязательно. Профили immutable, active=true. Выбор профиля 404 еслинеизвестен.

Для каждого объекта required missing оценивает null/blank поля и null/blank metadata keys. invalid — dataType вне непустого allowed списка. contradiction — createdAtSource>modifiedAtSource при двух известных (обычный каталог это уже запрещает). anomaly — sizeBytes>maxSizeBytes при известных обоих. Критерии без правила/известного входа не оцениваются. QualityResult `{objectId,basis:"METADATA",evaluatedChecks,defectCount,qualityScore,totalRecords:null,invalidRecordCount:null}`; score=100*(1-defectCount/evaluatedChecks), null при 0. Общий qualityScore=100*(1-sum defects/sum checks), null без проверок; qualityCoverage=количество объектов с checks>0/objectCount, null пусто. Не выдавать качество записей как измеренное.

Exact duplicates: непустой одинаковый checksum среди>=2 объектов. Сортировать canonical по id строковому ASC. DuplicateGroup `{id,checksum,canonicalObjectId,memberIds,duplicateObjectIds,duplicateBytes}`: id стабильный строковый checksum, members включают canonical; duplicateObjectIds=все кроме canonical; duplicateBytes=sum known sizes duplicate IDs (null если любой sizeunknown). Никогда не вычислять новый checksum и не трактовать version как exact match.

Versions: lineage root по parentObjectId в snapshot; разрыв родителя за пределами выбранных ACTIVE объектов означает отдельный root текущегообъекта. Для каждого root>=2memberIDs создать VersionGroup `{id,rootObjectId,memberIds,currentObjectId}`, current понаибольшему известному versionNo затем idASC; есливсе неизвестны currentnull. Защита обхода<=5000, циклы 422. Versions informational, сами по себе не reclaim.

Dark/stale: lastAccessedAt известен и строго старше asOf-staleDays*24h. Unknown access не stale и отражён unknownAccessCount. Future access age0. Expired: retentionUntil строго раньше asOf. DarkCandidate `{objectId,sizeBytes,daysSinceAccess,recommendedAction:"REVIEW_ARCHIVE",confidence:null}`. Возраст от lastAccessedAt; avgAgeDays/maxAgeDays по известным, null безних. Expired IDs сохраняются отдельно. Дефект качества не означает удаление.

Analysis document:

```json
{"methodVersion":"metadata-v1","basis":"METADATA","catalogAsOf":"UTC instant",
 "staleDays":90,"qualityProfileId":null,"objectCount":0,"unknownSizeCount":0,"unknownAccessCount":0,
 "totalBytes":null,"duplicateBytes":null,"staleBytes":null,"expiredBytes":null,"reclaimableBytes":null,
 "duplicateRate":null,"staleRate":null,"expiredRate":null,"qualityScore":null,"qualityCoverage":null,
 "avgAgeDays":null,"maxAgeDays":null,"totalRecords":null,"invalidRecordCount":null,
 "categoryBytes":{},"objects":[],"duplicates":[],"versions":[],"darkData":[],"qualityResults":[],
 "duplicateObjectIds":[],"staleObjectIds":[],"expiredObjectIds":[],"reclaimableObjectIds":[]}
```

`objects` минимальная проекция `{id,sizeBytes,category}`. `totalBytes` сумма всех sizes есливсе известны, иначе null; пустая известная сумма 0. Аналогично subset sums (пустой subset0). reclaimable IDs union duplicate/stale/expired; нулевой unknownsize не подставлять. rates numerator/total при known total>0 иначе null. categoryBytes ключ category либо`UNCATEGORIZED`, значение null еслигруппаимеет unknownsize. RunSummary `{id,sourceId,createdAt,methodVersion,basis,catalogAsOf,objectCount,totalBytes,duplicateBytes,staleBytes,qualityScore}` безмассивов. GET history от summary.

Recalculate periodStart/End обязательны, start<end, длительность<=366 дней. Период относится к оценке хранения текущего snapshot, не historical reconstruction и не фильтр createdAt объектов. Профили должны покрывать весь период по UTC date (для end используем end-minus1ns inclusive); date validity inclusive. validTo>=validFrom. Coefficients>=0,<=1000000000, scale<=8; name/storageType/currency/sourceReference обязательны trim слимитами 120/32/3/1000; currency ровно 3uppercaseASCII. factor unit фиксирован kWh/GB/month. Выбор явно, никаких default marketprice. Нет profile→costnull, нет factor→energynull. Один profile/factor применяется ко всей выбраннойобласти, явное modelassumption.

V=100*max(0,1-totalBytes/volumeBudgetBytes), budget>0 иначе 400, без budgetVnull. R=100*(1-duplicateRate); F=100*(1-staleRate); Q=qualityScore. Все scores clamp0..100. weights>=0<=1, sum точно 1; любое поле null в переданном weights400; default каквыше. index=sum(weight*score), если любой score с weight>0unknown→indexnull; при objectCount0indexnull. Нулевые веса не требуют score. Не renormalize незаметно. completeness `{volume,redundancy,freshness,quality}` booleans. Итог Index `{id,snapshotId,analysisRunId,sourceId,volumeScore,redundancyScore,freshnessScore,qualityScore,integralIndex,weights,methodVersion,calculatedAt,completeness}`.

storedGB=totalBytes/1000000000; months=(periodEnd-periodStart)seconds/2592000; energy=storedGB*factor*months, cost=storedGB*price*months. Отдельно duplicateEnergyKwh и potentialSavingsCost/Energy по reclaimableunion. Не применять PUE. Metrics `{id,analysisRunId,sourceId,periodStart,periodEnd,createdAt,methodVersion,basis,catalogAsOf,totalBytes,duplicateBytes,staleBytes,expiredBytes,reclaimableBytes,duplicateRate,staleRate,expiredRate,qualityScore,qualityCoverage,totalRecords:null,invalidRecordCount:null,categoryBytes,growthBytes,estimatedStorageCost,estimatedStorageEnergyKwh,duplicateEnergyKwh,potentialSavingsCost,potentialSavingsEnergyKwh,currency,costProfileId,energyFactorId,costProfile,energyFactor,ecologyIndex}`. growthBytes=newtotal-previoustotal по latest metric той же scope, null безсравнения / unknown. Сохранять copies selectedprofiles/factors/weights, последующее состояние не влияет.

Одна recommendation на каждый reclaimable object, включая объекты с неизвестным размером: `{id,snapshotId,objectId,type,title,description,estimatedFreeBytes,estimatedCostReduction,estimatedEnergyKwhReduction,priority,status,createdAt,resolvedAt}`. type precedenceDUPLICATE_REVIEW>EXPIRED_REVIEW>STALE_REVIEW. Все title/description русские, приоритет HIGH для duplicate/expired,MEDIUMstale; statusOPEN→APPLIED отметкой, повтор APPLIED сохраняет resolvedAt. Unknownsize рекомендациятакжеможетбыть, freeBytesnull и estimatesnull; не терятькандидата. Суммапотенциаловне превышает union. Quality без reclaim доп. рекомендациив этом методе не создаёт; flags доступны qualityresults. Report `{metrics,index,recommendationsSummary:{total,open,applied},limitations:[...]}` изодного snapshot; recommendationstatus актуален, расчётные части immutable.

## БД / Liquibase

Миграция 002-analysis: `quality_profiles(id uuid PK,name varchar120 not null,active boolean not null,document jsonb not null,created_at timestamptz not null)`; `analysis_runs(id uuid PK,source_id uuid nullable FKdata_sources ON DELETE RESTRICT,created_at timestamptz not null,document jsonb not null)`. Индекс runs(source_id,created_at DESC,id). JSONB CHECKjsonb_typeof='object'. UUID/profile IDs и server fields в document не приниматьотклиента.

Миграция 003-scoring: `storage_cost_profiles`, `energy_factors` (id uuid PK,created_at timestamptz not null,document jsonb not null); `ecology_metric_snapshots(id uuid PK,analysis_run_id uuid not null UNIQUE FKanalysis_runs RESTRICT,source_id uuid nullable FKdata_sources RESTRICT,created_at timestamptz not null,document jsonb not null)`; `ecology_indexes(id uuid PK,snapshot_id uuid not null UNIQUE FKecology_metric_snapshots RESTRICT,document jsonb not null)`; `recommendations(id uuid PK,snapshot_id uuid not null FKecology_metric_snapshots RESTRICT,object_id uuid not null FKdata_objects RESTRICT,status varchar20 CHECK OPEN/APPLIED,created_at timestamptz not null,resolved_at timestamptz nullable,document jsonb not null,UNIQUE(snapshot_id,object_id))`. JSONBobjectCHECK везде; indexmetrics(source_id,created_at DESC,id), recommendations(snapshot_id,created_at,id). Recommendationapply rowlock или atomicUPDATE обеспечиваетидемпотентность.

ForwardSQL/rollback отдельнымифайлами sql/migration/002-analysis.sql,003-scoring.sql и sql/rollback с темиженазваниями; master включает 001,002,003 отдельными changeSet. Rollback003 удаляетсначала рекомендации/index/metrics,затем profiles;002runs затем qualityprofiles. Каталог 001 сохраняется; миграционныйтест apply001 сданными→upgrade→rollback2→reapply. Снимки append-only через application, application не предоставляет update/delete.

## Декомпозиция и owned_paths

Путиоткорнярепозитория, `J=services/ecology-service/src/main/java/com/bank/dcp/ecology`, `T=services/ecology-service/src/test/java/com/bank/dcp/ecology`.

| Разработчик | Строгие owned_paths | Результат / зависимость |
|---|---|---|
| analysis (5SP) | `J/analytics/**` кроме `J/analytics/controller/**`; `T/analytics/**`; только SQL002forward/rollback | AnalysisModels,AnalysisService,profiles,run engine,persistence,meaningfulunit/DBtests; беззависимости scoring |
| scoring (5SP) | `J/scoring/**` кроме `J/scoring/controller/**`; `T/scoring/**`; только SQL003forward/rollback | ScoringModels,ScoringService,persistence/formulas/history/recommendations; зависитотпубличного analysis контракта |
| edge (3SP) | `J/analytics/controller/**`; `J/scoring/controller/**`; `J/security/**`; `gateway/api-gateway/**`; `services/ecology-service/src/main/resources/db/changelog/db.changelog-master.yaml`; `services/ecology-service/src/main/resources/openapi/ecology-service.yaml`; `T/security/**`; `T/EcologyOpenApiIntegrationTest.java`; `README.md`; `docs/implementation-status.md`; `docs/runbooks/ecology-analysis.md` | HTTP/security/YAML/migrationmaster/runbook,обновить mappingcount34(10catalog+24new),не менять DTO/services |
| QA (3SP) | `T/acceptance/**`; `docs/reviews/ecology-analysis.md` | Независимое review/regressions/fullverify |

Не редактироватьодни файлы параллельно. Каждыйразработчикв childbranch/worktree отобщей feature/ecology-analysis; не main. Не Alone: сохранятьчужое. Публичные DTO/методысначала analysis/scoring разработчики, edge безвременныхдубликатов. Оркестратор сводит ветки, потом QA. Еслинужендругой ownedpath илисменаконтракта — остановиться и сообщить. Sharedcommon/catalogPOM не меняются без конкретной необходимости. Analyst владеет только нстоящейспецификацией.

## Приёмка

1. Детерминированные exactduplicates/canonical,versionslineage,stale90daysboundary,unknownvalues,overlapunion,неактивные исключены.
2. Metadataqualityknown/unknown,нет profile→null,реальные recordmetricsnull;новыепрофилинепереписывают run.
3. Ручнойрасчётна knownfixture проверяет 4scores/weights/index,decimalGB/30days/validity/currency;unknown/null/zero/invalidweights/budget/overflow.
4. Историясохраняетсяпри PATCH каталога;current возвращает scope точно;всечастипересчётаодной транзакцией,ошибка scoring не оставляет run.
5. Recommendationsunion бездвойногосчёта,apply идемпотентенине меняет catalog;report согласован.
6. APIvalidation/types/400/404/422,pagination/sort/limiter,ролькаждогоновогопути напрямуюи Gateway;unknownpathsclosed.
7. Upgrade/rollback/reapply ссохранением 001 данных;manualYAML/source/mappings/refs/UI/disabled безрегрессий.
8. Полный Java21Docker `mvn -B -ntp -f pom.xml clean verify`;QA отчётс counts/limitations;PRfeature→main безавтослияния.
