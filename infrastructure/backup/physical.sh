#!/usr/bin/env bash
set -euo pipefail
umask 077

root_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/../.." && pwd)
compose=(docker compose)
compose_file=${DCP_COMPOSE_FILE:-docker-compose.yml}
[[ "$compose_file" = /* ]] || compose_file="$root_dir/$compose_file"
compose+=(-f "$compose_file")
if [[ -n ${DCP_COMPOSE_OVERRIDE:-} ]]; then
    override_file=$DCP_COMPOSE_OVERRIDE
    [[ "$override_file" = /* ]] || override_file="$root_dir/$override_file"
    compose+=(-f "$override_file")
fi
if [[ -n ${DCP_COMPOSE_PROJECT:-} ]]; then
    compose+=(-p "$DCP_COMPOSE_PROJECT")
fi

fail() {
    echo "Ошибка: $*" >&2
    exit 1
}

usage() {
    cat >&2 <<'USAGE'
Использование:
  physical.sh full <new-dir>
  physical.sh incremental <full-dir> <new-dir>
  physical.sh verify <dir>
  physical.sh combine <full-dir> <incremental-dir> <new-dir>
USAGE
    exit 1
}

checksum() {
    if command -v sha256sum >/dev/null 2>&1; then
        sha256sum < "$1" | awk '{print $1 "  data.tar"}'
    elif command -v shasum >/dev/null 2>&1; then
        shasum -a 256 < "$1" | awk '{print $1 "  data.tar"}'
    else
        fail "Нужна утилита sha256sum или shasum."
    fi
}

check_archive() {
    local directory=$1
    [[ -f "$directory/data.tar" && -f "$directory/SHA256SUMS" ]] ||
        fail "Не найден архив или SHA256SUMS в $directory."
    checksum "$directory/data.tar" | cmp -s - "$directory/SHA256SUMS" ||
        fail "Контрольная сумма не совпадает: $directory/data.tar."
}

output_dir=
cleanup() {
    if [[ -n "$output_dir" ]]; then
        rm -f -- "$output_dir/data.tar" "$output_dir/.SHA256SUMS.partial"
        rmdir -- "$output_dir" || true
    fi
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

prepare_output() {
    local destination=$1
    [[ -n "$destination" ]] || fail "Укажите каталог результата."
    mkdir -p -- "$(dirname -- "$destination")" || fail "Не удалось создать родительский каталог $destination."
    mkdir -- "$destination" || fail "Не удалось создать новый каталог $destination."
    output_dir=$destination
}

publish_output() {
    checksum "$output_dir/data.tar" > "$output_dir/.SHA256SUMS.partial"
    mv -- "$output_dir/.SHA256SUMS.partial" "$output_dir/SHA256SUMS"
    local published=$output_dir
    output_dir=
    echo "Готово: $published"
}

# Скрипт выполняется внутри контейнера PostgreSQL. В stdout записывается только tar.
create_backup() {
    local mode=$1
    "${compose[@]}" exec -T postgres sh -ec '
        workspace=$(mktemp -d)
        trap '\''rm -rf -- "$workspace"'\'' EXIT
        export PGPASSWORD=${POSTGRES_PASSWORD:-}
        set -- --pgdata="$workspace/pgdata" --username="$POSTGRES_USER" \
            --no-password --format=plain --wal-method=stream \
            --manifest-checksums=SHA256 --checkpoint=fast
        if [ "$0" = incremental ]; then
            mkdir "$workspace/base"
            tar -xf - -C "$workspace/base"
            pg_verifybackup "$workspace/base/pgdata" >&2
            if grep -q "^INCREMENTAL FROM LSN:" "$workspace/base/pgdata/backup_label"; then
                echo "Ошибка: нужна полная базовая копия." >&2
                exit 1
            fi
            set -- "$@" --incremental="$workspace/base/pgdata/backup_manifest"
        fi
        pg_basebackup "$@" >&2
        pg_verifybackup "$workspace/pgdata" >&2
        tar -cf - -C "$workspace" pgdata
    ' "$mode"
}

verify_backup() {
    local directory=$1
    check_archive "$directory"
    docker run --rm -i --network none postgres:17-alpine sh -ec '
        workspace=$(mktemp -d)
        trap '\''rm -rf -- "$workspace"'\'' EXIT
        tar -xf - -C "$workspace"
        pg_verifybackup "$workspace/pgdata"
    ' < "$directory/data.tar"
}

combine_backups() {
    local full_dir incremental_dir
    full_dir=$(cd -- "$1" && pwd -P)
    incremental_dir=$(cd -- "$2" && pwd -P)
    docker run --rm --network none \
        --mount "type=bind,source=$full_dir,target=/full,readonly" \
        --mount "type=bind,source=$incremental_dir,target=/incremental,readonly" \
        postgres:17-alpine sh -ec '
            workspace=$(mktemp -d)
            trap '\''rm -rf -- "$workspace"'\'' EXIT
            mkdir "$workspace/full" "$workspace/incremental"
            tar -xf /full/data.tar -C "$workspace/full"
            tar -xf /incremental/data.tar -C "$workspace/incremental"
            pg_verifybackup "$workspace/full/pgdata" >&2
            pg_verifybackup "$workspace/incremental/pgdata" >&2
            if grep -q "^INCREMENTAL FROM LSN:" "$workspace/full/pgdata/backup_label" ||
               ! grep -q "^INCREMENTAL FROM LSN:" "$workspace/incremental/pgdata/backup_label"; then
                echo "Ошибка: требуются полная и дифференциальная копии в указанном порядке." >&2
                exit 1
            fi
            pg_combinebackup --manifest-checksums=SHA256 --output="$workspace/pgdata" \
                "$workspace/full/pgdata" "$workspace/incremental/pgdata" >&2
            pg_verifybackup "$workspace/pgdata" >&2
            tar -cf - -C "$workspace" pgdata
        '
}

case "${1:-}" in
    full)
        [[ $# -eq 2 ]] || usage
        prepare_output "$2"
        create_backup full </dev/null > "$output_dir/data.tar"
        publish_output
        ;;
    incremental)
        [[ $# -eq 3 ]] || usage
        check_archive "$2"
        prepare_output "$3"
        create_backup incremental < "$2/data.tar" > "$output_dir/data.tar"
        publish_output
        ;;
    verify)
        [[ $# -eq 2 ]] || usage
        verify_backup "$2"
        ;;
    combine)
        [[ $# -eq 4 ]] || usage
        check_archive "$2"
        check_archive "$3"
        prepare_output "$4"
        combine_backups "$2" "$3" > "$output_dir/data.tar"
        publish_output
        ;;
    *) usage ;;
esac
