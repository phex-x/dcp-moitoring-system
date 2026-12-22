# Резервное копирование и восстановление PostgreSQL

Все три БД находятся в одном экземпляре PostgreSQL 17. Логические дампы позволяют восстановить отдельную БД. Физические копии содержат весь кластер, включая роли и состояния трёх БД; дифференциальная копия содержит изменённые блоки относительно указанной полной копии.

## Подготовка

Требуется Docker Engine с Compose v2 и Bash. Выполняйте команды из корня репозитория. Архивы храните в отдельном защищённом каталоге, желательно на другом носителе. Они могут содержать пароли в виде хешей, персональные данные и историю измерений.

```bash
export DCP_BACKUP_ROOT="$HOME/dcp-backups"
export DCP_COMPOSE_OVERRIDE=docker-compose.backup.yml
mkdir -p -m 700 "$DCP_BACKUP_ROOT"
docker compose -f docker-compose.yml -f docker-compose.backup.yml up -d postgres
```

Override включает WAL summarization для нативных дифференциальных копий PostgreSQL 17. Его запуск может пересоздать контейнер PostgreSQL с коротким перерывом, сохраняя текущий volume. Включите настройку перед первым физическим полным снимком. Для другого экземпляра задайте `DCP_COMPOSE_FILE` и, при необходимости, `DCP_COMPOSE_PROJECT`. Например, для демонстрационного стенда с отдельным Compose-файлом используйте его путь и имя проекта. Скрипты используют сервис `postgres` выбранного проекта.

## Полные логические копии

```bash
snapshot="$DCP_BACKUP_ROOT/logical-$(date -u +%Y%m%dT%H%M%SZ)"
infrastructure/backup/logical.sh backup "$snapshot"
infrastructure/backup/logical.sh verify "$snapshot"
ls -lh "$snapshot"
```

Каталог содержит `auth_db.dump`, `monitoring_db.dump`, `ecology_db.dump`, `SHA256SUMS`. Копирование каждой БД выполняется в собственном согласованном снимке. При восстановлении нескольких БД с общим состоянием используйте физическую копию кластера.

### Восстановление одной БД

```bash
infrastructure/backup/logical.sh restore "$snapshot" monitoring_db monitoring_restored
# Используйте те же -f/-p, если выбран отдельный Compose-проект.
docker compose exec -T postgres sh -c 'psql -X -U "$POSTGRES_USER" -d monitoring_restored -c "\dt"'
```

Дамп восстанавливается в новую БД в одной транзакции. Имя должно быть свободно, рабочие и системные имена запрещены. Проверьте количество строк ключевых таблиц, историю миграций Liquibase и прикладные выборки. Для реального переключения остановите сервис, измените его JDBC URL (`AUTH_DB_URL`, `MONITORING_DB_URL` или `ECOLOGY_DB_URL`) на проверенную восстановленную БД, запустите сервис, проверьте health и API. Сохраняйте исходную БД до окончания проверки. При необходимости переключение обратно выполняется тем же способом.

## Полная и дифференциальная физические копии

```bash
full="$DCP_BACKUP_ROOT/full-$(date -u +%Y%m%dT%H%M%SZ)"
infrastructure/backup/physical.sh full "$full"
# После full внесите изменения в Monitoring и Ecology через API.
diff="$DCP_BACKUP_ROOT/diff-$(date -u +%Y%m%dT%H%M%SZ)"
infrastructure/backup/physical.sh incremental "$full" "$diff"
combined="$DCP_BACKUP_ROOT/combined-$(date -u +%Y%m%dT%H%M%SZ)"
infrastructure/backup/physical.sh combine "$full" "$diff" "$combined"
infrastructure/backup/physical.sh verify "$combined"
```

В каждом каталоге `data.tar` и `SHA256SUMS`. Внутри архива находится `pgdata/` с манифестом PostgreSQL и необходимыми WAL. Суммы проверяются на уровне архива, файлов и WAL. `combine` создаёт полный снимок на момент дифференциальной копии. Храните базовый full, пока нужны его дифференциальные копии. При отсутствии нужных WAL summaries сделайте новый full. Для выполнения `combine` требуется место под обе распакованные копии и объединённый снимок в хранилище Docker. Эта стратегия обеспечивает восстановление на момент готовой копии.

### Проверка восстановления кластера в отдельном контейнере

Следующие команды запускают отдельный экземпляр PostgreSQL из проверенного полного снимка. Используйте `combined` из предыдущего примера либо `full` для восстановления состояния на момент полной копии. Контейнер запускается без сети и без публикации порта, в автоматически выделенном отдельном volume. Укажите пользователя PostgreSQL исходного кластера (по умолчанию `dcp`).

```bash
infrastructure/backup/physical.sh verify "$combined"
restore_volume=$(docker volume create)
docker run --rm -i -v "$restore_volume:/restore" postgres:17-alpine sh -ec '
  tar -xf - -C /restore
  test -f /restore/pgdata/PG_VERSION
  if grep -q "^INCREMENTAL FROM LSN:" /restore/pgdata/backup_label; then
    echo "Сначала объедините дифференциальную копию с полной" >&2
    exit 1
  fi
  chown -R postgres:postgres /restore/pgdata
  chmod 700 /restore/pgdata
' < "$combined/data.tar"
restore_container=$(docker run -d --network none \
  -v "$restore_volume:/var/lib/postgresql/data" \
  -e PGDATA=/var/lib/postgresql/data/pgdata postgres:17-alpine)
restore_user=dcp
(
  set -e
  for attempt in $(seq 1 60); do
    if docker exec "$restore_container" pg_isready -U "$restore_user" -d postgres >/dev/null 2>&1; then
      break
    fi
    sleep 1
  done
  docker exec "$restore_container" pg_isready -U "$restore_user" -d postgres
  for database in auth_db monitoring_db ecology_db; do
    docker exec "$restore_container" psql -X -v ON_ERROR_STOP=1 -U "$restore_user" -d "$database" -c '\dt'
  done
)
```

Сравните данные с исходным кластером. В Monitoring и Ecology должны присутствовать записи, созданные после full и перед differential. При ошибке запуска посмотрите `docker logs "$restore_container"`. После проверки при необходимости удалите только созданные для проверки контейнер и volume:

```bash
docker rm -f "$restore_container"
docker volume rm "$restore_volume"
```

## Ежедневное и ежечасное расписание

`infrastructure/backup/schedule.sh daily` создаёт логические дампы и полную физическую копию за текущую дату UTC. Повторный запуск проверяет уже записанные результаты. `hourly` использует последнюю полную копию и создаёт дифференциальный снимок с уникальной меткой времени.

Пример crontab пользователя, имеющего доступ к Docker (подставьте свои абсолютные пути и имя Compose-проекта, а также PATH с Docker CLI). Время запуска задаёт локальная зона cron, имена копий формируются по UTC.

```cron
PATH=/usr/local/bin:/opt/homebrew/bin:/usr/bin:/bin
DCP_BACKUP_ROOT=/absolute/path/to/dcp-backups
DCP_COMPOSE_FILE=/absolute/path/to/repo/docker-compose.yml
DCP_COMPOSE_OVERRIDE=/absolute/path/to/repo/docker-compose.backup.yml
DCP_COMPOSE_PROJECT=dcp-monitoring-system
5 0 * * * /absolute/path/to/repo/infrastructure/backup/schedule.sh daily >> /absolute/path/to/dcp-backups/backup.log 2>&1
35 * * * * /absolute/path/to/repo/infrastructure/backup/schedule.sh hourly >> /absolute/path/to/dcp-backups/backup.log 2>&1
```

Заранее создайте каталог с правами `0700`. Вручную запустите `schedule.sh daily`, затем `schedule.sh hourly` перед включением cron. Проверяйте журнал и ненулевые коды возврата cron. При повреждении существующей копии сохраните её для диагностики и создайте новый снимок с другим именем. Удаляйте старые копии после проверки потребности в восстановлении; базовый full и связанные diff удаляются вместе. Регулярно выполняйте тестовое восстановление. Архивы не добавляются в Git.

## Ссылки

- [Контракт и критерии приёмки](../specs/backup-restore.md).
- [PostgreSQL 17: pg_basebackup](https://www.postgresql.org/docs/17/app-pgbasebackup.html).
- [PostgreSQL 17: pg_combinebackup](https://www.postgresql.org/docs/17/app-pgcombinebackup.html).
- [PostgreSQL 17: pg_verifybackup](https://www.postgresql.org/docs/17/app-pgverifybackup.html).
