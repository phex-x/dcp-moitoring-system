# Ручная спецификация OpenAPI

## Цель и границы

Разработчики поддерживают описание API вручную в YAML. Java-контроллеры, DTO и модели не содержат импортов `io.swagger`, аннотаций документации, объектов `OpenAPI`, customizer-ов и иной генерации описания по коду. Удаляются зависимости `springdoc`. Swagger UI остаётся интерфейсом просмотра и выполнения запросов.

Бизнес API, JWT/RBAC, валидация, сериализация DTO и поведение ошибок не меняются. Изменений схемы БД и миграций нет. Базой реализации служит актуальная `origin/main` (817c8f4).

## Источник истины

Единственный редактируемый источник документации каждого модуля:

| Модуль | Файл |
| --- | --- |
| Auth | `services/auth-service/src/main/resources/openapi/auth-service.yaml` |
| Monitoring | `services/monitoring-service/src/main/resources/openapi/monitoring-service.yaml` |
| Ecology | `services/ecology-service/src/main/resources/openapi/ecology-service.yaml` |
| Gateway | `gateway/api-gateway/src/main/resources/openapi/api-gateway.yaml` |

Формат — OpenAPI 3.0.3. Документы содержат `info`, `paths`, `components`, `servers: [{url: /}]`. JSON формируется только преобразованием YAML, без анализа контроллеров или DTO. Gateway и Ecology имеют `paths: {}`: собственные бизнес-операции отсутствуют. Все локальные `$ref` разрешимы внутри одного документа; внешних ссылок и доступа к CDN нет.

## HTTP-контракт документации

При `docs.enabled=true` (значение `API_DOCS_ENABLED`, по умолчанию true) во всех модулях:

| Метод и путь | Ответ |
| --- | --- |
| `GET /v3/api-docs` | 200, `application/json`, JSON-представление ручного YAML |
| `GET /v3/api-docs.yaml` | 200, YAML-представление того же документа, `application/yaml` или `application/vnd.oai.openapi` |
| `GET /v3/api-docs/swagger-config` | 200, JSON-конфигурация UI |
| `GET /swagger-ui.html` | 3xx, перенаправление на `/swagger-ui/index.html` |
| `GET /swagger-ui/index.html` | 200, локальная страница Swagger UI |
| `GET /swagger-ui/**` | Локальные CSS/JS UI, включая bundle и initializer |

Для сервисов swagger-config содержит `url: /v3/api-docs`, `validatorUrl: null` и не содержит Petstore. Gateway содержит `urls` с именами `api-gateway`, `auth-service`, `monitoring-service`, `ecology-service`; начальный выбор — `auth-service`. Соответствующие URL — `/v3/api-docs` и `/v3/api-docs/<service>`. Авторизация Bearer, сортировка тегов и операций сохраняются.

Gateway сохраняет GET-прокси `/v3/api-docs/auth-service`, `/v3/api-docs/monitoring-service`, `/v3/api-docs/ecology-service`. Каждый вызывает `/v3/api-docs` соответствующего upstream, настроенного через существующий `<SERVICE>_URI`; только для успешного ответа заменяет `servers` на `[{"url":"/"}]`. Остальные части документа, HTTP-статусы и ошибки upstream сохраняются. Нового бизнес-маршрута в Ecology нет.

GET документации доступен анонимно только при включённом флаге. При `docs.enabled=false` контроллеры/ресурсы документации и прокси отсутствуют или закрыты security, в том числе для аутентифицированного пользователя; допустимы 401/403/404. POST и другие методы документации не открываются анонимно. Запросы бизнес API сохраняют прежние требования к ролям и JWT. Необходимые шаблоны assets (включая `/webjars/**`, если используются) открываются только в границах UI и только при включённом флаге.

## Реализация поставки UI

Использовать `org.webjars:swagger-ui:5.32.14` через свойство root POM `swagger-ui.version`. YAML читается стандартным YAML parser-ом, например `jackson-dataformat-yaml` с версией из Spring Boot BOM. Собственные небольшие docs-контроллеры отдают document/config и UI; копировать сторонние bundle-ы в репозиторий не требуется. Swagger-аннотации и Swagger Java model/parser API в основном коде отсутствуют. Ошибочный ресурс должен обнаруживаться при запуске или тестом, а не превращаться в пустую спецификацию.

## Полнота ручных контрактов

Для каждой существующей бизнес-операции указываются метод, точный путь, уникальный `operationId`, русские summary/description/tags, path/query/header параметры с обязательностью, типами, форматами, default/enum и ограничениями; JSON requestBody и response schema; успешный статус, реальные ошибки, `application/problem+json`, требования JWT и ролей. Внешние служебные аргументы (`Jwt`, `HttpServletRequest`, `Pageable`) в контракт не попадают.

Auth: регистрация, login, refresh, logout, me; список/создание/получение/обновление пользователя, block, замена ролей, справочник ролей, аудит. Явно описать публичность register/login/refresh, ADMIN для управления, ADMIN/AUDITOR для аудита; DTO токенов, пользователей, ролей и аудита; страницу `PageResponse`; ProblemDetail, 429 с Retry-After, ограничения полей и отсутствие тела 204.

Monitoring: CRUD инфраструктуры (ЦОД, стойки, серверы), CRUD источников и test/sync, collector jobs, list/get/series/aggregate/create/bulk измерений, три dashboard операции. Явно описать UUID, время UTC, enum-ы, пагинацию/сортировку и фильтры, decimal-поля, все DTO и вложенные ответы, Idempotency-Key и replay/conflict, source sync/job lifecycle, различие ошибок приложения и security. DATA_STEWARD имеет доступ только к чтению измерений; остальные права сверяются с действующей security-конфигурацией. Ответы страниц отражают фактический JSON Spring Page, а не только массив данных.

Тексты существующих аннотаций и customizer-ов служат материалом миграции, но перед переносом сверяются с реальными DTO, контроллерами и обработчиками ошибок. Разрешена одноразовая выгрузка текущего `/v3/api-docs` для начального YAML с дальнейшей ручной коррекцией. В конечной сборке и runtime генератора не остаётся. Не добавлять несуществующие методы и вымышленные DTO.

## Декомпозиция и строгие границы записи

| Исполнитель | owned_paths | Результат |
| --- | --- | --- |
| developer-auth | `services/auth-service/**` | Ручной YAML, поставка docs/UI, удаление аннотаций/config generators/dependency, настройка docs.enabled/security, обновление тестов Auth |
| developer-monitoring | `services/monitoring-service/**` | То же для Monitoring с полным каталогом операций |
| developer-edge | `gateway/api-gateway/**`, `services/ecology-service/**`, `pom.xml`, `README.md`, `docs/runbooks/swagger.md` | Корневые версии UI, документация процесса, ручные YAML и UI Gateway/Ecology, proxy, security и тесты |
| analyst | `docs/specs/manual-openapi.md` | Настоящая спецификация |

Разработчики используют собственные дочерние ветки `feature/manual-openapi-auth`, `feature/manual-openapi-monitoring`, `feature/manual-openapi-edge` в отдельных worktree от общей `feature/manual-openapi`. Изменения корневого POM делает только edge; требования зависимостей передаются ему сообщением. Не изменять файлы вне owned_paths и не откатывать правки других участников. Разработка стартует после фиксации этого контракта; интеграция выполняется последовательно в общую feature-ветку. Контрактные изменения согласуются с оркестратором.

## Проверки и критерии приёмки

1. YAML каждого модуля успешно парсится, имеет OpenAPI 3.0.3, корректные `$ref`, уникальные operationId. Список методов/путей Auth/Monitoring совпадает с зарегистрированными Spring business mappings; служебные mappings исключаются.
2. Интеграционные GET JSON/YAML дают одинаковые paths/components с ручным classpath-ресурсом. Проверяются сложные request/response schema, обязательность параметров, Bearer security и отсутствие внутренних servlet/JWT схем.
3. UI HTML, CSS, bundle, initializer доступны без внешней сети; конфигурация ссылается на нужный документ, Gateway показывает четыре выбора. Тест должен проверять фактический initializer/config, а не только наличие HTML.
4. Gateway проксирует три upstream и заменяет только servers, сохраняет 503 upstream. Бизнес API без JWT по-прежнему даёт 401; POST документации анонимно закрыт.
5. API_DOCS_ENABLED=false закрывает JSON/YAML/config/UI/assets/proxy для анонимного и авторизованного запроса; не возникает обхода через direct webjar URL.
6. В основном Java-коде отсутствуют `io.swagger`, `org.springdoc`, OpenAPI customizer-ы и аннотации. POM не содержит springdoc-зависимостей; нет генерации документа по кодовой модели ни при запуске, ни при сборке.
7. Maven-тесты модулей и общий `clean verify` проходят; результаты и ограничения отражены в PR. Новых тестов бизнес-логики для этой миграции не требуется.

## Порядок ручного сопровождения

При изменении HTTP API разработчик редактирует YAML того же сервиса в том же PR, обновляет параметры, DTO-схемы, статусы и примеры; ревью проверяет соответствие реализации контракту. Swagger UI читает этот файл при запуске приложения. README и runbook содержат расположение файлов, локальные URL, флаг отключения и правило совместного изменения кода/контракта. Сборка не перегенерирует и не перезаписывает YAML.
