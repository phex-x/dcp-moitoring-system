# Ручной каталог Ecology

Контракт: [ecology-catalog.md](../specs/ecology-catalog.md). Источники и объекты каталога работают с собственной `ecology_db`. Все адреса имеют префикс `/api/v1/ecology`; существующий Monitoring `/api/v1/sources` не меняется.

## Запуск

Подготовьте PostgreSQL, RSA-ключи и Auth/Gateway по [локальной инструкции](auth-monitoring-local.md). Для Ecology нужны только PostgreSQL и публичный ключ Auth; Redis и Kafka не являются условиями запуска каталога. Публичный ключ должен быть той же RSA-пары, которой Auth подписывает JWT.

В отдельном терминале на Java 21 задайте переменные подключения и путь к публичному PEM:

```sh
export AUTH_JWT_PUBLIC_KEY_FILE=file:/absolute/path/auth-public.pem
export ECOLOGY_DB_URL=jdbc:postgresql://localhost:5432/ecology_db
# ECOLOGY_DB_USERNAME/ECOLOGY_DB_PASSWORD берутся из POSTGRES_USER/POSTGRES_PASSWORD,
# если отдельные значения не заданы. Maven получает их из окружения терминала.
mvn -pl services/ecology-service spring-boot:run
```

Порт по умолчанию 8083 (`SERVER_PORT` задаётся отдельно процессу). Liquibase создаёт каталог, Hibernate проверяет схему. `curl http://localhost:8083/actuator/health` возвращает UP при доступной БД. Gateway направляет каталог в `${ECOLOGY_SERVICE_URI:http://localhost:8083}`; префикс сохраняется. Остальные `/api/v1` маршруты не меняются.

## JWT и роли

Получите access token через Auth login. Для создания/изменения/деактивации нужна роль `DATA_STEWARD` либо `ADMIN`; `AUDITOR` может только читать. `USER` и `STORAGE_ADMIN` без дополнительных ролей доступа к каталогу не имеют. Для выдачи DATA_STEWARD используйте Auth `PUT /api/v1/users/{id}/roles` от ADMIN, затем войдите заново: уже выданный JWT содержит старые роли до истечения.

Перед примерами задайте `TOKEN` значением accessToken. Примеры идут через Gateway; прямой порт Ecology проверяет JWT и роли самостоятельно.

## Создание и просмотр

```sh
curl -i http://localhost:8080/api/v1/ecology/sources \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"name":"Отчёты отдела","type":"FILE_SYSTEM","department":"Аналитика"}'
```

Ответ 201 содержит `id` источника. Скопируйте его в переменную `SOURCE_ID`. Типы источников: DATABASE, OBJECT_STORAGE, FILE_SYSTEM, API, OTHER. `externalRef` и `ownerUserId` — только метаданные: приложение не открывает URL и не обращается к Auth за владельцем.

```sh
curl -i http://localhost:8080/api/v1/ecology/data-objects \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d "{\"sourceId\":\"$SOURCE_ID\",\"externalObjectId\":\"reports/2026.csv\",\"name\":\"Отчёт 2026\",\"dataType\":\"CSV\",\"sizeBytes\":1048576,\"metadata\":{\"origin\":\"manual\"}}"
```

Ответ 201 содержит `id` объекта; используйте его как `OBJECT_ID`. Внешний идентификатор обязателен и уникален внутри источника, включая INACTIVE записи. Повтор той же пары даёт 409. Неизвестный размер/число записей/даты/версия сохраняются null. Необязательный parentObjectId ссылается только на ACTIVE объект того же источника. SourceId, externalObjectId и parentObjectId не меняются после создания.

```sh
curl -G http://localhost:8080/api/v1/ecology/data-objects \
  -H "Authorization: Bearer $TOKEN" \
  --data-urlencode "sourceId=$SOURCE_ID" --data-urlencode 'name=Отчёт' \
  --data-urlencode 'minSizeBytes=0' --data-urlencode 'maxSizeBytes=2097152' \
  --data-urlencode 'page=0' --data-urlencode 'size=20' --data-urlencode 'sort=sizeBytes,desc'
```

Страница имеет поля `items,page,size,totalElements,totalPages`; size 1–100. Фильтры объединяются AND, диапазоны включительные. Name/category/department/owner ищутся по регистронезависимому вхождению, `%`/`_` буквальны; dataType сравнивается точно без учёта регистра. Полный список фильтров/полей сортировки — в ручном [Swagger](swagger.md). Неподдерживаемые сортировки, например qualityScore, дают 400.

## Изменение, деактивация и восстановление

```sh
curl -i -X PATCH "http://localhost:8080/api/v1/ecology/data-objects/$OBJECT_ID" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' \
  -d '{"category":"Отчётность","metadata":{"origin":"manual","reviewed":true}}'

curl -i -X DELETE "http://localhost:8080/api/v1/ecology/data-objects/$OBJECT_ID" \
  -H "Authorization: Bearer $TOKEN"

curl "http://localhost:8080/api/v1/ecology/data-objects/$OBJECT_ID?includeInactive=true" \
  -H "Authorization: Bearer $TOKEN"

curl -i -X PATCH "http://localhost:8080/api/v1/ecology/data-objects/$OBJECT_ID" \
  -H "Authorization: Bearer $TOKEN" -H 'Content-Type: application/json' -d '{"status":"ACTIVE"}'
```

PATCH не является JSON Merge Patch: null и отсутствующие поля не меняют значение; optional строку можно очистить пустой/пробельной строкой, metadata:{} очищает объект метаданных. Null не очищает UUID/числа/даты. Неизвестные/immutable/server-controlled поля отклоняются 400, дробные значения не обрезаются в целые.

DELETE возвращает 204 и устанавливает INACTIVE, повтор DELETE существующей записи также 204. Строки, связи и внешние данные сохраняются. По умолчанию списки/карточки показывают ACTIVE; includeInactive=true включает все статусы, а явный status=INACTIVE или ARCHIVED выбирает конкретный статус. Неактуальная карточка без includeInactive даёт 404. Статусы источников ACTIVE/INACTIVE/UNAVAILABLE, объектов ACTIVE/INACTIVE/ARCHIVED.

Деактивация источника не меняет статусы объектов. Создание/изменение объектов требует ACTIVE источник и даёт 422 иначе; DELETE объекта разрешён при любом статусе источника. Parent другого источника или не ACTIVE даёт 422, отсутствующий parent/source — 404. Внешней инвентаризации, архивирования файлов и retention execution в этом этапе нет.

## Проверки и миграция

На Java 21 с Docker выполняйте `mvn -B -ntp -f pom.xml clean verify`. Тесты используют отдельные PostgreSQL и RSA-ключи, проверяют HTTP CRUD, роли/JWT, ручной OpenAPI и Gateway. Только Ecology: `mvn -B -ntp -f services/ecology-service/pom.xml test`.

Миграция `001-ecology-catalog` создаёт data_sources/data_objects и ограничения; rollback SQL лежит в `services/ecology-service/src/main/resources/db/changelog/sql/rollback`. Выполнять откат только при остановленном Ecology и после резервной копии: он удаляет каталог и все метаданные этого этапа. Чужие сервисные БД не затрагиваются. Автотест проверяет apply → rollback → reapply.
