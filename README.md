# DCP Energy Monitoring System

Монорепозиторий системы мониторинга энергопотребления ЦОД. Java 21, Spring Boot 3.5.16, Maven, PostgreSQL, Redis и Kafka в Docker Compose.

## Сервисы

| Модуль | Порт | Состояние |
| --- | --- | --- |
| `frontend` | 5173 | React SPA, dashboard, каталог, анализ, retention, аудит, администрирование |
| `gateway/api-gateway` | 8080 | Маршрутизация Auth/Monitoring/Ecology, проверка JWT, CORS, очистка клиентских identity-заголовков |
| `services/auth-service` | 8081 | Регистрация, login/refresh/logout, RS256 JWT, пользователи/роли, аудит, Redis rate limit |
| `services/monitoring-service` | 8082 | CRUD инфраструктуры и аудит, идемпотентный импорт, CSV/HTTP/PostgreSQL/simulator, расписание, dashboard и Redis, JWT/RBAC |
| `services/ecology-service` | 8083 | Каталог, демоинвентаризация, анализ метаданных и TEXT-содержимого, индекс, рекомендации, retention, аудит, Redis и расписание |

React-клиент использует только API Gateway. Kafka доступна в Compose; публикация событий через транзакционный outbox включается параметром DCP_EVENTS_ENABLED. Полная карта оставшейся работы — в [плане продолжения](docs/implementation-status.md).

## Локальная инфраструктура

Скопируйте `.env.example` в `.env`, задайте локальный пароль и запустите `docker compose up -d`. Compose поднимает PostgreSQL с базами `auth_db`, `monitoring_db`, `ecology_db`, Kafka и Redis. Приложения запускаются отдельно; Maven сам не читает `.env`.

Перед запуском Auth создайте пару RSA-ключей и задайте bootstrap ADMIN. [Пошаговый запуск и проверка API](docs/runbooks/auth-monitoring-local.md) описывают команды, переменные и выдачу ролей. Gateway, Monitoring и Ecology требуют согласованный публичный ключ Auth. [Каталог Ecology](docs/runbooks/ecology-catalog.md) запускается отдельно и использует ecology_db.

На Java 21 запустите проверки командой `mvn -B -ntp clean verify`. Для интеграционных тестов Auth, Monitoring и Ecology нужен работающий Docker с доступом к образам PostgreSQL, Redis и Kafka; реальные БД разработки не используются. Результаты и пропуски тестов доступны в `*/target/surefire-reports/`.

Health: `/actuator/health`. Контракты: [Auth/RBAC](docs/specs/auth-rbac.md), [завершение и интеграция](docs/specs/auth-rbac-completion.md), [Monitoring](services/monitoring-service/README.md), [dashboard API](docs/api/monitoring-dashboard.md).

## Swagger / OpenAPI

Разработчики поддерживают OpenAPI YAML вручную в `src/main/resources/openapi/<имя-сервиса>.yaml`; изменения HTTP API и YAML входят в один PR. Генерации из Java и Swagger-аннотаций нет. Каждый сервис публикует Swagger UI на `/swagger-ui.html`, OpenAPI JSON на `/v3/api-docs` и YAML на `/v3/api-docs.yaml`. На Gateway доступен выбор документации всех сервисов. Адреса, запуск, авторизация и отключение описаны в [инструкции Swagger](docs/runbooks/swagger.md).

Доработки Monitoring: [расписание, импорт без дублей и агрегаты](docs/runbooks/monitoring-completion.md). Расписание включается явно. Ручной каталог Ecology описан в [контракте](docs/specs/ecology-catalog.md) и [инструкции](docs/runbooks/ecology-catalog.md).

Анализ метаданных, индекс и оценки хранения: [инструкция Ecology](docs/runbooks/ecology-analysis.md). Метод metadata-v1, неизменяемые снимки, ручные коэффициенты и рекомендации с отметкой применения.

[Инвентаризация, политики хранения и доставка через Kafka](docs/runbooks/ecology-inventory-retention.md).

[Завершение backend: внешние источники телеметрии, кэш, аудит, расписания и наблюдаемость](docs/runbooks/backend-completion.md).

[Запуск React-клиента и демонстрационные сценарии](docs/runbooks/react-frontend.md). Для локальной работы достаточно Node.js и `npm ci` / `npm run dev` в `frontend/`.

[Резервное копирование и восстановление PostgreSQL](docs/runbooks/backup-restore.md): логические копии трёх БД, полные и дифференциальные снимки кластера, проверка SHA-256, расписание и восстановление в изолированном экземпляре.

## Демонстрационный стенд

Запуск системы с учебными данными: `docker compose -f docker-compose.demo.yml up -d --build`. Интерфейс: http://localhost:5173. [Инструкция и демонстрационные учётные записи](docs/runbooks/demo-stand.md).

## CI/CD

Workflow GitHub Actions проверяет изменения в PR и `main`: Checkstyle, Maven verify, frontend typecheck/тесты/сборку, зависимости, Docker-образы, Compose и браузерный smoke, резервное копирование. Результаты сборки и отчёты доступны в Artifacts соответствующего запуска. Сканирование блокирует новые критические находки и ошибки проверки. Существующие критические Java-зависимости зафиксированы в `.github/security-critical-baseline.json`, все находки отражаются в отчётах. См. [контракт CI/CD](docs/specs/demo-seed-ci.md) и [результаты проверок](docs/reviews/demo-seed-ci.md).
