# Анализ метаданных Ecology

Сервис использует существующую `ecology_db`, JWT и запуск из [инструкции каталога](ecology-catalog.md). При старте Liquibase применяет миграции 002 (профили качества и история анализа) и 003 (коэффициенты, метрики, индексы, рекомендации). Каталог 001 сохраняется. Контракт: [ecology-analysis.md](../specs/ecology-analysis.md); Swagger Ecology: `http://localhost:8083/swagger-ui.html`, через Gateway: `http://localhost:8080/swagger-ui.html`.

## Ручной сценарий

Создайте ACTIVE источник и несколько ACTIVE объектов через API каталога. Для демонстрации задайте известные `sizeBytes`, один общий `checksumSha256` у двух объектов и `lastAccessedAt` старше 90 дней у одного объекта. Неизвестные значения можно оставить null: анализ не превращает их в нули. Получите JWT с ролью `ADMIN` или `DATA_STEWARD` и задайте `TOKEN` в локальном shell. Команды ниже используют Gateway.

```sh
export ECOLOGY_URL=http://localhost:8080/api/v1/ecology
curl -fsS "$ECOLOGY_URL/quality-profiles" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Полнота метаданных","requiredFields":["sizeBytes","ownerRef"],"requiredMetadataKeys":[],"allowedDataTypes":[],"maxSizeBytes":null}'
```

Сохраните `id` профиля в `QUALITY_PROFILE_ID`. Запуск без профиля также разрешён, тогда `qualityScore` останется null.

```sh
curl -fsS "$ECOLOGY_URL/analysis/run" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d "{\"staleDays\":90,\"qualityProfileId\":\"$QUALITY_PROFILE_ID\"}"
```

Сохраните `id` запуска в `RUN_ID`. Сводка и результаты доступны через `GET /analysis/runs/{id}`, `/duplicates?runId=...`, `/versions?runId=...`, `/dark-data?runId=...`, `/quality/results?runId=...&sort=qualityScore,desc`. Списки принимают `page` (от 0) и `size` (1..100). Повторный запуск создаёт новый run. Алиасы POST `/analysis/duplicates/run`, `/analysis/dark-data/run`, `/quality/check` запускают тот же полный анализ.

Для оценки стоимости и энергии создайте явные коэффициенты. Ниже демонстрационные значения, которые нужно заменить собственными обоснованными коэффициентами; это не тарифы по умолчанию.

```sh
curl -fsS "$ECOLOGY_URL/storage-cost-profiles" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Демонстрационный тариф","storageType":"OBJECT_STORAGE","costPerGbMonth":2,"currency":"RUB","sourceReference":"Локальный учебный пример","validFrom":"2026-01-01","validTo":"2026-12-31"}'
curl -fsS "$ECOLOGY_URL/energy-factors" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Демонстрационная оценка","energyKwhPerGbMonth":0.01,"sourceReference":"Локальный учебный пример","validFrom":"2026-01-01","validTo":"2026-12-31"}'
```

Сохраните полученные `id` в `COST_PROFILE_ID` и `ENERGY_FACTOR_ID`. Пересчёт атомарно создаёт новый анализ, снимок метрик, индекс и рекомендации:

```sh
curl -fsS "$ECOLOGY_URL/recalculate" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d "{\"qualityProfileId\":\"$QUALITY_PROFILE_ID\",\"periodStart\":\"2026-11-01T00:00:00Z\",\"periodEnd\":\"2026-12-01T00:00:00Z\",\"volumeBudgetBytes\":1000000000000,\"costProfileId\":\"$COST_PROFILE_ID\",\"energyFactorId\":\"$ENERGY_FACTOR_ID\"}"
```

`id` ответа — `SNAPSHOT_ID`. Просмотр: `GET /metrics/current`, `/metrics/history`, `/index/current`, `/index/history`, `/recommendations?snapshotId=...`, `/reports/ecology?snapshotId=...`. Добавление `sourceId` ограничивает анализ одним источником; в current/history это точное совпадение области. Отсутствие `sourceId` означает глобальную область и не смешивает историю отдельных источников.

```sh
curl -fsS "$ECOLOGY_URL/recommendations?snapshotId=$SNAPSHOT_ID" -H "Authorization: Bearer $TOKEN"
curl -fsS -X POST "$ECOLOGY_URL/recommendations/$RECOMMENDATION_ID/apply" -H "Authorization: Bearer $TOKEN"
```

Apply только переводит рекомендацию `OPEN` в `APPLIED`. Повтор сохраняет прежний `resolvedAt`. Каталог, индекс и физические данные не меняются.

## Метод и границы

Метод `metadata-v1` анализирует только метаданные, максимум 5000 ACTIVE объектов ACTIVE источников. Превышение даёт 422 без частичного успешного результата. Совпадающие сохранённые checksum формируют группы точных дубликатов; минимальный строковый UUID — canonical. Связи parent/version дают отдельные информационные группы. Старый доступ строго за пределами `staleDays` формирует кандидата на архивирование. Неизвестный доступ не означает устаревание. `totalRecords` и `invalidRecordCount` всегда null: содержимое и реальные строки не проверяются.

Освобождаемый объём — объединение duplicate/stale/expired объектов без повторного счёта. Неизвестный размер делает соответствующую сумму null. Индекс использует V (бюджет объёма), R (избыточность), F (актуальность), Q (качество метаданных) с весами 0.20/0.30/0.25/0.25. Положительный вес неизвестного показателя даёт null index; для пустого каталога index также null. Переданные веса должны содержать все четыре значения в [0,1] с суммой ровно 1.

Все оценки округляются HALF_UP до 6 знаков. Бюджет округлённой экономии распределяется между рекомендациями по objectId ASC и ограничивается оставшимся общим потенциалом снимка. Неизвестный размер сохраняет null оценки.

Стоимость/энергия оцениваются по decimal GB (10^9 байт), 30-дневному месяцу и явно выбранным коэффициентам. Период start<end, не более 366 дней; коэффициенты должны покрывать весь период по UTC date с исключённым end. PUE не применяется. Период задаёт длительность оценки текущего снимка, а не реконструкцию исторического состояния. Без коэффициента соответствующая оценка null. Сохранённые runs/metrics/index не меняются после PATCH каталога или создания нового профиля.

Kafka, автоматическое расписание анализа, внешние коннекторы, чтение контента, реальное удаление/архивирование, retention execution и React не входят в этот этап.

## Доступ и ошибки

| Операции | Роли |
| --- | --- |
| POST анализ / пересчёт / создание профилей | ADMIN, DATA_STEWARD |
| GET analysis/results | ADMIN, DATA_STEWARD, AUDITOR |
| GET профили качества / стоимости / энергии | ADMIN, DATA_STEWARD |
| GET metrics/index/recommendations | Все пять известных ролей |
| Apply | ADMIN, DATA_STEWARD, STORAGE_ADMIN |
| Report | ADMIN, AUDITOR |

Gateway и Ecology проверяют роли независимо; неизвестные method/path запрещены. Без JWT — 401, недостаточная роль — 403. Некорректные типы, unknown JSON, значения или пагинация — 400; неизвестный выбранный ресурс/current — 404; неактивный профиль/источник, неподходящий период коэффициента, лимит, цикл версий или переполнение — 422. Ошибка пересчёта откатывает все его записи.

## Проверки

На Java 21 с доступным Docker:

```sh
mvn -B -ntp -f services/ecology-service/pom.xml test
mvn -B -ntp -f gateway/api-gateway/pom.xml test
mvn -B -ntp -f pom.xml clean verify
```

Интеграционные тесты используют отдельные контейнеры, без БД разработки. Полный результат QA и ограничения проверки: [отчёт](../reviews/ecology-analysis.md).
