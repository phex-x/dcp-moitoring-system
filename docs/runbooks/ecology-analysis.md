# Анализ метаданных Ecology и оценки хранения

Запуск Auth, Gateway, Ecology и PostgreSQL описан в [инструкции каталога](ecology-catalog.md). Kafka и Redis не требуются самому анализу. Контракт: [ecology-analysis.md](../specs/ecology-analysis.md). Команды ниже выполняются через Gateway на8080 с access token ADMIN или DATA_STEWARD в `TOKEN`; source/object создаются через каталог. Вычисления синхронные, максимум5000 ACTIVE объектов ACTIVE источников. Превышение даёт422 без усечённого результата.

## Подготовка данных и профилей

В каталоге создайте минимум три объекта с известным sizeBytes: два с одинаковым checksumSha256, один со старым lastAccessedAt; можно совместить признаки. Для версий задайте parentObjectId и versionNo. Checksum принимается как метаданные, приложение не читает содержимое файлов. Неизвестные размеры/времена сохраняются null.

```sh
curl -sS http://localhost:8080/api/v1/ecology/quality-profiles \
 -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
 -d '{"name":"Полнота каталога","requiredFields":["ownerRef","sizeBytes"],"requiredMetadataKeys":["owner"],"allowedDataTypes":["CSV","TABLE"],"maxSizeBytes":1000000000}'
```

Сохраните id как `QUALITY_PROFILE_ID`. Проверки относятся только к метаданным: basis=METADATA; counters реальных строк всегда null. Профиль без правил отклоняется. Профили неизменяемы: для другой методики создайте новый.

```sh
curl -sS http://localhost:8080/api/v1/ecology/storage-cost-profiles \
 -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
 -d '{"name":"Демонстрационная стоимость","storageType":"OBJECT_STORAGE","costPerGbMonth":0.03,"currency":"USD","sourceReference":"Учебное допущение, не рыночная цена","validFrom":"2026-01-01","validTo":"2026-12-31"}'
curl -sS http://localhost:8080/api/v1/ecology/energy-factors \
 -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
 -d '{"name":"Демонстрационный коэффициент","energyKwhPerGbMonth":0.02,"sourceReference":"Учебная модель, не измерение","validFrom":"2026-01-01","validTo":"2026-12-31"}'
```

Сохраните id как `COST_PROFILE_ID` и `ENERGY_FACTOR_ID`. Значения примеров синтетические и требуют обоснования для реального использования. Валидность профиля должна покрывать весь период расчёта. Валюта — три заглавные ASCII-буквы; единица энергии фиксирована kWh/GB/month.

## Пересчёт и история

```sh
curl -sS http://localhost:8080/api/v1/ecology/recalculate \
 -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
 -d "{\"sourceId\":\"$SOURCE_ID\",\"staleDays\":90,\"qualityProfileId\":\"$QUALITY_PROFILE_ID\",\"periodStart\":\"2026-11-01T00:00:00Z\",\"periodEnd\":\"2026-12-01T00:00:00Z\",\"volumeBudgetBytes\":10000000000,\"weights\":{\"volume\":0.20,\"redundancy\":0.30,\"freshness\":0.25,\"quality\":0.25},\"costProfileId\":\"$COST_PROFILE_ID\",\"energyFactorId\":\"$ENERGY_FACTOR_ID\"}"
```

Ответ201 содержит id метрик (`SNAPSHOT_ID`) и analysisRunId (`RUN_ID`). Пересчёт сохраняет анализ, метрики, индекс и рекомендации одной транзакцией. Повторный POST создаёт новый снимок. Без sourceId рассчитывается только глобальная область. current/history без sourceId также выбирают глобальную область, а не смесь областей источников.

```sh
curl -G http://localhost:8080/api/v1/ecology/metrics/current -H "Authorization: Bearer $TOKEN" --data-urlencode "sourceId=$SOURCE_ID"
curl -G http://localhost:8080/api/v1/ecology/index/history -H "Authorization: Bearer $TOKEN" --data-urlencode "sourceId=$SOURCE_ID" --data-urlencode 'size=20'
curl -G http://localhost:8080/api/v1/ecology/duplicates -H "Authorization: Bearer $TOKEN" --data-urlencode "runId=$RUN_ID"
curl -G http://localhost:8080/api/v1/ecology/versions -H "Authorization: Bearer $TOKEN" --data-urlencode "runId=$RUN_ID"
curl -G http://localhost:8080/api/v1/ecology/dark-data -H "Authorization: Bearer $TOKEN" --data-urlencode "runId=$RUN_ID"
curl -G http://localhost:8080/api/v1/ecology/quality/results -H "Authorization: Bearer $TOKEN" --data-urlencode "runId=$RUN_ID" --data-urlencode 'sort=qualityScore,asc'
```

Списки page=0,size=20; допустим size1–100. Сортировка качества доступна в результатах выбранного run, а не в живом каталоге. Null scores идут последними. Самостоятельный запуск `POST /analysis/run` (и aliases `/analysis/duplicates/run`, `/analysis/dark-data/run`, `/quality/check`) принимает `{sourceId?,staleDays?,qualityProfileId?}`, возвращает только сводку и не создаёт индекс.

## Интерпретация результатов

Четыре компоненты0–100: V=100*max(0,1-totalBytes/budget), R=100*(1-duplicateRate), F=100*(1-staleRate), Q=metadata qualityScore. Веса суммой1 по умолчанию0.20/0.30/0.25/0.25, methodVersion=metadata-v1. Если положительный вес требует неизвестную компоненту, integralIndex=null; компоненты с весом0 могут отсутствовать. Пустой каталог не получает идеальный индекс. Качество — доля успешных оценимых проверок метаданных, не качество содержимого БД.

Энергия и стоимость: decimalGB=bytes/10^9, month=30суток; storedGB*coefficient*months. Период start<end, максимум366дней. Это оценка хранения текущего снимка за выбранную длительность, а не реконструкция прошлых данных; PUE не применяется. Нет выбранного коэффициента/профиля или неизвестен размер — соответствующая оценка null. Признаки duplicate/stale/expired могут пересекаться: reclaimableBytes и потенциал экономии считают объединение UUID, без двойного подсчёта. Версия сама по себе не считается лишней копией. Старые снимки сохраняются при изменении каталога.

## Рекомендации и отчёт

```sh
curl -G http://localhost:8080/api/v1/ecology/recommendations -H "Authorization: Bearer $TOKEN" --data-urlencode "snapshotId=$SNAPSHOT_ID"
curl -sS -X POST "http://localhost:8080/api/v1/ecology/recommendations/$RECOMMENDATION_ID/apply" -H "Authorization: Bearer $TOKEN"
curl -G http://localhost:8080/api/v1/ecology/reports/ecology -H "Authorization: Bearer $TOKEN" --data-urlencode "snapshotId=$SNAPSHOT_ID"
```

Apply только ставит APPLIED; повтор не меняет resolvedAt. Данные не удаляются, прогнозируемая экономия не становится измеренным эффектом. Отчёт доступен ADMIN/AUDITOR; пользователь DATA_STEWARD для его чтения должен иметь дополнительную роль. Метрики, индекс и рекомендации читают все известные роли; анализ — ADMIN/DATA_STEWARD/AUDITOR; профили — ADMIN/DATA_STEWARD; запись — ADMIN/DATA_STEWARD, apply также STORAGE_ADMIN. JWT проверяют и Gateway, и Ecology.

## Проверка и миграции

На Java21 с Docker: `mvn -B -ntp -f pom.xml clean verify`. Ручной Swagger/OpenAPI содержит34операции Ecology; изменение API и YAML входит в один PR. Миграции002-analysis/003-scoring добавляют JSONB-снимки и профили, не меняя001каталог. Rollback003 затем002 удаляет результаты расчётов, но сохраняет каталог; выполняйте только при остановленном Ecology и после резервной копии. Автоматическая Kafka-доставка, расписание, внешняя инвентаризация, record-content quality, retention execution и браузерный клиент остаются отдельными этапами.
