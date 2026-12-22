# Демонстрационный стенд

Требуется запущенный Docker Engine с Docker Compose v2. Из корня репозитория выполните:

```sh
docker compose -f docker-compose.demo.yml up -d --build
docker compose -f docker-compose.demo.yml logs -f seed
```

После успешного завершения seed откройте http://localhost:5173. Для другого порта задайте `DEMO_PORT`. Учетные записи предназначены для локальной учебной демонстрации. Пароль по умолчанию `DemoAdmin2026!` (можно задать `DEMO_PASSWORD` перед первым запуском).

| Логин | Роль |
| --- | --- |
| admin | ADMIN |
| operator | USER |
| steward | DATA_STEWARD |
| storage | STORAGE_ADMIN |
| auditor | AUDITOR |

## Учебный набор данных

На чистом стенде seed создаёт 3 ЦОД с разными PUE, 9 стоек и 36 серверов. Почасовые ряды за 14 суток содержат около 12 тысяч точек мощности, энергии, загрузки и температуры. Для каждого ЦОД есть рабочий источник телеметрии; дополнительный источник демонстрирует ожидаемый отказ сбора и статус `UNAVAILABLE`.

В Ecology доступны ручной и управляемый каталог, SHA-256 дубликаты, группа из трёх версий, свежие данные и dark data старше 90, 180 и 365 дней, дефекты полноты и аномалии по профилю качества. Готовы метрики, индекс, рекомендации и действия retention, ожидающие согласования.

Повторный запуск восстанавливает недостающие записи, сохраняя существующие идентификаторы; новые измерения добавляются при продвижении времени. Чтобы обновить уже работающий учебный стенд, пересоберите только образ seed и запустите его повторно:

```sh
docker compose -f docker-compose.demo.yml build seed
docker compose -f docker-compose.demo.yml run --rm --no-deps seed
```

Проверка наполнения через API frontend reverse proxy (пароль должен совпадать с заданным при запуске стенда):

```sh
GATEWAY_URL=http://127.0.0.1:5173 DEMO_PASSWORD='DemoAdmin2026!' \
  python3 infrastructure/demo/tests/verify_seed.py
```

## Снимки для курсовой

Войдите как admin и последовательно откройте dashboard, ЦОД, стойки, серверы, источники, измерения, каталог данных, анализ дубликатов, dark data, качество, индекс цифровой экологии, рекомендации, retention и аудит. Для демонстрации разграничения прав войдите под учетными записями steward, storage, auditor и operator. Данные, даты и оценки относятся к учебному сценарию.

## Управление

```sh
docker compose -f docker-compose.demo.yml ps -a
docker compose -f docker-compose.demo.yml logs --tail=100
docker compose -f docker-compose.demo.yml down
```

Обычная остановка сохраняет базу и JWT-ключи в volumes. PostgreSQL, Redis и Kafka работают внутри отдельной сети стенда. Для повторного наполнения выполните `docker compose -f docker-compose.demo.yml run --rm --no-deps seed`.
