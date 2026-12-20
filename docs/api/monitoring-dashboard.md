# API дашборда Monitoring Service

Все запросы принимают UUID ЦОДа в пути. Для временных данных обязательны `from` и `to` в формате ISO-8601; границы периода включаются.

## Сводка ЦОДа

`GET /api/v1/dashboard/data-centers/{dataCenterId}/summary?from={from}&to={to}`

Возвращает число серверов по статусам, среднюю мощность серверов и энергию за период, а также настроенный целевой PUE.

Фактический PUE рассчитывается как `facilityEnergyKwh / energyKwh`. Так как Monitoring Service хранит только серверные (IT) измерения, `facilityEnergyKwh` можно передать как необязательный параметр запроса. Без него или при нулевой IT-энергии поля `pue` и `pueAvailable` возвращаются как `null` и `false` соответственно. Значение энергии ЦОДа относится к тому же периоду и не сохраняется сервисом.

Пример:

```text
GET /api/v1/dashboard/data-centers/{dataCenterId}/summary?from=2026-11-01T00:00:00Z&to=2026-11-02T00:00:00Z&facilityEnergyKwh=180.5
```

## Временные ряды мощности и энергии

`GET /api/v1/dashboard/data-centers/{dataCenterId}/power-energy-series?from={from}&to={to}&interval=HOUR`

Поддерживаемые интервалы: `HOUR` и `DAY`. Для каждой точки возвращается мощность (сумма средних мощностей по серверам в интервале) и энергия (сумма измеренной энергии серверов).

## Состояние серверов

`GET /api/v1/dashboard/data-centers/{dataCenterId}/server-status`

Возвращает количество серверов ЦОДа по каждому статусу, включая статусы с нулевым количеством.

## Серверы по расходу энергии

`GET /api/v1/dashboard/data-centers/{dataCenterId}/top-servers?from={from}&to={to}&limit=10`

Период ограничен 366 сутками, `limit` — от 1 до 100. Ответ содержит массив записей с `serverId`, `serverName`, `energyKwh`, `avgPowerW` и `measurementCount`, отсортированный по убыванию энергии и затем по UUID сервера. При отсутствии измерений возвращается пустой массив. Доступ разрешён ADMIN, STORAGE_ADMIN и AUDITOR.
