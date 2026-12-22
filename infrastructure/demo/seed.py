"""Учебные данные для локального стенда. Все изменения выполняются через Gateway."""

import hashlib
import json
import math
import os
import time
from datetime import datetime, timedelta, timezone
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen

BASE = os.environ.get("GATEWAY_URL", "http://gateway:8080").rstrip("/") + "/api/v1"
PASSWORD = os.environ["DEMO_PASSWORD"]
TOKEN = None
REFRESH_TOKEN = None
REFRESH_AT = 0
NOW = datetime.now(timezone.utc).replace(microsecond=0)


def request(path, body=None, key=None, missing_ok=False):
    headers = {"Content-Type": "application/json"}
    if TOKEN and path not in ("/auth/login", "/auth/refresh"):
        headers["Authorization"] = f"Bearer {TOKEN}"
    if key:
        headers["Idempotency-Key"] = key
    payload = None if body is None else json.dumps(body).encode()
    try:
        with urlopen(Request(BASE + path, payload, headers), timeout=90) as response:
            return json.load(response) if response.status != 204 else None
    except HTTPError as error:
        if missing_ok and error.code == 404:
            return None
        detail = "" if path in ("/auth/login", "/auth/refresh") else error.read().decode()
        raise RuntimeError(f"{path}: HTTP {error.code} {detail}") from error


def remember_tokens(response):
    global TOKEN, REFRESH_TOKEN, REFRESH_AT
    TOKEN = response["accessToken"]
    REFRESH_TOKEN = response["refreshToken"]
    lifetime = response["expiresIn"]
    REFRESH_AT = time.monotonic() + lifetime - min(30, lifetime / 2)


def refresh():
    remember_tokens(request("/auth/refresh", {"refreshToken": REFRESH_TOKEN}))


def api(path, body=None, key=None, missing_ok=False):
    if REFRESH_TOKEN and time.monotonic() >= REFRESH_AT:
        refresh()
    try:
        return request(path, body, key, missing_ok)
    except RuntimeError as error:
        if not REFRESH_TOKEN or not isinstance(error.__cause__, HTTPError) or error.__cause__.code != 401:
            raise
        refresh()
        return request(path, body, key, missing_ok)


def login():
    deadline = time.monotonic() + 180
    while True:
        try:
            remember_tokens(request("/auth/login", {
                "username": os.environ.get("DEMO_USERNAME", "admin"), "password": PASSWORD,
            }))
            return
        except (URLError, TimeoutError, RuntimeError) as error:
            transient = isinstance(error, (URLError, TimeoutError)) or (
                isinstance(error.__cause__, HTTPError) and error.__cause__.code in (502, 503, 504)
            )
            if not transient or time.monotonic() >= deadline:
                raise
            time.sleep(3)


def rows(path, **filters):
    page = 0
    while True:
        params = urlencode(dict(filters, page=page, size=100))
        data = api(f"{path}?{params}")
        yield from data["items"] if "items" in data else data["content"]
        page += 1
        if page >= data["totalPages"]:
            break


def ensure(path, body, identity, **filters):
    for item in rows(path, **filters):
        if all(item.get(field) == body[field] for field in identity):
            return item, False
    item = api(path, body)
    return item, True


def iso(value):
    return value.isoformat().replace("+00:00", "Z")


def at(days):
    return iso(NOW - timedelta(days=days))


def users():
    for username, first, last, role in (
        ("operator", "Алексей", "Иванов", "USER"),
        ("steward", "Мария", "Соколова", "DATA_STEWARD"),
        ("storage", "Илья", "Петров", "STORAGE_ADMIN"),
        ("auditor", "Анна", "Волкова", "AUDITOR"),
    ):
        ensure("/users", dict(username=username, email=f"{username}@example.test",
            password=PASSWORD, firstName=first, lastName=last, roles=[role]), ("username",))


def time_grid(end):
    return [end - timedelta(hours=offset) for offset in range(14 * 24 - 1, -1, -1)]


def occupied_hours(grid, measurements):
    # Энергия в существующей точке относится к интервалу до measuredAt.
    # В частности, прежний seed записывал по 3 часа энергии в одну точку.
    # Сохраняем эти точки и пропускаем все новые интервалы, которые их перекрыли бы.
    hour_seconds = 3600
    occupied = set()
    for item in measurements:
        moment = datetime.fromisoformat(item["measuredAt"])
        occupied.add(moment)
        power = item.get("powerW")
        energy = item.get("energyIntervalKwh")
        if not power or not energy:
            continue
        interval_end = moment.timestamp()
        interval_start = interval_end - energy * 1000 / power * hour_seconds
        # Допуск одной секунды исключает ложное пересечение смежных
        # интервалов из-за округления энергии до шести знаков.
        occupied.update(point for point in grid
                        if point.timestamp() > interval_start + 1
                        and point.timestamp() - hour_seconds < interval_end - 1)
    return occupied


def fill_measurements(center_region, source, server, index, grid):
    existing = rows("/measurements", serverId=server["id"], sourceId=source["id"],
        **{"from": iso(grid[0] - timedelta(hours=1)), "to": iso(datetime.now(timezone.utc))})
    occupied = occupied_hours(grid, existing)
    points = []
    for moment in grid:
        if moment in occupied:
            continue
        phase = 2 * math.pi * (moment.hour - 8) / 24
        load = 52 + 23 * math.sin(phase) + 7 * math.sin(moment.day + index)
        power = round(190 + index * 29 + load * 4.2 + {"MSK": 40, "SPB": 0, "KZN": 20}[center_region], 2)
        points.append(dict(serverId=server["id"], sourceId=source["id"], measuredAt=iso(moment),
            powerW=power, energyIntervalKwh=round(power / 1000, 6),
            cpuLoadPct=round(load, 2), memoryUsagePct=round(47 + index * 3 + load / 5, 2),
            temperatureC=round(32 + load / 3, 2), qualityStatus="VALID"))
    for offset in range(0, len(points), 1000):
        batch = points[offset:offset + 1000]
        key = hashlib.sha256(json.dumps(batch, sort_keys=True).encode()).hexdigest()
        result = api("/measurements/bulk", {"measurements": batch}, key=f"demo-{key}")
        if result["savedCount"] != len(batch):
            raise RuntimeError(f"Неполный импорт измерений: {server['hostname']}")
        print(f"{server['hostname']}: импортировано {result['savedCount']} измерений")


def unavailable_source(center):
    source, _ = ensure("/sources", dict(dataCenterId=center["id"], name="DEMO MSK — недоступный CSV",
        type="CSV", endpoint="demo-intentionally-missing.csv", status="ACTIVE", pollIntervalSec=3600),
        ("dataCenterId", "name"))
    failed = any(job["status"] == "FAILED" for job in rows("/collector/jobs", sourceId=source["id"]))
    if not failed:
        job = api(f"/sources/{source['id']}/sync", {"samplesPerServer": 3})
        if job["status"] != "FAILED":
            raise RuntimeError(f"Ожидался FAILED для недоступного CSV: {job['status']}")
    if api(f"/sources/{source['id']}")["status"] != "UNAVAILABLE":
        raise RuntimeError("Ожидался статус UNAVAILABLE для недоступного CSV")


def monitoring():
    grid = time_grid(NOW.replace(minute=0, second=0))
    for region, name, city, pue in (("MSK", "ЦОД Москва", "Москва", 1.4),
                                    ("SPB", "ЦОД Северо-Запад", "Санкт-Петербург", 1.35),
                                    ("KZN", "ЦОД Казань", "Казань", 1.28)):
        center, _ = ensure("/data-centers", dict(code=f"DEMO-{region}", name=name,
            location=city, timezone="Europe/Moscow", pueTarget=pue, status="ACTIVE"), ("code",))
        source, _ = ensure("/sources", dict(dataCenterId=center["id"], name=f"DEMO {region} — телеметрия",
            type="SIMULATOR", status="ACTIVE", pollIntervalSec=3600), ("dataCenterId", "name"))
        servers = []
        for rack_no in range(1, 4):
            rack, _ = ensure("/racks", dict(dataCenterId=center["id"], code=f"DEMO-{region}-R{rack_no}",
                name=f"Стойка {rack_no:02d}", powerCapacityW=10000, status="ACTIVE"), ("code",))
            for server_no in range(1, 5):
                index = (rack_no - 1) * 4 + server_no
                host = f"demo-{region.lower()}-r{rack_no}-s{server_no}"
                server, _ = ensure("/servers", dict(rackId=rack["id"], hostname=host, assetTag=host.upper(),
                    vendor="Dell", model="PowerEdge R750", cpuCores=32, ramGb=256,
                    ratedPowerW=1000, status="ACTIVE"), ("hostname",))
                servers.append((server, index))
        # Сначала успешная синхронизация, затем почасовое наполнение с учётом уже записанных интервалов.
        if not any(job["status"] == "SUCCEEDED" for job in rows("/collector/jobs", sourceId=source["id"])):
            job = api(f"/sources/{source['id']}/sync", {"samplesPerServer": 3})
            if job["status"] != "SUCCEEDED":
                raise RuntimeError(f"Сбор телеметрии: {job['status']}")
        for server, index in servers:
            fill_measurements(region, source, server, index, grid)
        if region == "MSK":
            unavailable_source(center)


def ecology():
    prefix = "/ecology"
    changes = []

    def track(item):
        for field in ("createdAt", "updatedAt", "finishedAt"):
            if item.get(field):
                changes.append(datetime.fromisoformat(item[field]))
        return item

    def tracked_ensure(path, body, identity, **filters):
        item, _ = ensure(prefix + path, body, identity, **filters)
        return track(item)

    managed = tracked_ensure("/sources", dict(name="DEMO — управляемое хранилище", type="OTHER",
        externalRef="demo://default", department="ИТ-эксплуатация"), ("name",))
    jobs = list(rows(prefix + "/inventory/jobs", sourceId=managed["id"]))
    succeeded = [job for job in jobs if job["status"] == "SUCCEEDED"]
    if not succeeded:
        # После завершившегося с FAILED задания повтор использует новый ключ.
        # При потерянном HTTP-ответе успешное задание обнаружится в истории.
        key = "demo-inventory-v1" if not jobs else f"demo-inventory-retry-{jobs[0]['id']}"
        job = api(f"{prefix}/sources/{managed['id']}/inventory", {}, key=key)
        if job["status"] != "SUCCEEDED":
            raise RuntimeError(f"Инвентаризация: {job['status']}")
        succeeded.append(job)
    for job in succeeded:
        track(job)
    for name, kind, department, catalog in (
        ("DEMO — корпоративный архив", "OBJECT_STORAGE", "Архив и резервирование", [
            ("backup-full-2025.tar", "ARCHIVE", "Резервные копии", 420, 400, "backup", "backup-team"),
            ("backup-full-copy.tar", "ARCHIVE", "Резервные копии", 420, 390, "backup", "backup-team"),
            ("backup-current.tar", "ARCHIVE", "Резервные копии", 180, 2, "current", "backup-team"),
            ("events-2024.json", "JSON", "Журналы", 75, 250, "events", "ops-team"),
            ("events-copy.json", "JSON", "Журналы", 75, 220, "events", "ops-team"),
            ("metrics-month.csv", "CSV", "Телеметрия", 32, 4, "metrics", "ops-team"),
        ]),
        ("DEMO — аналитическая БД", "DATABASE", "Аналитика", [
            ("transactions_2026", "TABLE", "Транзакции", 260, 1, "transactions", "analytics"),
            ("transactions_2025", "TABLE", "Транзакции", 195, 205, "old-transactions", "analytics"),
            ("client_report", "CSV", "Отчётность", 12, 125, "report", "analytics"),
            ("client_report_copy", "CSV", "Отчётность", 12, 118, "report", "analytics"),
            ("marketing_export", "CSV", "Отчётность", 24, 110, "export", None),
            ("daily_summary", "TABLE", "Отчётность", 8, 1, "summary", "analytics"),
        ]),
    ):
        source = tracked_ensure("/sources", dict(name=name, type=kind, department=department), ("name",))
        for filename, datatype, category, gigabytes, age, checksum, owner in catalog:
            body = dict(sourceId=source["id"], externalObjectId=f"demo/{filename}", name=filename,
                dataType=datatype, category=category, sizeBytes=gigabytes * 10**9,
                createdAtSource=at(age + 30), modifiedAtSource=at(age + 10), lastAccessedAt=at(age),
                checksumSha256=hashlib.sha256(checksum.encode()).hexdigest(),
                retentionUntil=at(age - 365), metadata={"environment": "demo"})
            if owner:
                body["ownerRef"] = owner
            tracked_ensure("/data-objects", body, ("sourceId", "externalObjectId"),
                sourceId=source["id"], includeInactive="true")
        if kind == "DATABASE":
            parent = None
            for version, age in enumerate((240, 110, 4), start=1):
                filename = f"analytics-report-v{version}.csv"
                body = dict(sourceId=source["id"], externalObjectId=f"demo/{filename}", name=filename,
                    dataType="CSV", category="Версии отчётов", sizeBytes=(30 + version * 5) * 10**9,
                    ownerRef="analytics", createdAtSource=at(age + 30), modifiedAtSource=at(age + 10),
                    lastAccessedAt=at(age), versionNo=version,
                    checksumSha256=hashlib.sha256(filename.encode()).hexdigest(),
                    metadata={"environment": "demo"})
                if parent is not None:
                    body["parentObjectId"] = parent
                item = tracked_ensure("/data-objects", body, ("sourceId", "externalObjectId"),
                    sourceId=source["id"], includeInactive="true")
                parent = item["id"]
            tracked_ensure("/data-objects", dict(sourceId=source["id"],
                externalObjectId="demo/quality-anomaly.bin", name="quality-anomaly.bin", dataType="BINARY",
                category="Контроль качества", sizeBytes=750 * 10**9, createdAtSource=at(231),
                modifiedAtSource=at(220), lastAccessedAt=at(210),
                checksumSha256=hashlib.sha256(b"quality-anomaly.bin").hexdigest(),
                metadata={"environment": "demo"}), ("sourceId", "externalObjectId"),
                sourceId=source["id"], includeInactive="true")
    required_fields = ["sizeBytes", "ownerRef", "lastAccessedAt", "checksumSha256"]
    tracked_ensure("/quality-profiles", dict(name="DEMO — полнота метаданных",
        requiredFields=required_fields), ("name",))
    quality = tracked_ensure("/quality-profiles", dict(name="DEMO — расширенные проверки качества",
        requiredFields=required_fields, allowedDataTypes=["ARCHIVE", "JSON", "CSV", "TABLE", "TEXT"],
        maxSizeBytes=500 * 10**9), ("name",))
    cost = tracked_ensure("/storage-cost-profiles", dict(name="DEMO — стоимость хранения",
        storageType="OBJECT_STORAGE", costPerGbMonth=2.5, currency="RUB",
        sourceReference="Учебный коэффициент", validFrom="2020-01-01"), ("name",))
    factor = tracked_ensure("/energy-factors", dict(name="DEMO — энергозатраты хранения",
        energyKwhPerGbMonth=0.012, sourceReference="Учебный коэффициент", validFrom="2020-01-01"), ("name",))
    current = api(prefix + "/metrics/current", missing_ok=True)
    # Проверяем даты даже у переиспользованных записей. Это позволяет завершить
    # пересчёт после прерывания предыдущего seed между созданием данных и recalculate.
    if not current or max(changes) > datetime.fromisoformat(current["catalogAsOf"]):
        api(prefix + "/recalculate", dict(periodStart=at(30), periodEnd=iso(NOW),
            volumeBudgetBytes=4 * 10**12, staleDays=90, qualityProfileId=quality["id"],
            costProfileId=cost["id"], energyFactorId=factor["id"]))
    policy, created = ensure(prefix + "/retention-policies", dict(sourceId=managed["id"],
        name="DEMO — архивирование и удаление", retentionDays=30, archiveAfterDays=90,
        deleteAfterDays=365, approvalRequired=True, active=True), ("name", "sourceId"))
    if created or not any(rows(prefix + "/retention/actions", policyId=policy["id"])):
        api(prefix + "/retention/evaluate", {"policyId": policy["id"]})


if __name__ == "__main__":
    login()
    users()
    monitoring()
    ecology()
    print("Учебные данные готовы.")
