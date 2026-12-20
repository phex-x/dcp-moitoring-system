# Запуск завершённого backend

Обязательные настройки PostgreSQL, JWT, bootstrap ADMIN и порядок запуска приложений приведены в [инструкции Auth/Monitoring](auth-monitoring-local.md). Сборка выполняется Java 21. Для Kafka и управляемой инвентаризации применяется [инструкция Ecology](ecology-inventory-retention.md).

## Наблюдаемость

1. Перед запуском четырёх приложений установите `DCP_PROMETHEUS_ENABLED=true`. Для Gateway задайте также `DCP_MANAGEMENT_PORT=9080`.
2. Выполните `docker compose --profile observability up -d`. Prometheus доступен на `http://localhost:9090`, Grafana на `http://localhost:3000`. Стандартные локальные учётные данные Grafana — `admin` / `dcp_local`, их можно изменить переменными `GRAFANA_ADMIN_USER` и `GRAFANA_ADMIN_PASSWORD`.
3. Проверьте `/targets` в Prometheus и графики запросов, задержек, ошибок и JVM в поставляемом dashboard. Цели — Gateway на порту 9080, Auth 8081, Monitoring 8082, Ecology 8083. Сбор метрик требует доступности приложений из Docker.
4. Проверьте заголовок `X-Request-Id` в ответе Gateway. Идентификатор связывает сообщение в логе, запрос к сервису и ответ об ошибке.

Включение scrape предназначено для внутреннего локального стенда. Внешний доступ к служебным портам ограничивается сетевой конфигурацией развёртывания.

## Источники измерений

В существующем API `/api/v1/sources` создайте источник нужного типа, связанный с ЦОД. Серверы из получаемых записей должны быть активны и принадлежать этому ЦОД. Используйте существующие операции test и sync и следите за журналом `/api/v1/collector/jobs`.

| Тип | endpoint | Настройки приложения Monitoring |
| --- | --- | --- |
| `SIMULATOR` | Существующий контракт | Настройки simulator и scheduler |
| `CSV` | Относительный путь файла | `monitoring.collector.csv-root` — каталог файлов |
| `HTTP_API` | Полный URL GET | `monitoring.collector.http-endpoints` — разрешённые URL через запятую |
| `POSTGRESQL` | Имя подключения, например `demo` | `monitoring.collector.postgres.demo.url`, `.username`, `.password` |

Пример конфигурации Spring Boot, задаваемой через локальный внешний YAML:

```yaml
monitoring:
  collector:
    csv-root: /path/to/telemetry
    http-endpoints: http://localhost:8090/measurements
    postgres:
      demo:
        url: jdbc:postgresql://localhost:5432/telemetry
        username: telemetry_reader
        password: ${TELEMETRY_DB_PASSWORD}
```

CSV UTF-8 использует заголовок `serverId,measuredAt,powerW,energyIntervalKwh,cpuLoadPct,memoryUsagePct,temperatureC,qualityStatus,checksum`. HTTP возвращает массив JSON с этими же полями. PostgreSQL предоставляет представление или таблицу `telemetry_measurements` с колонками в snake_case. Пользователю внешней БД достаточно права SELECT. Время передаётся в ISO-8601, единицы измерения совпадают с API импорта. Точное описание формата и ограничений см. в [контракте](../specs/backend-completion.md).

## Кэш Redis и автоматизация Ecology

В Monitoring и Ecology настройте `REDIS_HOST`, `REDIS_PORT` и включите `DCP_CACHE_ENABLED=true`. TTL для dashboard — 60 с, для последних измерений — 30 с, для текущего индекса и метрик — 300 с. При отказе Redis чтение продолжает выполнять PostgreSQL.

Для периодического цикла Ecology настройте:

| Переменная | Значение по умолчанию |
| --- | --- |
| `DCP_ECOLOGY_SCHEDULING_ENABLED` | `false` |
| `DCP_ECOLOGY_SCHEDULING_FIXED_DELAY_MS` | `3600000` |
| `DCP_ECOLOGY_SYSTEM_ACTOR_ID` | `00000000-0000-0000-0000-000000000001` |
| `DCP_ECOLOGY_SCHEDULING_VOLUME_BUDGET_BYTES` | `1000000000` |

Фоновый актор с указанным UUID отражается в аудите. Цикл обрабатывает активные управляемые демоисточники, запускает инвентаризацию, пересчёт и оценку retention. Действия, ожидающие согласования, требуют явного approve по существующему API. Результаты циклов фиксируются в таблице `ecology_scheduler_runs`.

## Новые данные dashboard и журнала

`GET /api/v1/dashboard/data-centers/{dataCenterId}/top-servers?from=...&to=...&limit=10` возвращает серверы по убыванию измеренного энергопотребления. `GET /api/v1/monitoring/audit/events` доступен ADMIN/AUDITOR; журнал Ecology — `/api/v1/ecology/audit/events`. Оба журнала поддерживают фильтры по ресурсу, актору, действию, времени и пагинации.

Для управляемых TEXT-объектов отчёт качества содержит счётчики проверенных, пустых, невалидных и аномальных записей. Ручные объекты без доступного payload по-прежнему проходят проверку метаданных. Критерии качества описаны в контракте.
