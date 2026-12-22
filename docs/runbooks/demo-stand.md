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

## Снимки для курсовой

Войдите как admin и последовательно откройте dashboard, ЦОД, стойки, серверы, источники, измерения, каталог данных, анализ дубликатов, dark data, качество, индекс цифровой экологии, рекомендации, retention и аудит. Для демонстрации разграничения прав войдите под учетными записями steward, storage, auditor и operator. Данные, даты и оценки относятся к учебному сценарию.

## Управление

```sh
docker compose -f docker-compose.demo.yml ps -a
docker compose -f docker-compose.demo.yml logs --tail=100
docker compose -f docker-compose.demo.yml down
```

Обычная остановка сохраняет базу и JWT-ключи в volumes. PostgreSQL, Redis и Kafka работают внутри отдельной сети стенда. Для повторного наполнения выполните `docker compose -f docker-compose.demo.yml run --rm --no-deps seed`.
