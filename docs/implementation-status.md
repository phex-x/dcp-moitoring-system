# Состояние реализации и продолжение проекта

Обследование от 11 декабря 2026 года: исходное PDF ТЗ, код Monitoring dashboard, сохранённая ветка Auth/RBAC, проектные правила и спецификации. Базовые реализации объединены в `feature/auth-rbac-completion`; `main` не изменяется. Наличие кода не означает готовность всего MVP из ТЗ.

## Реализовано

| Область | Фактический результат |
| --- | --- |
| Каркас | Maven: Auth, Monitoring, Ecology, Gateway; Compose PostgreSQL/Kafka/Redis; отдельные `auth_db`, `monitoring_db`, `ecology_db` |
| Auth | 14 endpoints, пользователи и роли, Argon2id, RS256 JWT, refresh rotation, bootstrap ADMIN, аудит, Redis rate limit |
| Безопасность | Gateway проверяет JWT и очищает identity/IP-заголовки; Monitoring самостоятельно проверяет JWT и RBAC |
| Monitoring | Liquibase/JPA, CRUD ЦОД/стоек/серверов/источников, статусы, валидация, фильтрация/пагинация, одиночный и bulk импорт, временные ряды |
| Сбор | Simulator, ручные test/sync, журнал collector jobs |
| Dashboard | Сводка ЦОД, power/energy series, server-status; PUE при явно переданной facility energy |

Этап завершения Auth проверен независимым ревью: исправлены конкурентные изменения ADMIN и refresh, транзакции аудита, JWT, запуск Monitoring и CORS Gateway. Полный `clean verify`: 174 теста, 0 failures/errors/skipped. Подробности и границы проверки — [отчёт ревью](reviews/auth-rbac-completion.md). Контракт — [auth-rbac-completion.md](specs/auth-rbac-completion.md), запуск — [инструкция](runbooks/auth-monitoring-local.md).

## Оставшаяся работа

| Этап | Результат и зависимости |
| --- | --- |
| 1. Контракт Ecology catalog | Зафиксировать типы/статусы и soft delete, обязательные поля, namespace Gateway. Эти решения отложены в Auth-контракте |
| 2. Ручной каталог | Liquibase, sources/data_objects, CRUD, поиск/фильтры/сортировка; реальные inventory connectors позднее |
| 3. Kafka | Outbox в одной транзакции с measurement, publisher/retry, envelope/versioning/topics, идемпотентный consumer и DLT. Сейчас есть только таблица/model/repository outbox; события не публикуются |
| 4. Ecology analysis | Дубликаты/версии, dark/stale data, quality; четыре группы метрик |
| 5. Index и рекомендации | Версионируемые веса/формулы, snapshots/history, cost/energy factors, расчёт хранения/экономии, рекомендации/отчёты |
| 6. Retention и аудит | Policies/candidates, согласование, выполнение и before/after audit на основе каталога и identity |
| 7. React | Клиент ещё не создан: login, infrastructure, measurements/charts, catalog/analysis/retention/audit/admin |
| 8. Демонстрационный стенд | Повторяемый seed, запуск приложений с инфраструктурой, резервное копирование/восстановление с checksum, демонстрация сквозного сценария |

Дополнительно остаются scheduled source-sync, `/measurements/aggregate`, идемпотентность импорта, Redis cache, аудит Monitoring, OpenAPI, сквозной формат ошибок/корреляция, Prometheus registry/Grafana, CI и нагрузочные проверки. Actuator exposure `prometheus` в YAML сам по себе не создаёт рабочий Prometheus endpoint без registry.

## Расхождения, которые нельзя решать молча

- PDF использует `/api/v1/sources` одновременно для Monitoring и Ecology. Сейчас этот путь ведёт в Monitoring. До разработки каталога нужен отдельный API-контракт маршрутизации.
- Реальные dashboard endpoints имеют вид `/dashboard/data-centers/{id}/summary`, `/power-energy-series`, `/server-status`; PDF перечисляет overview/power/energy/server-health. Текущие пути описаны в [API dashboard](api/monitoring-dashboard.md); менять их при завершении Auth не требуется.
- В проекте Java 21 / Spring Boot 3.5.16 / PostgreSQL 17 / Kafka 4.1.1. В PDF предлагаются более новые версии; обновление стека следует оформлять отдельной задачей с проверкой совместимости.
- Kafka, backup/restore, Ecology и React ещё не образуют рабочий сквозной сценарий; завершение Auth не означает готовность всего MVP.
