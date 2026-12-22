#!/usr/bin/env bash
set -euo pipefail
umask 077
export LC_ALL=C

script_dir=$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)

if [[ $# != 1 || ( $1 != daily && $1 != hourly ) ]]; then
    echo 'Использование: DCP_BACKUP_ROOT=/absolute/path schedule.sh daily|hourly' >&2
    exit 2
fi
if [[ ${DCP_BACKUP_ROOT:-} != /* ]]; then
    echo 'DCP_BACKUP_ROOT должен быть абсолютным путём к каталогу резервных копий.' >&2
    exit 2
fi

trap 'status=$?; printf "%s backup %s exit=%s\n" "$(date -u +%FT%TZ)" "$1" "$status" >&2; exit "$status"' EXIT
mkdir -p -- "$DCP_BACKUP_ROOT"
backup_root=$(cd -- "$DCP_BACKUP_ROOT" && pwd -P)
today=$(date -u +%Y%m%d)

if [[ $1 == daily ]]; then
    logical_dir="$backup_root/logical-$today"
    full_dir="$backup_root/full-$today"
    if [[ -d $logical_dir ]]; then
        "$script_dir/logical.sh" verify "$logical_dir"
    else
        "$script_dir/logical.sh" backup "$logical_dir"
    fi
    if [[ -d $full_dir ]]; then
        "$script_dir/physical.sh" verify "$full_dir"
    else
        "$script_dir/physical.sh" full "$full_dir"
    fi
else
    # Имена полных копий сортируются по дате UTC. Недописанные каталоги
    # не учитываются, пока physical.sh не запишет SHA256SUMS.
    latest_full=''
    for candidate in "$backup_root"/full-[0-9][0-9][0-9][0-9][0-9][0-9][0-9][0-9]; do
        if [[ -f $candidate/data.tar && -f $candidate/SHA256SUMS ]]; then
            latest_full=$candidate
        fi
    done
    if [[ -z $latest_full ]]; then
        echo 'Полная физическая копия отсутствует. Сначала выполните schedule.sh daily.' >&2
        exit 1
    fi
    timestamp=$(date -u +%Y%m%dT%H%M%SZ)
    base_date=${latest_full##*/full-}
    "$script_dir/physical.sh" incremental "$latest_full" "$backup_root/diff-$base_date-$timestamp"
fi
