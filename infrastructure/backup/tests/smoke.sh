#!/usr/bin/env bash
set -euo pipefail
umask 077

backup_scripts=$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)
repo_dir=$(cd "$backup_scripts/../.." && pwd)
workspace=$(mktemp -d "${TMPDIR:-/tmp}/dcp-backup-smoke.XXXXXXXX")
workspace=$(cd "$workspace" && pwd -P)
export DCP_COMPOSE_FILE="$workspace/compose.yml"
export DCP_COMPOSE_OVERRIDE="$repo_dir/docker-compose.backup.yml"
export DCP_COMPOSE_PROJECT="dcp-backup-qa-$$"
export DCP_BACKUP_ROOT="$workspace/backup storage"
restore_container="${DCP_COMPOSE_PROJECT}-restored"
restore_volume=""
restore_started=false
compose=(docker compose -p "$DCP_COMPOSE_PROJECT" -f "$DCP_COMPOSE_FILE" -f "$DCP_COMPOSE_OVERRIDE")

cleanup() {
    local status=$?
    trap - EXIT
    if [[ $restore_started == true ]]; then
        docker rm -f "$restore_container" >/dev/null 2>&1 || true
    fi
    if [[ -n $restore_volume ]]; then
        docker volume rm "$restore_volume" >/dev/null 2>&1 || true
    fi
    "${compose[@]}" down -v >/dev/null 2>&1 || true
    rm -rf -- "$workspace"
    exit "$status"
}
trap cleanup EXIT

fail() { printf 'FAIL: %s\n' "$*" >&2; exit 1; }
expect_failure() {
    if "$@"; then
        fail "Ожидался ненулевой exit code: $*"
    fi
}
assert_equal() { [[ $1 == "$2" ]] || fail "Ожидалось [$2], получено [$1]"; }
query() {
    local db=$1 sql=$2
    "${compose[@]}" exec -T postgres psql -X -v ON_ERROR_STOP=1 -At -U qa_user -d "$db" -c "$sql"
}
restored_query() {
    local db=$1 sql=$2
    docker exec "$restore_container" psql -X -v ON_ERROR_STOP=1 -At -U qa_user -d "$db" -c "$sql"
}

cp "$repo_dir/infrastructure/postgres/init.sql" "$workspace/init.sql"
# The container runs initialization SQL as its postgres user (a different UID on Linux).
# Keep the workspace private, but make this mounted, non-secret fixture readable.
chmod 644 "$workspace/init.sql"
cat > "$DCP_COMPOSE_FILE" <<'YAML'
services:
  postgres:
    image: postgres:17-alpine
    environment:
      POSTGRES_USER: qa_user
      POSTGRES_PASSWORD: qa_smoke_only
      POSTGRES_DB: postgres
    volumes:
      - pgdata:/var/lib/postgresql/data
      - ./init.sql:/docker-entrypoint-initdb.d/01-init.sql:ro
volumes:
  pgdata:
YAML
for script in "$backup_scripts"/*.sh "$backup_scripts/tests/smoke.sh"; do
    bash -n "$script"
done
"${compose[@]}" config --quiet
"${compose[@]}" up -d postgres
ready=false
for attempt in $(seq 1 60); do
    if "${compose[@]}" exec -T postgres pg_isready -h 127.0.0.1 -U qa_user -d ecology_db >/dev/null 2>&1; then
        ready=true
        break
    fi
    sleep 1
done
if [[ $ready != true ]]; then
    "${compose[@]}" ps -a >&2 || true
    "${compose[@]}" logs --no-color postgres >&2 || true
    fail 'Тестовый кластер не стал доступен'
fi
assert_equal "$(query postgres 'SHOW summarize_wal')" on
for database in auth_db monitoring_db ecology_db; do
    query "$database" "CREATE SCHEMA smoke; CREATE TABLE smoke.items (id bigint GENERATED ALWAYS AS IDENTITY PRIMARY KEY, label text UNIQUE NOT NULL, quantity integer CHECK(quantity > 0)); INSERT INTO smoke.items(label,quantity) VALUES ('keep',1),('delete',2);" >/dev/null
done

mkdir -p "$DCP_BACKUP_ROOT"
logical="$DCP_BACKUP_ROOT/logical manual"
"$backup_scripts/logical.sh" backup "$logical"
"$backup_scripts/logical.sh" verify "$logical"
expect_failure "$backup_scripts/logical.sh" backup "$logical"
for database in auth_db monitoring_db ecology_db; do
    target="restored_$database"
    "$backup_scripts/logical.sh" restore "$logical" "$database" "$target"
    assert_equal "$(query "$target" "SELECT string_agg(id||':'||label||':'||quantity,',' ORDER BY id) FROM smoke.items")" '1:keep:1,2:delete:2'
    assert_equal "$(query "$target" "INSERT INTO smoke.items(label,quantity) VALUES ('new',3) RETURNING id" | head -1)" 3
    expect_failure query "$target" "INSERT INTO smoke.items(label,quantity) VALUES ('keep',1)"
    expect_failure query "$target" "INSERT INTO smoke.items(label,quantity) VALUES ('bad',0)"
    assert_equal "$(query "$database" 'SELECT count(*) FROM smoke.items')" 2
done
expect_failure "$backup_scripts/logical.sh" restore "$logical" monitoring_db restored_monitoring_db
expect_failure "$backup_scripts/logical.sh" restore "$logical" monitoring_db monitoring_db
expect_failure "$backup_scripts/logical.sh" restore "$logical" monitoring_db 'bad;sql'
assert_equal "$(query restored_monitoring_db 'SELECT count(*) FROM smoke.items')" 3
assert_equal "$(query monitoring_db 'SELECT count(*) FROM smoke.items')" 2
cp -R "$logical" "$workspace/logical damaged"
printf x >> "$workspace/logical damaged/auth_db.dump"
expect_failure "$backup_scripts/logical.sh" verify "$workspace/logical damaged"
expect_failure "$backup_scripts/logical.sh" restore "$workspace/logical damaged" ecology_db rejected_restore
assert_equal "$(query postgres "SELECT count(*) FROM pg_database WHERE datname='rejected_restore'")" 0
expect_failure "$backup_scripts/logical.sh" verify "$workspace/absent"
expect_failure "$backup_scripts/logical.sh" backup
printf 'PASS: logical backup, restore, constraints, sequences, corruption, overwrite\n'

# Daily создаёт полный физический снимок, hourly использует его после изменений.
expect_failure "$backup_scripts/schedule.sh" hourly
"$backup_scripts/schedule.sh" daily
utc_date=$(date -u +%Y%m%d)
full="$DCP_BACKUP_ROOT/full-$utc_date"
"$backup_scripts/physical.sh" verify "$full"
"$backup_scripts/schedule.sh" daily
expect_failure "$backup_scripts/physical.sh" full "$full"
for database in monitoring_db ecology_db; do
    query "$database" "UPDATE smoke.items SET quantity=7 WHERE label='keep'; DELETE FROM smoke.items WHERE label='delete'; INSERT INTO smoke.items(label,quantity) VALUES ('insert',9);" >/dev/null
done
# Неполный каталог с более поздней датой не должен стать базой.
mkdir "$DCP_BACKUP_ROOT/full-99999999"
printf partial > "$DCP_BACKUP_ROOT/full-99999999/data.tar"
"$backup_scripts/schedule.sh" hourly
shopt -s nullglob
differentials=("$DCP_BACKUP_ROOT"/diff-"$utc_date"-*)
[[ ${#differentials[@]} == 1 ]] || fail 'Ожидалась единственная дифференциальная копия'
differential=${differentials[0]}
"$backup_scripts/physical.sh" verify "$differential"
combined="$DCP_BACKUP_ROOT/combined snapshot"
"$backup_scripts/physical.sh" combine "$full" "$differential" "$combined"
"$backup_scripts/physical.sh" verify "$combined"
expect_failure "$backup_scripts/physical.sh" combine "$full" "$differential" "$combined"
expect_failure "$backup_scripts/physical.sh" incremental "$differential" "$workspace/bad incremental"
[[ ! -e "$workspace/bad incremental" ]] || fail 'Остался незавершённый снимок'
expect_failure "$backup_scripts/physical.sh" combine "$full" "$full" "$workspace/bad combine"
[[ ! -e "$workspace/bad combine" ]] || fail 'Остался незавершённый снимок'
expect_failure "$backup_scripts/physical.sh" verify "$workspace/absent"
expect_failure "$backup_scripts/physical.sh" full
cp -R "$full" "$workspace/physical damaged"
printf x >> "$workspace/physical damaged/data.tar"
expect_failure "$backup_scripts/physical.sh" verify "$workspace/physical damaged"
expect_failure "$backup_scripts/physical.sh" incremental "$workspace/physical damaged" "$workspace/bad checksum"
[[ ! -e "$workspace/bad checksum" ]] || fail 'Снимок опубликован после ошибки checksum'
# Другая полная копия того же кластера не подходит по LSN к прежней дифференциальной.
other_full="$DCP_BACKUP_ROOT/other full"
"$backup_scripts/physical.sh" full "$other_full"
expect_failure "$backup_scripts/physical.sh" combine "$other_full" "$differential" "$workspace/incompatible"
[[ ! -e "$workspace/incompatible" ]] || fail 'Опубликована несовместимая копия'

restore_volume=$(docker volume create)
docker run --rm -i -v "$restore_volume:/restore" postgres:17-alpine sh -ec '
    tar -xf - -C /restore
    test -f /restore/pgdata/PG_VERSION
    if grep -q "^INCREMENTAL FROM LSN:" /restore/pgdata/backup_label; then exit 1; fi
    chown -R postgres:postgres /restore/pgdata
    chmod 700 /restore/pgdata
' < "$combined/data.tar"
docker run -d --name "$restore_container" --network none \
    -v "$restore_volume:/var/lib/postgresql/data" \
    -e PGDATA=/var/lib/postgresql/data/pgdata postgres:17-alpine >/dev/null
restore_started=true
restored_ready=false
for attempt in $(seq 1 60); do
    if docker exec "$restore_container" pg_isready -U qa_user -d postgres >/dev/null 2>&1; then
        restored_ready=true
        break
    fi
    sleep 1
done
if [[ $restored_ready != true ]]; then
    docker logs "$restore_container" >&2 || true
    fail 'Восстановленный кластер не стал доступен'
fi
assert_equal "$(restored_query auth_db "SELECT string_agg(id||':'||label||':'||quantity,',' ORDER BY id) FROM smoke.items")" '1:keep:1,2:delete:2'
for database in monitoring_db ecology_db; do
    assert_equal "$(restored_query "$database" "SELECT string_agg(id||':'||label||':'||quantity,',' ORDER BY id) FROM smoke.items")" '1:keep:7,3:insert:9'
    assert_equal "$(restored_query "$database" "INSERT INTO smoke.items(label,quantity) VALUES ('restored',10) RETURNING id" | head -1)" 4
    assert_equal "$(query "$database" 'SELECT count(*) FROM smoke.items')" 2
done
printf 'PASS: schedule, physical full/differential/combine, WAL verification, isolated PostgreSQL recovery\n'
