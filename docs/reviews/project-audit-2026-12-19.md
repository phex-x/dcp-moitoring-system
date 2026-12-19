# Общий аудит проекта DCP Energy Monitoring System

Дата: 19.12.2026. Снимок: `origin/main` → `7ef2b8d` после слияния PR #14. Источник требований: `DCP_Energy_Monitoring_TZ (3).pdf`, 28 страниц, прежде всего §7–24 и критерии MVP §29–31.

## Вывод

Работает серверная основа для ручного сценария: вход и роли → инфраструктура → измерения → ручной каталог → анализ метаданных → индекс, оценки хранения и рекомендации. **Полный MVP из ТЗ не завершён**: отсутствуют Kafka-поток, автоматическая инвентаризация, retention с аудитом, React, backup/restore и воспроизводимый полный стенд.

Завершение отдельного этапа означает соответствие его зафиксированному контракту. Например, завершённый этап `metadata-v1` не включает проверку содержимого файлов или выполнение удаления. Эти различия ниже не объявляются ошибками реализации согласованного этапа.

Процент готовности не рассчитывался: количество API, строк кода и тестов не измеряет долю выполненных бизнес-требований.

## Метод и границы проверки

- Проверены актуальные refs/PR, исходный код четырёх Maven-модулей, контроллеры, сервисы, миграции, конфигурации, ручные OpenAPI, тесты и отчёты QA.
- Auth: **14**, Monitoring: **32**, Ecology: **34** операции в ручных контрактах `/api/v1` — всего 80. Это фактический инвентарь API, а не процент соответствия ТЗ.
- PR #9–14 слиты в `main`; анализ Ecology уже находится в основной удалённой ветке. Основной пользовательский checkout остаётся на старой `feature/monitoring-dashboard`; аудит выполнен в отдельном worktree без изменения пользовательских файлов.
- Последний полный `clean verify`: **589 тестов, 0 failures/errors/skipped**, Java 21 + Docker. Код и тесты проверенного `02406b2` совпадают с текущим `main`: последующие изменения затрагивают только два Markdown-файла. Повторный запуск тех же тестов для этого документального аудита не выполнялся. [Отчёт запуска](ecology-analysis.md#результаты-запусков).
- `docker compose config --quiet` прошёл. Подъём контейнеров, браузерный сценарий, нагрузка, отказоустойчивость Kafka и восстановление резервной копии в рамках этого аудита не выполнялись.
- Это аудит полноты реализации и существенных расхождений с ТЗ; полный построчный аудит безопасности и всех возможных дефектов не выполнялся.
- Статусы: **реализовано** — найден рабочий путь кода и соответствующие тесты; **частично** — выполнен ограниченный объём; **отсутствует** — в отслеживаемых файлах снимка нет требуемой реализации; **не проверено** — нет достаточного доказательства требуемого эксплуатационного поведения.

## Что реализовано и что осталось по областям

| Область / ТЗ | Состояние | Фактический результат | Остаток |
| --- | --- | --- | --- |
| Архитектура, §3/5/26 | Реализована основа | Auth, Monitoring, Ecology и Gateway; отдельные `auth_db`, `monitoring_db`, `ecology_db`; миграции; отдельные модели | Event-driven часть ещё не соединяет сервисы; полный контейнерный стенд отсутствует |
| Auth, §7/17 | Реализовано | 14 API: register/login/refresh/logout/me, users/roles, block/unblock, аудит; Argon2id, RS256 JWT, refresh rotation, bootstrap ADMIN | Нового обязательного Auth-модуля не выявлено; немедленный отзыв access JWT намеренно не входит в согласованный контракт |
| Gateway и RBAC, §6/10/17 | Реализована основа | Маршруты трёх сервисов, JWT и роли, CORS allowlist, очистка identity/IP-заголовков; сервисы проверяют права самостоятельно | TLS для внешнего стенда и доступность observability не настроены; корреляция не доведена до всех ошибок и логов |
| Monitoring CRUD, §8 | Реализовано | ЦОД, стойки, серверы и источники, DTO, фильтры, серверная пагинация, статусы и деактивация | Полный аудит изменений инфраструктуры отсутствует |
| Измерения, §8.2/8.3 | Реализовано | Одиночный/bulk импорт, чтение, фильтры, временные ряды, SQL-агрегаты, опциональный Idempotency-Key | Запись outbox вместе с измерениями не подключена |
| Сбор телеметрии, §8/22 | Частично | Рабочий SIMULATOR, ручные test/sync, журнал collector jobs, opt-in расписание и защита конкурентного запуска | CSV/API/PostgreSQL adapters отсутствуют. Реальные физические счётчики не обязательны для MVP (§32/33) |
| Monitoring dashboard, §8.2/20 | Частично | Сводка конкретного ЦОД, power/energy series, server-status; PUE при явно переданной facility energy | Нет UI, полного набора виджетов и готовых top-server/top-redundant-category представлений; пути отличаются от PDF |
| Kafka, §11/26/29 | Отсутствует рабочая интеграция | Брокер в Compose, зависимость spring-kafka и таблица/entity/repository outbox | Нет вызовов записи outbox, publisher, envelope/topic contracts, consumer/inbox, retry/DLT и интеграционных Kafka-тестов |
| Redis, §12 | Частично | Настоящий rate limit Auth с 429/Retry-After и 503 при недоступности Redis | Dashboard/latest/index cache и предусмотренные TTL отсутствуют |
| Каталог Ecology, §9 | Реализован ручной этап | 10 CRUD API источников/объектов, уникальность внешнего ID, фильтры, сортировка, пагинация, soft delete | Сам по себе не выполняет инвентаризацию внешнего источника |
| Инвентаризация, §9.2/15/22 | Отсутствует | Внешний идентификатор и поля метаданных готовы в каталоге | Нет inventory adapter, jobs/API, извлечения/нормализации, upsert scan, статистики и inventory.completed |
| Дубликаты/версии/dark data, §9/13 | Реализован ограниченный этап | Ручной анализ ACTIVE-объектов: одинаковый предоставленный checksum, lineage, stale/expired candidates; снимки и история | Содержимое не читается; автоматические сканы и полный инвентаризационный поток отсутствуют; лимит 5000 объектов |
| Качество, §9/13 | Частично относительно полного ТЗ | Профили и проверки обязательных полей метаданных, типа, дат и размера; qualityScore/coverage | Нет record-content проверки и счётчиков пустых/невалидных/аномальных записей; totalRecords/invalidRecordCount намеренно null |
| Метрики и индекс, §13 | Реализована основа | Объём/категории/growth, duplicate/stale/expired rates, V/R/F/Q и индекс, веса/version, current/history | Средний/максимальный возраст недоступен через API; нет отдельных compression factor/redundant copies метрик; scope — global/source, без готовой привязки Ecology к ЦОД |
| Стоимость/энергия, §13.3/13.4 | Реализовано в модельном объёме | Явные профили и сроки валидности, decimal GB/30-day month, BigDecimal, потенциальная экономия по объединению объектов | Оценки не являются физическими измерениями; коэффициенты требуют обоснования в пояснительной записке |
| Рекомендации и отчёт, §9.2/20 | Реализован этап | Ожидаемые объёмы/стоимость/энергия, OPEN→APPLIED, идемпотентная отметка, согласованный JSON-отчёт | APPLIED не исполняет retention и не доказывает фактическую экономию; графический отчёт отсутствует |
| Retention/lifecycle, §14 | Отсутствует | В каталоге есть retentionUntil и статусы; анализ находит истёкшие объекты | Нет policies/evaluate/actions/approve/execute, переходов жизненного цикла, реального demo archive/delete и аудита результата |
| Аудит, §9/17 | Частично | Auth audit: входы, ошибки и управление пользователями/ролями | Нет общего журнала `/audit/events`, before/after для каталога и инфраструктуры, actor-aware аудита рекомендаций и retention |
| React, §19/20 | Отсутствует | Есть Swagger UI для ручных API-вызовов | Нет package.json/Vite/React-кода, страниц и графиков, обработки состояний/ошибок, About author |
| Backup/restore, §16/23/29 | Отсутствует | PostgreSQL volume обеспечивает сохранение файлов контейнера | Volume не заменяет backup: нет full/WAL или иной стратегии, checksum архивов, расписания и продемонстрированного restore |
| Стенд/seed, §23/24/31 | Частично | Compose поднимает PostgreSQL, Redis, Kafka; есть инструкции запуска приложений | Нет Dockerfile/Compose Java-приложений и React, повторяемого общего seed и однокомандной демонстрации |
| Observability, §5/24 | Частично | Actuator health/info, обычные логи, частичная передача X-Request-Id | Нет registry-prometheus в POM, scrape config/Grafana, согласованного доступа к метрикам, общей HTTP/job/event корреляции |
| CI/CD, §28 | Отсутствует в репозитории | Maven и тесты запускаются локально | Нет `.github/workflows`, линтеров/scan pipeline, image build и compose-smoke; CI ранее выделен в отдельную задачу девопса |
| NFR, §24 | Не проверено | Конкурентные импорты/sync и миграции покрыты отдельными DB-тестами | p95 GET <500 ms, cache-hit <200 ms, большой dataset, browser compatibility, multi-process failover не подтверждены |

## Подтверждённые пробелы, требующие отдельных доработок

### A1. Ошибки Monitoring не соответствуют общему формату

[MonitoringExceptionHandler.java](../../services/monitoring-service/src/main/java/com/bank/dcp/monitoring/common/MonitoringExceptionHandler.java#L31) для бизнес-ошибок/валидации формирует ProblemDetail с `detail/code`, иногда `fields`, но без согласованных `message/traceId/timestamp/details`. В validation-response передаётся `exception.getMessage()`, включая исключения чтения JSON и привязки типов; внутренний текст парсера может попасть в ответ. Общего обработчика непредвиденной ошибки здесь также нет.

При этом [security-ошибки Monitoring](../../services/monitoring-service/src/main/java/com/bank/dcp/monitoring/security/MonitoringSecurityConfiguration.java#L154) и [ошибки Ecology](../../services/ecology-service/src/main/java/com/bank/dcp/ecology/common/ProblemResponses.java#L14) используют другой, более полный envelope. Клиенту нельзя рассчитывать на один формат ошибок всего API.

Нужен отдельный контракт ошибок и безопасные сообщения, затем проверки malformed JSON, неверных query/path типов, валидации, конфликта и 500 через Gateway. Это пробел полного ТЗ §5/18, не основание объявлять предыдущие целевые тесты неуспешными.

### A2. Возраст данных рассчитывается, но не публикуется

`avgAgeDays/maxAgeDays` сохраняются внутри analysis document в [AnalysisService.java](../../services/ecology-service/src/main/java/com/bank/dcp/ecology/analytics/AnalysisService.java#L150). [RunSummary](../../services/ecology-service/src/main/java/com/bank/dcp/ecology/analytics/AnalysisService.java#L61) их исключает, а [копирование полей в metrics](../../services/ecology-service/src/main/java/com/bank/dcp/ecology/scoring/ScoringService.java#L50) также не включает. API выдаёт только summary или выбранные массивы results, поэтому средний/максимальный возраст из §13.1 сейчас нельзя получить штатным запросом.

Нужно согласовать расширение Metrics/RunSummary/OpenAPI и тест на получение этих показателей через HTTP. Также уточнить публичные метрики redundant copies/compression factor и данные для топа категорий по избыточности: `categoryBytes` показывает общий объём, а не избыточный объём категории.

### A3. Сохранение измерения ещё не создаёт событие

[create/createBulk](../../services/monitoring-service/src/main/java/com/bank/dcp/monitoring/measurement/service/MeasurementService.java#L94) и [collector sync](../../services/monitoring-service/src/main/java/com/bank/dcp/monitoring/collector/CollectorSyncService.java#L77) записывают measurements без outbox. [OutboxEventRepository](../../services/monitoring-service/src/main/java/com/bank/dcp/monitoring/kafka/repository/OutboxEventRepository.java#L7) есть, но вне его объявления нет вызовов использования; KafkaTemplate/KafkaListener в приложениях не найдены.

Будущая Kafka-задача обязана охватить все пути записи измерений, а не только HTTP controller. До разработки надо зафиксировать, какую read model и связь source/ЦОД обновляет consumer Ecology: простое получение measurement event ещё не создаёт каталог хранимых объектов.

### A4. Метрики и расписания реализованы частично

Единственный прикладной `@Scheduled` — [CollectorScheduler](../../services/monitoring-service/src/main/java/com/bank/dcp/monitoring/collector/CollectorScheduler.java#L26). Inventory/duplicate/dark/quality/recalculate/retention/backup расписания §22 отсутствуют. Aggregates выполняются по запросу; периодических предрасчётов нет.

В YAML перечислен exposure `prometheus`, но соответствующая registry-зависимость в POM отсутствует; security rules разрешают health/info и затем закрывают остальные пути. Одной строки exposure недостаточно, чтобы считать `/actuator/prometheus` готовым. Нужны exporter, разрешённый внутренний scrape, Prometheus/Grafana и проверка фактического HTTP-ответа.

### A5. Dashboard ещё нельзя считать готовым продуктом

[DashboardController](../../services/monitoring-service/src/main/java/com/bank/dcp/monitoring/dashboard/DashboardController.java#L29) предоставляет три backend-операции для конкретного ЦОД. Они не заменяют React dashboard из §20. PUE рассчитывается только при явном facilityEnergyKwh, а `pueTarget` возвращается отдельно; автоматического facility-power расчёта по модельному PUE нет.

У [power/energy series](../../services/monitoring-service/src/main/java/com/bank/dcp/monitoring/dashboard/DashboardService.java#L75) нет верхней границы периода/числа bucket, в отличие от пагинированных measurements. Это не доказанная нагрузочная ошибка, но перед большим demo dataset нужны лимит выдачи и замеры.

### A6. Полный стенд и восстановление данных ещё не воспроизводятся

[docker-compose.yml](../../docker-compose.yml) содержит только postgres/redis/kafka. [README](../../README.md#локальная-инфраструктура) прямо требует запускать приложения отдельно. `infrastructure/postgres/init.sql` создаёт три БД; seed предметных данных, backup scripts и restore drill отсутствуют.

Для завершения §16/24/31 нужен поднимаемый с чистого окружения стенд с ключами/ролями/миграциями, синтетическими данными и проверяемым восстановлением минимум одной БД. Настоящие банковские/пользовательские секреты для этого не нужны.

## Согласованные ограничения и отличия от PDF

| Решение текущего проекта | Как оценивать |
| --- | --- |
| Ecology использует namespace `/api/v1/ecology`, Monitoring сохраняет `/api/v1/sources` | Зафиксированное разрешение конфликта маршрутов PDF; не ошибка |
| Dashboard paths: summary/power-energy-series/server-status вместо overview/power/energy/server-health | Документированное отличие API; фронтенд должен использовать реальный контракт |
| `metadata-v1`: максимум 5000 объектов, JSONB snapshots, metadata quality, immutable profiles | Выполненный ограниченный этап; content quality/inventory остаются в backlog полного ТЗ |
| Сортировка qualityScore только по результатам конкретного запуска, не по живому каталогу | Осознанное разделение snapshot/current data; отличается от §9.3 PDF |
| Новые профили создаются вместо PATCH существующих | Принято для неизменяемости; PDF описывает PATCH quality profile |
| APPLIED — отметка, а не физическая операция | Соответствует назначению recommendation apply; retention execution должен быть отдельной функцией |
| Access JWT действует до exp, до 15 минут; logout/block/role change отзывают refresh | Явно согласованный компромисс Auth; немедленная ревокация не является неожиданным незавершённым пунктом |
| Ecology: строгий unknown JSON → 400 | Зафиксировано контрактами, отличается от рекомендуемого §27 «ignore where safe» |
| Monorepo, Spring Boot 3.5.16, PostgreSQL 17, Kafka 4.1.1; Redis tag 8-alpine | Отличается от предлагаемых PDF репозиториев/версий; обновление стека — отдельное решение, не автоматическая задача этого аудита. PostgreSQL/Redis tags не фиксируют точный patch |

Содержание ссылок PDF о «текущих версиях» внешних продуктов в этом аудите не проверялось: сравнивались заявленный и фактический стек, а не рыночная актуальность релизов.

## Приоритетный план завершения

P1 — блокирует обязательный MVP или согласованный внешний API. P2 — эксплуатация/полнота метрик, требующая завершения до итоговой демонстрации. Порядок ниже не является оценкой сроков.

| ID | Приоритет | Задача и критерий завершения | Зависимости |
| --- | --- | --- | --- |
| T01 | P1 | Выравнять безопасный error envelope/корреляцию Monitoring; HTTP-проверки всех основных классов ошибок | Контракт ошибок |
| T02 | P1 | Kafka measurement outbox во всех write paths, envelope/topic, publisher/retry, идемпотентный consumer и DLT; тест recovery/duplicate delivery | Контракт событий и consumer read model |
| T03 | P1 | Хотя бы один демонстрационный inventory adapter, jobs/API, upsert и статистика; повторный scan без дублирования | Ручной каталог; можно параллельно T02 |
| T04 | P1 | Retention policies/evaluate/approve/execute, аудит actor/before/after/result, безопасное demo действие | Каталог + Auth; правило действий согласовать отдельно |
| T05 | P1 | Дополнить аудит Monitoring/Ecology и API чтения журнала | Auth identity, T04 частично переиспользует |
| T06 | P1 | React: login/layout, operational screens, catalog/analysis/index/recommendations, retention/audit/admin, About author | Существующие API; retention UI после T04 |
| T07 | P1 | Backup для трёх БД, полная и incremental/WAL стратегия, checksum, восстановление одной БД с проверкой данных | Подготовка стенда |
| T08 | P1 | Dockerfile/Compose приложений и frontend, повторяемый seed, запуск с чистого окружения одной командой | Можно начать до T02–T07 |
| T09 | P2 | Публичные age aggregates, redundant-copy/compression показатели, категории избыточности и недостающие dashboard данные | Контракт Metrics/OpenAPI; UI T06 |
| T10 | P2 | Уточнить достаточность metadata quality для защиты; если нужно — добавить проверки записей на demo source и счётчики дефектов | Inventory adapter T03, решение по полноте ТЗ |
| T11 | P2 | Redis cache/latest/index с TTL; Prometheus registry/scrape, Grafana, структурированные correlation logs | Функциональный backend; health уже есть |
| T12 | P2 | Расписания Ecology/агрегатов/backup с защитой повторных запусков и журналом | T03/T04/T07, существующие ручные операции |
| T13 | P2 | CI: clean verify, lint/dependency scan, image build, compose-smoke; отдельно нагрузка и browser/e2e | T08, frontend T06; CI — выделенная задача девопса |
| T14 | P1 | Воспроизвести 19 шагов защиты §31 и обновить пояснительную записку/методику/README | Закрытие перечисленных функциональных пробелов |

Короткая очередность: сначала T01, затем Kafka и inventory; параллельно стенд/seed и frontend на готовых API; далее retention/audit и backup; завершить наблюдаемость, полные метрики и сквозную демонстрацию. Планирование не означает, что эти задачи уже начаты.

## Что не требуется добавлять ради MVP

ТЗ §32 исключает Kubernetes, service discovery, Config Server, ELK, полноценный внешний IAM, межрегиональный failover, физические счётчики, реальное удалённое архивное хранилище, распределённые транзакции, сложный ML и multi-tenant SaaS. Их отсутствие не учитывается как незавершённая обязательная работа.

## Проверка готовности к демонстрации

Сейчас можно показать вход, роли, инфраструктуру, HTTP/simulator measurements, ручной каталог, duplicate/dark/metadata quality, index/history, модельные cost/energy, рекомендации и Auth audit через API/Swagger.

Нельзя пока подтвердить полный сценарий: Kafka delivery → inventory → React charts → retention approval/execution → общий audit → backup/restore → использование приложения после восстановления. Именно эти переходы, а не новый отдельный сервис, составляют основной оставшийся объём.
