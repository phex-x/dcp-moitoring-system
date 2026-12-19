# Исправление подтверждённых блокеров API

Контракт зафиксирован оркестратором 19.12.2026 перед разработкой; база origin/main 7ef2b8d. Это независимый первый этап общей feature/ecology-inventory-retention. Дополняет существующие контракты Monitoring/Ecology; схемы БД и текущие пути не меняются.

## Monitoring errors

Все application/security errors используют application/problem+json и поля {type:"about:blank",title,status,code,message,traceId,timestamp,details:[]}. details=[{field,message}] без rejectedValue. Стандартный detail допустим как совместимое дополнительное поле, содержит только безопасное message. Валидный X-Request-Id [A-Za-z0-9._:-]{1,128} переиспользуется; иначе UUID. Response header X-Request-Id совпадает с traceId; request attribute dcp.requestId и MDC traceId устанавливаются до security и очищаются finally. Никаких parser exception.getMessage/SQL/stacktrace/введённых значений в 400/409/500.

400 VALIDATION_ERROR: JSON/types/binding/path/query/required params, enum/date/page/sort, ConstraintViolation/HandlerMethodValidation. Для собственных InvalidRequest допустимо безопасное сообщение приложения. 401 AUTHENTICATION_ERROR и403 AUTHORIZATION_ERROR сохраняют реальные правила ролей. 404 NOT_FOUND,409 RESOURCE_CONFLICT,422 BUSINESS_RULE_VIOLATION,405 METHOD_NOT_ALLOWED,415 UNSUPPORTED_MEDIA_TYPE. Явно распознанная недоступность БД503 DEPENDENCY_UNAVAILABLE. Неожиданные ошибки500 INTERNAL_ERROR с общей фразой. Details для binding type failures — «Некорректное значение», для Jakarta constraints — безопасное описание ограничения. Missing static resource404. Авторизация не ослабляется, пароли/токены не выводятся в новые логи.

## Dashboard bounds

Power-energy-series допускает максимум1000 календарных bucket включительно по UTC HOUR/DAY. bucketCount=truncated(to)-truncated(from) в выбранных единицах +1, from<=to; превышение400 до SQL. Null interval/direct call invalid400. Переполнение/невозможная временная граница также400, без500. Summary и series дополнительно ограничены периодом366суток. Server-status поведение сохраняется. Пустые buckets не генерируются, это ограничение максимального окна.

## Дополнение публичных метрик Ecology

В новые Analysis document, RunSummary и Metrics добавляются avgAgeDays,maxAgeDays,redundantCopyCount,deduplicationFactor,categoryDuplicateBytes. В Scoring report они доступны в metrics. Возраст рассчитывается существующим способом, неизвестные→null. redundantCopyCount=число duplicateObjectIds, в пустом run0. deduplicationFactor=totalBytes/(totalBytes-duplicateBytes), scale6 HALF_UP, только оба известны и denominator>0, иначе null. Это модель устранения дубликатов, не измерение физического сжатия. categoryDuplicateBytes — суммы sizeBytes только duplicate IDs по category/UNCATEGORIZED; если любой sizeunknown в группе, группаnull. Подмножество без членов не создаёт лишний category key. Union/savings/index алгоритмы не меняются.

Старые JSONB snapshots immutable: не переписывать и не пересчитывать. Новые поля у исторических документов отсутствовали → публично null (включая отсутствующие count/map); для новых пустыхrun count0,map{},agesnull,factornull. methodVersion metadata-v1 сохраняется, формулы индекса прежние. Age/metrics добавление additive, новых endpoint нет.

## Ownership и приёмка

Developer blockers: только services/monitoring-service/src/main/java/com/bank/dcp/monitoring/common/MonitoringExceptionHandler.java; новые common/MonitoringProblems.java и common/MonitoringRequestContextFilter.java; dashboard/DashboardService.java; services/ecology-service/src/main/java/com/bank/dcp/ecology/analytics/AnalysisService.java; scoring/ScoringService.java; тесты monitoring/src/test/java/com/bank/dcp/monitoring/blockers/** и ecology/src/test/java/com/bank/dcp/ecology/blockers/**. Можно использовать полный префикс services/monitoring-service и services/ecology-service для указанных test путей. Дочерняя ветка/worktree от общей. Ты не один: не менять другие файлы и не откатывать чужое. Если нужен другой путь — сообщить оркестратору. OpenAPI и docs общих файлов принадлежат root/edge, не разработчику.

Проверки: HTTP safe envelope400/404/409/422/500 и401/403 с correlation; parser/query/private input не отражается; допустимый и сгенерированный requestId; DB regression прежних API. Dashboard1000 допустимо/1001отклоняется до repository call для HOUR/DAY. Метрики известных/unknown/empty fixture, история неизменна, данные доступны HTTPsummary иmetrics. Java21 focused тесты после ПОСЛЕДНЕГО изменения, clean compile; commit только assigned paths. Независимый QA после интеграции.

Root/edge интегрирует существующий MonitoringSecurityConfiguration с helper/context после завершения worker. При расхождении краткого ownership в общем контракте настоящий файл уточняет blockers-owned tests: только новые blockers/** обоих сервисов.
