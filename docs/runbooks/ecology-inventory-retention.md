# Инвентаризация, хранение и доставка событий

Поднимите инфраструктуру и четыре приложения по [инструкции локального запуска](auth-monitoring-local.md) и [инструкции Ecology](ecology-catalog.md). Для демонстрации через Swagger Gateway используйте JWT с ролью ADMIN. Все пути ниже отсчитываются от `/api/v1/ecology`.

1. Создайте источник через `POST /sources` с телом `{"name":"Демо","type":"OTHER","externalRef":"demo://default"}`. Сохраните возвращённый `id`.
2. Вызовите `POST /sources/{id}/inventory` с заголовком `Idempotency-Key: demo-scan-1`. При первом вызове ожидаются HTTP 201 и четыре найденных объекта. Повтор с тем же ключом возвращает исходное задание и HTTP 200.
3. Вызовите `POST /analysis/run` с телом `{"sourceId":"<id источника>","staleDays":90}`. Проверьте копии через `GET /duplicates?runId=<id запуска>`.
4. Создайте политику через `POST /retention-policies` с телом `{"sourceId":"<id источника>","name":"Демо-хранение","retentionDays":30,"archiveAfterDays":90,"deleteAfterDays":365,"approvalRequired":true}`.
5. Вызовите `POST /retention/evaluate` с телом `{"policyId":"<id политики>"}`. В `GET /retention/actions?policyId=<id политики>` появятся два действия архивирования и одно удаление. Оценивать политику может DATA_STEWARD.
6. Под ролью STORAGE_ADMIN или ADMIN проверьте тип действия и объект. Для каждого выбранного действия последовательно вызовите `POST /retention/actions/{id}/approve` и `POST /retention/actions/{id}/execute`. Повторное исполнение возвращает сохранённый результат. Если после согласования изменился объект или политика, исполнение вернёт 422. Повторите оценку и согласуйте новый результат.
7. Под ролью AUDITOR или ADMIN откройте `GET /audit/events?action=RETENTION_EXECUTED`. Сверьте исполнителя и изменения состояния. Повторите сканирование с новым ключом. Архивные объекты остаются в каталоге, удалённое содержимое не восстанавливается.

## Проверка Kafka

Для локальных Monitoring и Ecology перед запуском задайте `DCP_EVENTS_ENABLED=true` и `KAFKA_BOOTSTRAP_SERVERS=localhost:9092`. Внешнему брокеру нужны топики `dcp.monitoring.measurement.v1`, `dcp.monitoring.measurement.v1.DLT` и `dcp.ecology.inventory-completed.v1`. Число разделов DLT должно покрывать все разделы топика измерений.

Импортируйте измерение по [инструкции Monitoring](monitoring-completion.md). После доставки `GET /monitoring/server-latest/{serverId}` вернёт измерение для этого сервера. До первой доставки ожидается 404. При выключенной доставке события остаются в outbox до включения издателя. Сканирование с новым ключом создаёт событие завершения инвентаризации.

После исчерпания попыток доставки издатель сохраняет событие со статусом `FAILED`. Для повторной отправки на локальном стенде устраните причину сбоя и проверьте доступность брокера. В `psql` установите переменную `event_id` в UUID конкретного события. В `monitoring_db` выполните запрос ниже. Для события инвентаризации используйте таблицу `ecology_outbox_events` в `ecology_db`.

```sql
UPDATE outbox_events
SET status = 'PENDING', attempts = 0, next_attempt_at = now(), last_error = NULL
WHERE id = :'event_id'::uuid AND status = 'FAILED'
RETURNING id, status;
```

Ответ из одной строки подтверждает постановку события в очередь. После обработки проверьте `status` и `published_at` у того же UUID. Повторная доставка сохранит исходный идентификатор события.
