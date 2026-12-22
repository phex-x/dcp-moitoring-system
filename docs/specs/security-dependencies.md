# Устранение уязвимостей зависимостей

## Цель и границы

Устранить известные критические уязвимости зависимостей всех четырёх Java-приложений, зафиксированные при приёмке PR №21, а также доступные обновления для остальных уязвимостей Java и npm из того же отчёта. Исходная точка — `origin/main` после PR №21 от 22.12.2026. Сохранить Java 21, действующие публичные REST/OpenAPI контракты (Request/Response, HTTP-коды, RBAC, ошибки), JWT, формат JSON и Kafka payload, схемы PostgreSQL и существующие Liquibase changesets, поведение UI. Изменения модели данных и миграции БД для этой задачи не требуются. Переход на Jackson 3 и дальнейшие major-обновления приложения выделяются отдельно, если не требуются для устранения находок.

## Исходные результаты сканирования

Отчёты Trivy 0.77.0 `java.json` и `npm.json` из артефакта `dependency-scan-5e1bdd30844031661ad1bcff432bd605fb85e2e6` [GitHub Actions 51125882013](https://github.com/phex-x/dcp-moitoring-system/actions/runs/51125882013). При подсчёте уникальности учитывается сочетание severity, пакет, версия и CVE/GHSA. Java: 13 CRITICAL (32 вхождения в JAR), 18 HIGH, 24 MEDIUM, 1 LOW. npm: 0 CRITICAL, 10 HIGH, 7 MEDIUM, 1 LOW.

## Целевые версии

Spring Framework 6.2.19 имеет четыре критические находки в двух артефактах, для которых отчёт указывает исправление только в 7.0.9. Требуется совместимый переход на Spring Boot 4 и Spring Cloud 2025.1.x; прямое смешивание Framework 7 с Boot 3.5 недопустимо. Выбираем последнюю опубликованную maintenance-версию Boot 4.0.11, чьё управление зависимостями подтверждено [BOM Maven Central](https://repo.maven.apache.org/maven2/org/springframework/boot/spring-boot-dependencies/4.0.11/spring-boot-dependencies-4.0.11.pom), и Cloud 2025.1.6, чьё [BOM Maven Central](https://repo.maven.apache.org/maven2/org/springframework/cloud/spring-cloud-dependencies/2025.1.6/spring-cloud-dependencies-2025.1.6.pom) указывает Boot 4.0.11 и Gateway 5.0.6. Это минимальный переход по семейству версий Boot 4 с актуальными исправлениями.

| Пакет/семейство | Исходная версия | Минимальная исправленная версия по отчёту | Целевая версия |
| --- | --- | --- | --- |
| Spring Framework MVC/WebFlux/Web | 6.2.19 | 7.0.9 | 7.0.12 (Boot BOM) |
| Netty | 4.1.135.Final | 4.1.137.Final / 4.2.17.Final | 4.2.22.Final (Boot BOM) |
| Tomcat embed | 10.1.55 | 10.1.62 / 11.0.29 | 11.0.30 (Boot BOM) |
| Bouncy Castle bcprov-jdk18on | 1.80 (часть приложений) | 1.85 | 1.87 единообразно; Maven Central и Auth уже используют эту версию |
| Jackson 2 core/databind | 2.21.4 | 2.21.7 | 2.21.9 (Boot BOM) |
| PostgreSQL JDBC | 42.7.11 | 42.7.12 | 42.7.15 (Boot BOM) |
| Spring Cloud Gateway | 4.3.0 | 4.3.2 | 5.0.6 (Cloud BOM) |
| at.yawk.lz4:lz4-java | 1.10.1 | 1.11.4 | >=1.11.4, согласованное управление в корневом POM при необходимости |
| org.xerial.snappy:snappy-java | 1.1.10.5 | 1.1.10.9 | >=1.1.10.9, согласованное управление в корневом POM при необходимости |
| Commons Lang | 3.17.0 | 3.18.0 | 3.19.0 (Boot BOM) |
| Log4j API | 2.24.3 | 2.25.5 | 2.25.6 (Boot BOM) |
| react-router / react-router-dom | 7.10.1 | 7.18.5 | >=7.18.5 в рамках 7.x, совместимые версии и lockfile |
| esbuild | 0.27.7 | 0.28.1 | >=0.28.1, если поддерживается выбранной версией Vite; проверить lockfile и сборку |

Версии lz4, snappy, BC подтверждены Maven Central; выбор patch-версии за пределами минимальной допустим после повторного сканирования, если устраняет дополнительные находки и не нарушает совместимость. Остаточные находки документируются с конкретной причиной, исправленной версией при наличии и требуемым продолжением; исключения из CI не расширяются.

## Миграция и совместимость

- Корневой POM управляет совместимыми версиями Boot BOM, Maven plugin и общими транзитивными зависимостями. При импортируемом BOM Maven простой override одноимённого свойства BOM недостаточен, при необходимости использовать явное `dependencyManagement` или внешний BOM перед Boot BOM. Проверить именно разрешённое дерево и фактическое содержимое JAR.
- В Boot 4 изменены имена модулей, разделены runtime/test starters и перемещены пакеты автоконфигурации. Обновить зависимости и импорты в каждом сервисе, включая `spring-boot-starter-liquibase`, `spring-boot-starter-webmvc` и специализированные test starters, когда они необходимы. Сохранить действующие значения конфигурации и стартовые проверки.
- Для сохранения JSON-контракта допускается совместимый Jackson 2 модуль Boot 4 (`spring-boot-starter-jackson2` или `spring-boot-jackson2` в зависимости от необходимого набора зависимостей). При наличии Jackson 3 задать Jackson 2 предпочтительным HTTP-конвертером для MVC (`spring.http.converters.preferred-json-mapper=jackson2`) и кодеком WebFlux (`spring.http.codecs.preferred-json-mapper=jackson2`); свойства Jackson 2 перенесены в `spring.jackson2.*`. Проверить текущие custom deserializers, строгую валидацию JSON и даты. См. [руководство Boot 4](https://github.com/spring-projects/spring-boot/wiki/Spring-Boot-4.0-Migration-Guide) и [документацию JSON](https://docs.spring.io/spring-boot/4.0/reference/features/json.html).
- Boot BOM управляет Spring Security 7.0.10, Hibernate 7.2.26, Spring Kafka 4.0.10, Kafka client 4.1.2, Liquibase 5.0.5 и Testcontainers 2.0.5. Адаптировать новые API по месту, включая новые координаты Testcontainers, пакеты PostgreSQL/Kafka и test автоконфигурации. PostgreSQL/Kafka/Redis инфраструктура и Java 21 сохраняются. Проверить совместимость существующих Liquibase checksums, rollback/reapply, JPA mappings и типов колонок на PostgreSQL 17.
- В Gateway проверить стартер Spring Cloud Gateway Server WebFlux, конфигурацию маршрутов, JWT, CORS, очистку заголовков, Swagger/OpenAPI. Не изменять публичные маршруты.
- Нельзя ослаблять авторизацию, строгую обработку JSON или существующие тестовые утверждения ради совместимости.

## Декомпозиция и границы файлов

| Задача | Owned paths | Зависимости и результат | SP |
| --- | --- | --- | ---: |
| Общая платформа (оркестратор) | `pom.xml` | Обновление Boot BOM/plugin, BC, Kafka compression dependencies, общие версии, согласованный snapshot для разработчиков модулей | 3 |
| Auth | `services/auth-service/**` | Boot 4 / Security 7 / JPA / Testcontainers, интеграционные тесты Auth; после общей платформы | 3 |
| Monitoring | `services/monitoring-service/**` | Boot 4 / Kafka / JPA / Liquibase / Testcontainers, сохранение импорта, источников, метрик; после общей платформы | 5 |
| Ecology | `services/ecology-service/**` | Boot 4 / Kafka / JPA / Liquibase / Jackson strict parsing / Testcontainers; после общей платформы | 5 |
| Edge | `gateway/api-gateway/**` | Cloud 2025.1.6, Gateway 5.0.6, сохранение маршрутов; после общей платформы | 3 |
| QA | `docs/reviews/security-dependencies.md` | Независимая проверка после интеграции, повторный скан, зависимости от всех реализаций | 3 |
| Оркестратор | `pom.xml`, `frontend/package.json`, `frontend/package-lock.json`, frontend source/test только если необходима совместимость, `.github/security-critical-baseline.json`, `.github/workflows/ci.yml`, `docs/specs/security-dependencies.md`, `docs/implementation-status.md`, `README.md` при необходимости | Общая платформа, React Router/esbuild, пустой critical baseline после подтверждения, интеграция, итоговый PR | 5 |

Модульные разработчики не редактируют корневой POM. При выявленной потребности изменить общую версию сообщить оркестратору, который согласует изменение контракта и обновит общий POM до продолжения.

## Критерии приёмки

1. Все 13 исходных критических сочетаний устранены из упакованных JAR, Java baseline в CI пуст; новых CRITICAL нет. Проверка Trivy запускается с актуальной БД, полными JSON-отчётами и существующей проверкой валидности скана. Повторно проверить все HIGH/MEDIUM/LOW из исходного отчёта, устранить доступные исправления в пределах совместимости; остатки явно зафиксировать с причиной.
2. `mvn -B -ntp clean verify` на Java 21 с реальными PostgreSQL/Kafka Testcontainers и Checkstyle проходит во всех модулях. Сравнить покрытие и число тестов с исходным CI; не отключать тесты. Проверить `dependency:tree`, JAR и отсутствие старых уязвимых версий.
3. `npm ci`, TypeScript typecheck, unit tests и production build проходят. Браузерный smoke всех ролей и UI проходит на обновлённом frontend.
4. Имеющийся CI полностью зелёный, включая чистый Compose, health, повторное наполнение, браузерный smoke и PostgreSQL backup/restore. Изменённые приложения проверяются с актуальными собранными образами, тестовый Compose изолирован от пользовательского стенда.
5. Проверенные результаты, актуальные версии и реальные остаточные уязвимости описаны в отчёте QA и PR. Слияние в main выполняется после ревью пользователя.
