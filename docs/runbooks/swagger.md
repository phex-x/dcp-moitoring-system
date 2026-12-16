# Swagger / OpenAPI

Документация поддерживается разработчиками вручную в OpenAPI 3.0.3 YAML. Swagger UI отображает эти файлы и позволяет выполнять запросы; Java-аннотаций документации и автогенерации нет. JSON получается только преобразованием YAML, без анализа контроллеров и DTO.

## Сопровождение контракта

| Сервис | Редактируемый источник |
| --- | --- |
| Auth | `services/auth-service/src/main/resources/openapi/auth-service.yaml` |
| Monitoring | `services/monitoring-service/src/main/resources/openapi/monitoring-service.yaml` |
| Ecology | `services/ecology-service/src/main/resources/openapi/ecology-service.yaml` |
| Gateway | `gateway/api-gateway/src/main/resources/openapi/api-gateway.yaml` |

При изменении HTTP API обновляйте YAML соответствующего сервиса **в том же PR**: методы и пути, параметры и ограничения, схемы запроса/ответа, успешные статусы и ошибки, роли/JWT и примеры. Используйте локальные `$ref` на `components`, уникальные `operationId`, русские описания и `servers: [{url: /}]`. Для ответа 204 не указывайте тело. При ревью сверяйте описание с контроллерами, DTO, security и обработчиками ошибок. Сборка не перегенерирует и не перезаписывает эти файлы.

Swagger UI и его CSS/JS поставляются локально через WebJar; CDN и внешняя проверка документа не используются. Версия UI задаётся в корневом `pom.xml` свойством `swagger-ui.version`.

## Адреса

| Сервис | Swagger UI | OpenAPI JSON | OpenAPI YAML |
| --- | --- | --- | --- |
| Gateway | http://localhost:8080/swagger-ui.html | http://localhost:8080/v3/api-docs | http://localhost:8080/v3/api-docs.yaml |
| Auth | http://localhost:8081/swagger-ui.html | http://localhost:8081/v3/api-docs | http://localhost:8081/v3/api-docs.yaml |
| Monitoring | http://localhost:8082/swagger-ui.html | http://localhost:8082/v3/api-docs | http://localhost:8082/v3/api-docs.yaml |
| Ecology | http://localhost:8083/swagger-ui.html | http://localhost:8083/v3/api-docs | http://localhost:8083/v3/api-docs.yaml |

Порты приведены для конфигурации по умолчанию. При изменении `SERVER_PORT` используйте порт соответствующего процесса.

## Запуск

Для Auth, Monitoring и Gateway выполните [инструкцию локального запуска](auth-monitoring-local.md): поднимите инфраструктуру, создайте RSA-ключи и задайте переменные окружения. Swagger не отменяет требования приложений к ключам, БД и Redis.

В отдельном терминале запустите Ecology на Java 21 с PostgreSQL и тем же публичным ключом Auth; переменные и пример CRUD — в [инструкции каталога](ecology-catalog.md):

```sh
mvn -pl services/ecology-service spring-boot:run
```

Ecology публикует десять операций ручного каталога на `/api/v1/ecology/sources` и `/api/v1/ecology/data-objects`. Для него нужны ecology_db и public key; Redis/Kafka каталогу не требуются. Gateway не содержит собственных бизнес-контроллеров; выберите спецификацию нужного сервиса.

## Вызовы через Gateway

Откройте Swagger UI Gateway и в списке спецификаций выберите `auth-service`, `monitoring-service` или `ecology-service`. Gateway получает их JSON через собственные адреса:

| Путь на Gateway | Сервис назначения | Переменная адреса |
| --- | --- | --- |
| `/v3/api-docs/auth-service` | Auth, по умолчанию `http://localhost:8081` | `AUTH_SERVICE_URI` |
| `/v3/api-docs/monitoring-service` | Monitoring, по умолчанию `http://localhost:8082` | `MONITORING_SERVICE_URI` |
| `/v3/api-docs/ecology-service` | Ecology, по умолчанию `http://localhost:8083` | `ECOLOGY_SERVICE_URI` |

`Try it out` в этом UI отправляет запросы через Gateway на исходный `/api/v1/...`. На прямом UI сервиса запросы идут в этот сервис. Если выбранный backend не запущен или его документация выключена, Gateway не сможет загрузить его спецификацию; остальные спецификации доступны независимо.

## Авторизация

1. В спецификации Auth выполните `POST /api/v1/auth/login` с существующей учётной записью. При необходимости сначала зарегистрируйтесь через `POST /api/v1/auth/register`.
2. Скопируйте `accessToken` из ответа login.
3. Нажмите **Authorize** в выбранной спецификации и вставьте токен без префикса `Bearer`.
4. Выполните защищённый запрос. Для переключения на другую спецификацию повторите Authorize в ней.

Регистрация сама по себе не выдаёт роли для чтения Monitoring. Роли выдаёт ADMIN, как описано в инструкции локального запуска. Отсутствие токена даёт `401`, недостаточная роль — `403`. Публичные register/login/refresh не требуют JWT. Refresh token передаётся только в предусмотренном для него теле запроса.

## Отключение

Задайте `API_DOCS_ENABLED=false` в окружении каждого нужного процесса и перезапустите его. Параметр задаёт `docs.enabled` и отключает UI, JSON и YAML; на Gateway также отключает proxy спецификаций, даже если на backend документация включена. При включённой документации её GET-адреса доступны без токена, бизнес API сохраняет действующий RBAC.

## Проверки

На Java 21 выполните `mvn -B -ntp clean verify`. Для интеграционных тестов Auth, Monitoring и Ecology нужен Docker. HTTP-тесты проверяют ручные спецификации и ресурсы UI, JWT-правила, отключение документации и proxy на Gateway. Отчёты находятся в `*/target/surefire-reports/`.
