# Демонстрационный стенд для курсовой работы

Цель — развернуть из чистого checkout работающую систему и получить заполненные экраны без ручного импорта данных. Развёртывание локальное, демонстрационные учётные записи и значения явно обозначаются в инструкции.

## Контракт запуска

- `docker compose -f docker-compose.demo.yml up -d --build` запускает отдельный проект `dcp-demo`: PostgreSQL 17 (auth_db, monitoring_db, ecology_db, существующий init.sql и Liquibase без новых миграций), Redis 8, Kafka 4.1.1, четыре Java 21 сервиса, фронтенд Nginx и одноразовый seeder.
- Внешний доступ только через `127.0.0.1:${DEMO_PORT:-5173}`, Nginx обслуживает React SPA с fallback на index.html и проксирует `/api/` в `http://gateway:8080` с сохранением пути. DB, Kafka и Redis доступны внутри сети Compose, поэтому локальный PostgreSQL на 5432 не конфликтует. Существующий docker-compose.yml остаётся пригодным для запуска инфраструктуры разработки.
- Kafka advertised listener `kafka:9092`, controller на 9093. Включить `DCP_EVENTS_ENABLED=true`, `DCP_CACHE_ENABLED=true` для Monitoring и Ecology. Отдельные volumes БД и RSA. Init генерирует общую RSA 2048 PEM пару при первом запуске (PKCS#8 private и X.509 public), ключи переиспользуются при повторных стартах. Только Auth монтирует private key, все приложения получают public key. Настройки JWT, DB и маршрутов соответствуют `docs/runbooks/auth-monitoring-local.md`. Readiness сервиса — `/actuator/health` UP. Seeder ожидает готовность приложения с ограниченным timeout, завершает работу с ненулевым кодом при ошибке.
- Bootstrap ADMIN `admin` / `${DEMO_PASSWORD:-DemoAdmin2026!}`; seeder создаёт `operator` (USER), `steward` (DATA_STEWARD), `storage` (STORAGE_ADMIN), `auditor` (AUDITOR), пароль тот же. Стенд слушает loopback и предназначен для локальной демонстрации. Сохранение volumes при обычной остановке обязательно.

## Наполнение существующих API

Все запросы через gateway `/api/v1` с Bearer JWT после `POST /auth/login {username,password}` → 200 `{accessToken,...}`. POST создания сущностей → 201 с id, получение списка → 200 (пагинация items/page/size/totalElements/totalPages где применимо). Не создавать дубликаты: найти по стабильному имени/коду или внешнему ID перед созданием; при повторе или незавершённой попытке восстановить недостающие записи, не удалять существующие пользовательские данные. Импорт measurements/bulk поддерживает `Idempotency-Key`. Ошибки 400 (валидация), 401/403 (JWT/RBAC), 409 (конфликт), 422 (бизнес-ограничение), 5xx должны завершать seeder с понятным сообщением (сетевые ошибки при старте допускают ограниченные повторные попытки).

- Monitoring: `/data-centers {code,name,status,location,pueTarget}`, `/racks {dataCenterId,code,name,status}`, `/servers {rackId,hostname,assetTag,status,ratedPowerW}`, `/sources {dataCenterId,name,type:"SIMULATOR",status,pollIntervalSec}`. Не менее двух ЦОД, четырёх стоек, 12 серверов. `/measurements/bulk` с измерениями `{serverId,sourceId,measuredAt,powerW,energyIntervalKwh,cpuLoadPct,memoryUsagePct,temperatureC,qualityStatus}` за последние сутки и неделю, согласованные мощность и энергия, диапазоны разной нагрузки. `/sources/{id}/sync {samplesPerServer:3}` — история заданий сборщика. Контракт тел см. `docs/specs/monitoring-completion.md` и Swagger.
- Ecology: `/ecology/sources {name,type,externalRef?,department?}`, управляемый `OTHER`, `externalRef=demo://default`, `/ecology/sources/{id}/inventory {}` с ключом идемпотентности; дополнительные синтетические метаданные разных категорий через `/ecology/data-objects {sourceId,externalObjectId,name,dataType,sizeBytes,...}`, даты доступа, checksum и копии для dark-data/duplicates. `/ecology/analysis/run {sourceId?,staleDays:90}`; `/ecology/quality-profiles` и `/ecology/storage-cost-profiles`, `/ecology/energy-factors` по существующим контрактам; `/ecology/recalculate {periodStart,periodEnd,volumeBudgetBytes,costProfileId,energyFactorId,...}` заполняет индекс, метрики, рекомендации. `/ecology/retention-policies {sourceId,name,retentionDays:30,archiveAfterDays:90,deleteAfterDays:365,approvalRequired:true}`, `/ecology/retention/evaluate {policyId}` создаёт действия, ожидающие согласования. Контракты `docs/specs/react-frontend.md`, `docs/runbooks/ecology-inventory-retention.md`. Не вызывать исполнение действий автоматически.
- `/users {username,email,password,firstName,lastName,roles}` — четыре демопользователя с указанными ролями. Используются только адреса example.test. Данные и значения стоимости/энергии учебные.

## Задачи и границы файлов

| Задача | Owned paths | Зависимость | SP |
|---|---|---|---|
| Backend runtime, Compose, RSA | `Dockerfile`, `.dockerignore`, `docker-compose.demo.yml`, `infrastructure/demo/init-keys.sh` | Контракт | 3 |
| Frontend runtime | `frontend/Dockerfile`, `frontend/.dockerignore`, `frontend/nginx.conf` | Контракт | 1 |
| Seed | `infrastructure/demo/seed.py`, `infrastructure/demo/Dockerfile` | Контракт | 3 |
| Интеграция и инструкция | `README.md`, `docs/runbooks/demo-stand.md` | Три задачи выше | 2 |

Compose запускает seeder из `infrastructure/demo/Dockerfile`, передаёт `DEMO_PASSWORD`, `DEMO_USERNAME=admin`, `GATEWAY_URL=http://gateway:8080`. Seed-контейнер не требует доступа к БД или RSA. Проверки: `docker compose config`, сборка, запуск на чистых volumes, успешный exit seed, авторизация 5 ролей, заполненные Dashboard/Monitoring/Ecology, наличие действий retention на согласование и отсутствие дублей при повторном запуске seeder. Критический путь — runtime/seed, интеграция и проверка.
