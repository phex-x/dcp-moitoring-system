# Локальный запуск Auth, Gateway, Monitoring и Ecology

Требуются Java 21, Maven, Docker Compose, OpenSSL и curl. Все команды выполняются из корня репозитория. Приложения запускаются в четырёх отдельных терминалах с одинаковыми переменными окружения.

## 1. Инфраструктура и ключи

```sh
cp .env.example .env
# Задайте POSTGRES_PASSWORD в .env перед первым запуском PostgreSQL.
docker compose up -d
docker compose ps

# Для собственного файла .env с доверенными shell-значениями:
set -a
. ./.env
set +a

# Каждый запуск примера создаёт отдельную пару вне репозитория.
umask 077
export DCP_KEY_DIR="$(mktemp -d /private/tmp/dcp-local-keys.XXXXXX)"
openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 \
  -out "$DCP_KEY_DIR/auth-private.pem"
openssl pkey -in "$DCP_KEY_DIR/auth-private.pem" -pubout \
  -out "$DCP_KEY_DIR/auth-public.pem"

export AUTH_JWT_PRIVATE_KEY_FILE="file:$DCP_KEY_DIR/auth-private.pem"
export AUTH_JWT_PUBLIC_KEY_FILE="file:$DCP_KEY_DIR/auth-public.pem"
export AUTH_BOOTSTRAP_ADMIN_USERNAME=admin
export AUTH_BOOTSTRAP_ADMIN_EMAIL=admin@example.test
export AUTH_BOOTSTRAP_ADMIN_FIRST_NAME=Local
export AUTH_BOOTSTRAP_ADMIN_LAST_NAME=Admin
read -rs 'AUTH_BOOTSTRAP_ADMIN_PASSWORD?Пароль ADMIN (12–128 символов): '
export AUTH_BOOTSTRAP_ADMIN_PASSWORD
```

Команда ввода пароля приведена для zsh. В bash используйте `read -rs -p 'Пароль ADMIN: ' AUTH_BOOTSTRAP_ADMIN_PASSWORD`. Не записывайте пароль в Git. Docker Compose читает `.env`, а Maven получает переменные только из окружения терминала. Смена пароля PostgreSQL в `.env` не меняет пароль в ранее созданном volume.

При первом запуске Auth создаёт ADMIN из bootstrap-переменных; при наличии активного ADMIN повторное создание не выполняется. После создания учётной записи bootstrap-пароль можно удалить из окружения и secret-хранилища. Без активного ADMIN и bootstrap-данных Auth не стартует.

Auth требует PKCS#8 private PEM и X.509 public PEM одной RSA-пары длиной минимум 2048 бит. Private key получает только Auth; Gateway, Monitoring и Ecology достаточно публичного ключа. `file:` URI подходит всем четырём приложениям. Ключи в `/private/tmp` предназначены только для локального запуска и могут быть удалены системой.

## 2. Запуск приложений

Генерируйте пару ключей один раз. В остальные терминалы скопируйте то же значение `AUTH_JWT_PUBLIC_KEY_FILE`; повторный запуск блока генерации создаст другую пару. В каждом терминале задайте нужные переменные из предыдущего раздела (для Gateway/Monitoring/Ecology private key и bootstrap-пароль не требуются), затем выполните одну команду:

```sh
# Терминал 1: Auth, порт 8081
mvn -pl services/auth-service spring-boot:run

# Терминал 2: Monitoring, порт 8082
mvn -pl services/monitoring-service spring-boot:run

# Терминал 3: Gateway, порт 8080
mvn -pl gateway/api-gateway spring-boot:run

# Терминал 4: Ecology, порт 8083
mvn -pl services/ecology-service spring-boot:run
```

Liquibase создаёт схему каждого сервиса в его собственной БД, Hibernate выполняет `validate`. Проверки: `curl http://localhost:8081/actuator/health`, аналогично порты 8082, 8083 и 8080. Gateway направляет Auth/users/roles/audit в Auth, `/api/v1/ecology/**` в Ecology, остальные разрешённые Monitoring-пути — в Monitoring. Примеры каталога — в [отдельной инструкции](ecology-catalog.md).

| Переменная | Значение по умолчанию / назначение |
| --- | --- |
| `SERVER_PORT` | 8081 Auth, 8082 Monitoring, 8083 Ecology, 8080 Gateway; задавать отдельно для процесса |
| `AUTH_DB_URL`, `MONITORING_DB_URL`, `ECOLOGY_DB_URL` | `jdbc:postgresql://localhost:5432/auth_db`, `.../monitoring_db`, `.../ecology_db` |
| `AUTH_DB_USERNAME`, `MONITORING_DB_USERNAME`, `ECOLOGY_DB_USERNAME` | `POSTGRES_USER`, затем `dcp` |
| `AUTH_DB_PASSWORD`, `MONITORING_DB_PASSWORD`, `ECOLOGY_DB_PASSWORD` | `POSTGRES_PASSWORD`, затем локальное значение из конфигурации |
| `REDIS_HOST`, `REDIS_PORT`, `REDIS_PASSWORD` | `localhost`, `6379`, пусто |
| `AUTH_JWT_ISSUER`, `AUTH_JWT_AUDIENCE` | `dcp-auth`, `dcp-api`; одинаковые во всех приложениях |
| `AUTH_ACCESS_TTL`, `AUTH_REFRESH_TTL` | `PT15M`, `P7D` |
| `AUTH_RATE_LIMIT_WINDOW` | `PT1M` |
| `AUTH_RATE_LIMIT_LOGIN`, `AUTH_RATE_LIMIT_REGISTER` | 5, 20 запросов на IP за окно |
| `AUTH_RATE_LIMIT_REFRESH`, `AUTH_RATE_LIMIT_SENSITIVE` | 10, 60 запросов на IP за окно |
| `AUTH_SERVICE_URI`, `MONITORING_SERVICE_URI`, `ECOLOGY_SERVICE_URI` | `http://localhost:8081`, `http://localhost:8082`, `http://localhost:8083` |
| `FRONTEND_ORIGIN` | `http://localhost:5173`, разрешённый CORS origin |

## 3. Проверка сценария

```sh
curl -sS -X POST http://localhost:8080/api/v1/auth/login \
  -H 'Content-Type: application/json' \
  --data-binary @/private/tmp/dcp-login.json
```

Перед вызовом создайте локальный файл `/private/tmp/dcp-login.json` с полями `username` и `password` своей учётной записи; ограничьте доступ `chmod 600`. Ответ содержит `accessToken`, `refreshToken`, `expiresIn` и пользователя с ролями. Не сохраняйте ответ с токенами в репозиторий.

Передайте полученный access token в `Authorization: Bearer <accessToken>`:

- `GET /api/v1/auth/me` — текущий пользователь.
- `GET /api/v1/data-centers` — доступ ADMIN, STORAGE_ADMIN, AUDITOR; без JWT — 401, с ролью USER — 403.
- `GET /api/v1/users` и `GET /api/v1/roles` — ADMIN.
- `PUT /api/v1/users/{id}/roles`, тело `{"roles":["STORAGE_ADMIN"]}` — заменить роли пользователя от имени ADMIN.
- `POST /api/v1/auth/refresh`, тело `{"refreshToken":"..."}` — получить новую пару; повторное использование старого refresh — 401.
- `POST /api/v1/auth/logout`, Bearer JWT и тело с refresh — отозвать refresh.

Открытая регистрация `POST /api/v1/auth/register` принимает `username`, `email`, `password`, `firstName`, `lastName` и всегда назначает только USER. Для Monitoring нужно назначить соответствующую роль и заново войти. Ранее выпущенный JWT сохраняет прежние права до `exp`, максимум 15 минут; logout, блокировка и смена ролей отзывают refresh. Последнего активного ADMIN нельзя заблокировать или лишить роли ADMIN: 422.

Redis rate limit возвращает 429 и `Retry-After`, при недоступности Redis операции с лимитом возвращают 503. Внешние запросы должны идти через Gateway: он заменяет клиентские IP-заголовки транспортным IP. Auth-порт доступен только доверенному Gateway/внутренней сети; это условие доверия к `X-Auth-Client-IP`. Для размещения Gateway за reverse proxy нужен отдельный контракт доверенных proxy; текущая конфигурация использует TCP peer.

## 4. Автотесты

```sh
java -version  # Java 21
mvn -B -ntp clean verify
```

Testcontainers поднимает изолированные PostgreSQL и Redis для Auth, PostgreSQL для Monitoring и Ecology. Тесты проверяют Liquibase, Hibernate validation, реальные API Auth, конкурентные операции и полный запуск Monitoring. Дополнительные HTTP-тесты проверяют матрицу ролей на реальных контроллерах с подменёнными бизнес-сервисами. Полный Gateway запускается с HTTP-заглушкой downstream для проверки маршрутизации, CORS и заголовков. Каталог Ecology требует только PostgreSQL и public key, Redis/Kafka ему не нужны. Это не заменяет демонстрацию всей системы с Kafka/анализом и React. Нужен доступ к Docker daemon и загрузке контейнерных образов; результаты находятся в `target/surefire-reports` каждого модуля.
