# Состояние реализации и продолжение проекта

Обновлено 20 декабря 2026 года по текущей реализации Auth, Monitoring, ручного OpenAPI, каталога и анализа Ecology. Наличие кода не означает готовность всего MVP из ТЗ.

Полный повторный аудит ТЗ, кода и критериев MVP: [отчёт от 19.12.2026](reviews/project-audit-2026-12-19.md). Анализ Ecology уже слит в `main` через PR #14.

## Реализовано

| Область | Фактический результат |
| --- | --- |
| Каркас | Maven: Auth, Monitoring, Ecology, Gateway; Compose PostgreSQL/Kafka/Redis; отдельные `auth_db`, `monitoring_db`, `ecology_db` |
| Auth | 14 endpoints, пользователи и роли, Argon2id, RS256 JWT, refresh rotation, bootstrap ADMIN, аудит, Redis rate limit |
| Безопасность | Gateway проверяет JWT и очищает identity/IP-заголовки; Monitoring и Ecology самостоятельно проверяют JWT и RBAC |
| Monitoring | Liquibase/JPA, CRUD ЦОД/стоек/серверов/источников, статусы, валидация, фильтрация/пагинация, одиночный и bulk импорт, временные ряды |
| Сбор | Simulator, ручные test/sync, opt-in расписание с persisted интервалами, распределённая защита sync, журнал collector jobs |
| Импорт и агрегаты | Опциональный Idempotency-Key с атомарным replay одиночного/bulk импорта; SQL count/MIN/MAX/AVG мощности и сумма энергии по фильтрам |
| Dashboard | Сводка ЦОД, power/energy series, server-status; PUE при явно переданной facility energy |
| OpenAPI | Ручные YAML, локальный Swagger UI и JSON/YAML всех модулей; Gateway объединяет выбор документации сервисов |
| Каталог Ecology | Liquibase/JPA, ручной CRUD источников и объектов, фильтры/сортировка/пагинация, soft delete, JWT/RBAC, отдельный namespace `/api/v1/ecology` |
| Анализ Ecology | Ручные запуски анализа метаданных: дубликаты по существующему checksum, группы версий, устаревшие данные и профили качества; неизменяемые снимки и история |
| Индекс и рекомендации | Четыре компонента индекса, явные веса и коэффициенты, оценки стоимости/энергии, рекомендации и отчёт; apply фиксирует отметку без изменения каталога |
| Инвентаризация и хранение | Сканирование управляемого демоисточника, согласование, архивирование и удаление содержимого, журнал действий |
| Kafka | Транзакционный outbox измерений и инвентаризации, обработка повторов, последнее измерение сервера и DLT |

Этап завершения Auth проверен независимым ревью: исправлены конкурентные изменения ADMIN и refresh, транзакции аудита, JWT, запуск Monitoring и CORS Gateway. Полный `clean verify`: 174 теста, 0 failures/errors/skipped. Подробности и границы проверки — [отчёт ревью](reviews/auth-rbac-completion.md). Контракт — [auth-rbac-completion.md](specs/auth-rbac-completion.md), запуск — [инструкция](runbooks/auth-monitoring-local.md).

Этап доработок Monitoring проверен на Java21: полный `clean verify` — 207 тестов, 0 failures/errors/skipped. Проверены автоматический tick, конкурентные sync/import, откат записи, replay, SQL-агрегаты и цикл upgrade/rollback/reapply миграций. Контракт — [monitoring-completion.md](specs/monitoring-completion.md), результат независимого QA — [отчёт](reviews/monitoring-completion.md).

Каталог Ecology: [зафиксированный контракт](specs/ecology-catalog.md), [запуск и CRUD](runbooks/ecology-catalog.md). Типы/статусы подтверждены пользователем; DELETE сохраняет метаданные со статусом INACTIVE. Внешние коннекторы и анализ не входят в этот этап.

Завершены регрессионные проверки CRUD, фильтров, soft delete, конкурентных изменений и PATCH с null. Исправлена строгая проверка JSON-типов: числа вместо ISO-8601 времени, дробные значения целых полей и неявное преобразование scalar-типов отклоняются с 400. Ошибки привязки параметров не раскрывают введённые значения и внутренний текст исключений. Результаты полной проверки и границы независимого ревью фиксируются в [отчёте QA каталога](reviews/ecology-catalog.md).

Этап анализа Ecology завершён независимым QA: полный Java 21 / Docker `clean verify` — **589 тестов, 0 failures/errors/skipped** (Auth 29, Monitoring 99, Ecology 210, Gateway 251). Проверены численные результаты, неизменяемость снимков, откат пересчёта, миграции и роли всех 24 новых операций на обеих границах. Исправлены обработка неактивного профиля, точность decimal и округление оценок экономии. Подробности и границы проверки — [отчёт QA](reviews/ecology-analysis.md).

## Оставшаяся работа

| Этап | Результат и зависимости |
| --- | --- |
| React | Клиент ещё не создан: login, infrastructure, measurements/charts, catalog/analysis/retention/audit/admin |
| Демонстрационный стенд | Повторяемый seed, запуск приложений с инфраструктурой, резервное копирование/восстановление с checksum, демонстрация сквозного сценария |
| 1. Kafka | Outbox в одной транзакции с measurement, publisher/retry, envelope/versioning/topics, идемпотентный consumer и DLT. Сейчас есть только таблица/model/repository outbox; события не публикуются |
| 2. Инвентаризация Ecology | Автоматическое извлечение и нормализация метаданных, jobs/API, upsert каталога, статистика scan; ручной CRUD не заменяет inventory |
| 3. Retention и аудит | Policies/candidates, согласование, выполнение и before/after audit на основе каталога и identity |
| 4. React | Клиент ещё не создан: login, infrastructure, measurements/charts, catalog/analysis/retention/audit/admin |
| 5. Демонстрационный стенд | Повторяемый seed, запуск приложений с инфраструктурой, резервное копирование/восстановление с checksum, демонстрация сквозного сценария |

Дополнительно остаются Redis cache, аудит Monitoring/Ecology, сквозной формат ошибок/корреляция, Prometheus registry/Grafana, расписания Ecology/backup, CI и нагрузочные/сквозные проверки. Из выявленных пробелов метрик: avgAgeDays/maxAgeDays рассчитываются внутри analysis document, но пока не выдаются API; отдельные compression/redundant-copy показатели отсутствуют. Качество реализовано на уровне метаданных, не содержимого записей. CI выполняется отдельной задачей девопса; реальные inventory connectors также остаются отдельным этапом. Настройки расписания, гарантия replay и ограничения агрегатов описаны в [инструкции Monitoring](runbooks/monitoring-completion.md). Actuator exposure `prometheus` в YAML сам по себе не создаёт рабочий Prometheus endpoint без registry.

## Расхождения, которые нельзя решать молча

- Конфликт PDF `/api/v1/sources` разрешён контрактом каталога: Monitoring сохраняет этот путь, Ecology использует `/api/v1/ecology/sources` и `/api/v1/ecology/data-objects`.
- Реальные dashboard endpoints имеют вид `/dashboard/data-centers/{id}/summary`, `/power-energy-series`, `/server-status`; PDF перечисляет overview/power/energy/server-health. Текущие пути описаны в [API dashboard](api/monitoring-dashboard.md); менять их при завершении Auth не требуется.
- В проекте Java 21 / Spring Boot 3.5.16 / PostgreSQL 17 / Kafka 4.1.1. В PDF предлагаются более новые версии; обновление стека следует оформлять отдельной задачей с проверкой совместимости.
- Kafka, backup/restore и React ещё не образуют рабочий сквозной сценарий. Анализ Ecology работает с метаданными и явными коэффициентами, без чтения содержимого, внешних коннекторов и исполнения retention; это не означает готовность всего MVP.

Анализ ограничен 5000 объектами; неизвестные входные величины дают null. Сортировка qualityScore доступна для результатов конкретного запуска `/quality/results`. Контракт — [ecology-analysis.md](specs/ecology-analysis.md), примеры — [инструкция запуска](runbooks/ecology-analysis.md).
