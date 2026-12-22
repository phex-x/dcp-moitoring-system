# Состояние реализации и продолжение проекта

Обновлено 22 декабря 2026 года по реализации Auth, Monitoring, Ecology, React и резервного копирования. Наличие кода не означает готовность всего MVP из ТЗ.

Полный повторный аудит ТЗ, кода и критериев MVP: [отчёт от 19.12.2026](reviews/project-audit-2026-12-19.md). Анализ Ecology уже слит в `main` через PR #14.

## Реализовано

| Область | Фактический результат |
| --- | --- |
| Каркас | Maven: Auth, Monitoring, Ecology, Gateway; Compose PostgreSQL/Kafka/Redis; отдельные `auth_db`, `monitoring_db`, `ecology_db` |
| Auth | 14 endpoints, пользователи и роли, Argon2id, RS256 JWT, refresh rotation, bootstrap ADMIN, аудит, Redis rate limit |
| Безопасность | Gateway проверяет JWT и очищает identity/IP-заголовки; Monitoring и Ecology самостоятельно проверяют JWT и RBAC |
| Monitoring | Liquibase/JPA, CRUD ЦОД/стоек/серверов/источников, статусы, валидация, фильтрация/пагинация, одиночный и bulk импорт, временные ряды |
| Сбор | Simulator, CSV, HTTP API и PostgreSQL, ручные test/sync, opt-in расписание, распределённая защита sync, повторный импорт без дублей, журнал collector jobs |
| Импорт и агрегаты | Опциональный Idempotency-Key с атомарным replay одиночного/bulk импорта; SQL count/MIN/MAX/AVG мощности и сумма энергии по фильтрам |
| Dashboard | Сводка ЦОД, power/energy series, server-status, top servers по энергопотреблению; PUE при явно переданной facility energy |
| OpenAPI | Ручные YAML, локальный Swagger UI и JSON/YAML всех модулей; Gateway объединяет выбор документации сервисов |
| Каталог Ecology | Liquibase/JPA, ручной CRUD источников и объектов, фильтры/сортировка/пагинация, soft delete, JWT/RBAC, отдельный namespace `/api/v1/ecology` |
| Анализ Ecology | Анализ метаданных и доступного TEXT payload демоисточника, дубликаты, группы версий, устаревшие данные, профили качества, счётчики дефектов; неизменяемые снимки и история |
| Индекс и рекомендации | Четыре компонента индекса, явные веса и коэффициенты, оценки стоимости/энергии, рекомендации и отчёт; apply фиксирует отметку без изменения каталога |
| Инвентаризация и хранение | Сканирование управляемого демоисточника, согласование, архивирование и удаление содержимого, журнал действий |
| Kafka | Транзакционный outbox измерений и инвентаризации, обработка повторов, последнее измерение сервера и DLT |
| Аудит | Журналы Auth, Monitoring и Ecology с RBAC, актором и состояниями до/после изменения |
| Redis | Кэш dashboard, текущих метрик/индекса и последних измерений, TTL, fallback на PostgreSQL |
| Автоматизация | Opt-in цикл инвентаризации, анализа, пересчёта и retention с журналом и межпроцессной блокировкой |
| Наблюдаемость | Prometheus во всех приложениях, Grafana dashboard, X-Request-Id и корреляция логов |
| Демонстрационный стенд | Docker Compose для приложений и инфраструктуры, автоматическое наполнение: 3 ЦОД, 9 стоек, 36 серверов, почасовая история за 14 суток и сценарии Ecology; [инструкция запуска](runbooks/demo-stand.md) |
| CI/CD | GitHub Actions: Maven, Checkstyle, React, dependency scan, Docker-образы, Compose, браузерный и backup smoke, артефакты |
| Backup / Restore | Полные логические дампы трёх БД, физические полные и дифференциальные снимки PostgreSQL 17, SHA-256, восстановление и расписание cron |
| React SPA | Авторизация, dashboard, инфраструктура, измерения, источники, каталог, анализ, качество, индекс, рекомендации, retention, аудит, администрирование и сведения об авторе; адаптивная навигация с RBAC |

Этап завершения Auth проверен независимым ревью: исправлены конкурентные изменения ADMIN и refresh, транзакции аудита, JWT, запуск Monitoring и CORS Gateway. Полный `clean verify`: 174 теста, 0 failures/errors/skipped. Подробности и границы проверки — [отчёт ревью](reviews/auth-rbac-completion.md). Контракт — [auth-rbac-completion.md](specs/auth-rbac-completion.md), запуск — [инструкция](runbooks/auth-monitoring-local.md).

Этап доработок Monitoring проверен на Java21: полный `clean verify` — 207 тестов, 0 failures/errors/skipped. Проверены автоматический tick, конкурентные sync/import, откат записи, replay, SQL-агрегаты и цикл upgrade/rollback/reapply миграций. Контракт — [monitoring-completion.md](specs/monitoring-completion.md), результат независимого QA — [отчёт](reviews/monitoring-completion.md).

Каталог Ecology: [зафиксированный контракт](specs/ecology-catalog.md), [запуск и CRUD](runbooks/ecology-catalog.md). Типы/статусы подтверждены пользователем; DELETE сохраняет метаданные со статусом INACTIVE. Внешние коннекторы и анализ не входят в этот этап.

Завершены регрессионные проверки CRUD, фильтров, soft delete, конкурентных изменений и PATCH с null. Исправлена строгая проверка JSON-типов: числа вместо ISO-8601 времени, дробные значения целых полей и неявное преобразование scalar-типов отклоняются с 400. Ошибки привязки параметров не раскрывают введённые значения и внутренний текст исключений. Результаты полной проверки и границы независимого ревью фиксируются в [отчёте QA каталога](reviews/ecology-catalog.md).

Этап анализа Ecology завершён независимым QA: полный Java 21 / Docker `clean verify` — **589 тестов, 0 failures/errors/skipped** (Auth 29, Monitoring 99, Ecology 210, Gateway 251). Проверены численные результаты, неизменяемость снимков, откат пересчёта, миграции и роли всех 24 новых операций на обеих границах. Исправлены обработка неактивного профиля, точность decimal и округление оценок экономии. Подробности и границы проверки — [отчёт QA](reviews/ecology-analysis.md).

React-клиент следует [контракту](specs/react-frontend.md). TypeScript/Vite, 4 теста API-клиента, Chromium smoke 18 экранов и пяти ролей прошли; исправление SQL-графиков подтверждено 123 тестами Monitoring. [Отчёт ревью](reviews/react-frontend.md) и [инструкция](runbooks/react-frontend.md).

Резервное копирование и восстановление выполнены по [контракту](specs/backup-restore.md). [Инструкция](runbooks/backup-restore.md) и [результаты QA](reviews/backup-restore.md).

Демонстрационные данные и CI/CD описаны в [контракте](specs/demo-seed-ci.md), [инструкции стенда](runbooks/demo-stand.md) и [отчёте QA](reviews/demo-seed-ci.md).

Обновление зависимостей выполнено по [контракту](specs/security-dependencies.md). Spring Boot 4.0.11, Spring Framework 7.0.12 и Spring Cloud Gateway 5.0.6 устранили предыдущие критические находки. Baseline CI пуст. [Отчёт QA](reviews/security-dependencies.md).

## Оставшаяся работа

| Этап | Результат и зависимости |
| --- | --- |
| Итоговая демонстрация | Проверка сквозного сценария на демонстрационном стенде, полноты учебных данных и резервного копирования/восстановления |

PR №16 завершил Kafka, демоинвентаризацию, retention и блокеры Monitoring/dashboard/метрик. Полный Java 21 / Docker `clean verify` на этом этапе — **806 тестов, 0 failures/errors/skipped**. [Отчёт ревью](reviews/ecology-inventory-retention.md) и [инструкция запуска](runbooks/ecology-inventory-retention.md).

Оставшиеся обязательные backend-задачи из отчёта закрыты в согласованном объёме. Итоговый `clean verify` на Java 21 / Docker — **823 теста, 0 failures/errors/skipped**, четыре цели Prometheus UP. [Отчёт ревью](reviews/backend-completion.md). [Контракт](specs/backend-completion.md), [запуск и проверка](runbooks/backend-completion.md). Автоматизированные проверки и сборка описаны в [контракте CI/CD](specs/demo-seed-ci.md). Внешние адаптеры содержимого за пределами управляемого демоисточника, нагрузочные и итоговые сквозные проверки относятся к следующим этапам.

## Расхождения, которые нельзя решать молча

- Конфликт PDF `/api/v1/sources` разрешён контрактом каталога: Monitoring сохраняет этот путь, Ecology использует `/api/v1/ecology/sources` и `/api/v1/ecology/data-objects`.
- Реальные dashboard endpoints имеют вид `/dashboard/data-centers/{id}/summary`, `/power-energy-series`, `/server-status`, `/top-servers`; PDF перечисляет overview/power/energy/server-health. Текущие пути описаны в [API dashboard](api/monitoring-dashboard.md); менять их при завершении Auth не требуется.
- В проекте Java 21 / Spring Boot 4.0.11 / PostgreSQL 17 / Kafka 4.1.1. В PDF предлагаются более новые версии; обновление стека следует оформлять отдельной задачей с проверкой совместимости.
- Полный сквозной сценарий с backup/restore остаётся на итоговую демонстрацию. Инвентаризация и retention используют управляемый демоисточник.

Анализ ограничен 5000 объектами; неизвестные входные величины дают null. Сортировка qualityScore доступна для результатов конкретного запуска `/quality/results`. Контракт — [ecology-analysis.md](specs/ecology-analysis.md), примеры — [инструкция запуска](runbooks/ecology-analysis.md).
