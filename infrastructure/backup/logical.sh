#!/usr/bin/env bash
set -euo pipefail
umask 077
export LC_ALL=C

repo_dir=$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)
databases=(auth_db monitoring_db ecology_db)

fail() {
    printf '%s\n' "$*" >&2
    exit 1
}

usage() {
    printf 'Использование: %s backup <new-dir> | verify <dir> | restore <dir> <source-db> <new-db>\n' "$0" >&2
    exit 1
}

compose_file=${DCP_COMPOSE_FILE:-docker-compose.yml}
[[ $compose_file = /* ]] || compose_file="$repo_dir/$compose_file"
compose=(docker compose -f "$compose_file")
if [[ -n ${DCP_COMPOSE_OVERRIDE:-} ]]; then
    override=$DCP_COMPOSE_OVERRIDE
    [[ $override = /* ]] || override="$repo_dir/$override"
    compose+=(-f "$override")
fi
if [[ -n ${DCP_COMPOSE_PROJECT:-} ]]; then
    compose+=(-p "$DCP_COMPOSE_PROJECT")
fi

postgres() {
    "${compose[@]}" exec -T postgres sh -ec '
        export PGUSER="${POSTGRES_USER:?}"
        export PGPASSWORD="${POSTGRES_PASSWORD-}"
        exec "$@"
    ' sh "$@"
}

checksums() {
    local directory=$1
    (
        cd -- "$directory"
        if command -v sha256sum >/dev/null 2>&1; then
            sha256sum auth_db.dump monitoring_db.dump ecology_db.dump
        else
            shasum -a 256 auth_db.dump monitoring_db.dump ecology_db.dump
        fi
    )
}

verify() {
    local directory=$1 db actual expected
    [[ -d $directory && -f $directory/SHA256SUMS ]] || fail "Нет готовой копии: $directory"
    for db in "${databases[@]}"; do
        [[ -f $directory/$db.dump ]] || fail "Отсутствует архив $db.dump"
    done

    # Сверяем только ожидаемые имена файлов и все три SHA-256.
    actual=$(checksums "$directory") || fail 'Не удалось вычислить контрольные суммы'
    expected=$(cat -- "$directory/SHA256SUMS") || fail 'Не удалось прочитать SHA256SUMS'
    [[ $actual = "$expected" ]] || fail 'Контрольные суммы SHA-256 не совпадают'

    for db in "${databases[@]}"; do
        postgres pg_restore --list < "$directory/$db.dump" > /dev/null ||
            fail "Нечитаемый архив $db.dump или недоступен PostgreSQL"
    done
}

backup() (
    local directory=$1 db
    [[ ! -e $directory && ! -L $directory ]] || fail "Каталог уже существует: $directory"
    mkdir -p -- "$(dirname -- "$directory")"
    mkdir -- "$directory" || fail "Не удалось создать каталог: $directory"
    # Пока SHA256SUMS отсутствует, каталог не считается готовой копией.
    trap 'rm -rf -- "$directory"' EXIT
    trap 'exit 1' HUP INT TERM

    for db in "${databases[@]}"; do
        postgres pg_dump --no-password --format=custom --dbname="$db" > "$directory/$db.dump" ||
            fail "Не удалось создать копию $db"
        postgres pg_restore --list < "$directory/$db.dump" > /dev/null ||
            fail "Не удалось прочитать созданный архив $db.dump"
    done
    checksums "$directory" > "$directory/.SHA256SUMS.tmp" || fail 'Не удалось вычислить SHA-256'
    mv -- "$directory/.SHA256SUMS.tmp" "$directory/SHA256SUMS"
    trap - EXIT HUP INT TERM
    printf 'Логическая копия создана: %s\n' "$directory"
)

restore() {
    local directory=$1 source_db=$2 target_db=$3
    case $source_db in
        auth_db|monitoring_db|ecology_db) ;;
        *) fail "Неизвестная исходная БД: $source_db" ;;
    esac
    [[ $target_db =~ ^[a-z_][a-z0-9_]{0,62}$ ]] || fail 'Некорректное имя новой БД'
    case $target_db in
        auth_db|monitoring_db|ecology_db|postgres|template0|template1)
            fail "Запрещено восстанавливать в рабочую или системную БД: $target_db" ;;
    esac

    verify "$directory"
    postgres createdb --no-password --maintenance-db=postgres --template=template0 -- "$target_db" ||
        fail "Не удалось создать новую БД $target_db (возможно, она уже существует)"
    if ! postgres pg_restore --no-password --single-transaction --exit-on-error --dbname="$target_db" \
        < "$directory/$source_db.dump"; then
        fail "Восстановление не удалось. Новая БД $target_db оставлена для ручной очистки. Исходная БД не изменена."
    fi
    printf 'БД %s восстановлена в %s\n' "$source_db" "$target_db"
}

case ${1:-} in
    backup)
        [[ $# -eq 2 && -n $2 ]] || usage
        backup "$2"
        ;;
    verify)
        [[ $# -eq 2 && -n $2 ]] || usage
        verify "$2"
        printf 'Логическая копия проверена: %s\n' "$2"
        ;;
    restore)
        [[ $# -eq 4 && -n $2 ]] || usage
        restore "$2" "$3" "$4"
        ;;
    *) usage ;;
esac
