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
NOW = datetime.now(timezone.utc).replace(microsecond=0)


def api(path, body=None, key=None, missing_ok=False):
    headers = {"Content-Type": "application/json"}
    if TOKEN:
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
        raise RuntimeError(f"{path}: HTTP {error.code} {error.read().decode()}") from error


def login():
    global TOKEN
    deadline = time.monotonic() + 180
    while True:
        try:
            TOKEN = api("/auth/login", {
                "username": os.environ.get("DEMO_USERNAME", "admin"), "password": PASSWORD,
            })["accessToken"]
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


def monitoring():
    end = NOW.replace(minute=0, second=0)
    start = end.replace(hour=0) - timedelta(days=7)
    for region, name, city, pue in (("MSK", "ЦОД Москва", "Москва", 1.4),
                                    ("SPB", "ЦОД Северо-Запад", "Санкт-Петербург", 1.35)):
        center, _ = ensure("/data-centers", dict(code=f"DEMO-{region}", name=name,
            location=city, timezone="Europe/Moscow", pueTarget=pue, status="ACTIVE"), ("code",))
        source, _ = ensure("/sources", dict(dataCenterId=center["id"], name=f"DEMO {region} — телеметрия",
            type="SIMULATOR", status="ACTIVE", pollIntervalSec=3600), ("dataCenterId", "name"))
        for rack_no in range(1, 3):
            rack, _ = ensure("/racks", dict(dataCenterId=center["id"], code=f"DEMO-{region}-R{rack_no}",
                name=f"Стойка {rack_no:02d}", powerCapacityW=10000, status="ACTIVE"), ("code",))
            for server_no in range(1, 4):
                index = rack_no * 3 + server_no
                host = f"demo-{region.lower()}-r{rack_no}-s{server_no}"
                server, _ = ensure("/servers", dict(rackId=rack["id"], hostname=host, assetTag=host.upper(),
                    vendor="Dell", model="PowerEdge R750", cpuCores=32, ramGb=256,
                    ratedPowerW=1000, status="ACTIVE"), ("hostname",))
                existing = {datetime.fromisoformat(item["measuredAt"]) for item in rows("/measurements",
                    serverId=server["id"], sourceId=source["id"], **{"from": iso(start), "to": iso(NOW)})}
                points = []
                moment = start
                while moment <= end:
                    interval = 3
                    phase = 2 * math.pi * (moment.hour - 8) / 24
                    load = 52 + 23 * math.sin(phase) + 7 * math.sin(moment.day + index)
                    power = round(190 + index * 36 + load * 4.2 + (40 if region == "MSK" else 0), 2)
                    if moment not in existing:
                        points.append(dict(serverId=server["id"], sourceId=source["id"], measuredAt=iso(moment),
                            powerW=power, energyIntervalKwh=round(power * interval / 1000, 6),
                            cpuLoadPct=round(load, 2), memoryUsagePct=round(47 + index * 3 + load / 5, 2),
                            temperatureC=round(32 + load / 3, 2), qualityStatus="VALID"))
                    moment += timedelta(hours=interval)
                if points:
                    key = hashlib.sha256(json.dumps(points, sort_keys=True).encode()).hexdigest()
                    result = api("/measurements/bulk", {"measurements": points}, key=f"demo-{key}")
                    print(f"{host}: импортировано {result['savedCount']} измерений")
        if not any(job["status"] == "SUCCEEDED" for job in rows("/collector/jobs", sourceId=source["id"])):
            job = api(f"/sources/{source['id']}/sync", {"samplesPerServer": 3})
            if job["status"] != "SUCCEEDED":
                raise RuntimeError(f"Сбор телеметрии: {job['status']}")


def ecology():
    prefix = "/ecology"
    managed, created = ensure(prefix + "/sources", dict(name="DEMO — управляемое хранилище", type="OTHER",
        externalRef="demo://default", department="ИТ-эксплуатация"), ("name",))
    changed = created
    if not any(job["status"] == "SUCCEEDED" for job in rows(prefix + "/inventory/jobs", sourceId=managed["id"])):
        job = api(f"{prefix}/sources/{managed['id']}/inventory", {}, key="demo-inventory-v1")
        if job["status"] != "SUCCEEDED":
            raise RuntimeError(f"Инвентаризация: {job['status']}")
        changed = True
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
        source, created = ensure(prefix + "/sources", dict(name=name, type=kind, department=department), ("name",))
        changed |= created
        for filename, datatype, category, gigabytes, age, checksum, owner in catalog:
            body = dict(sourceId=source["id"], externalObjectId=f"demo/{filename}", name=filename,
                dataType=datatype, category=category, sizeBytes=gigabytes * 10**9,
                createdAtSource=at(age + 30), modifiedAtSource=at(age + 10), lastAccessedAt=at(age),
                checksumSha256=hashlib.sha256(checksum.encode()).hexdigest(),
                retentionUntil=at(age - 365), metadata={"environment": "demo"})
            if owner:
                body["ownerRef"] = owner
            _, created = ensure(prefix + "/data-objects", body, ("sourceId", "externalObjectId"),
                sourceId=source["id"], includeInactive="true")
            changed |= created
    quality, created = ensure(prefix + "/quality-profiles", dict(name="DEMO — полнота метаданных",
        requiredFields=["sizeBytes", "ownerRef", "lastAccessedAt", "checksumSha256"]), ("name",))
    changed |= created
    cost, created = ensure(prefix + "/storage-cost-profiles", dict(name="DEMO — стоимость хранения",
        storageType="OBJECT_STORAGE", costPerGbMonth=2.5, currency="RUB",
        sourceReference="Учебный коэффициент", validFrom="2020-01-01"), ("name",))
    changed |= created
    factor, created = ensure(prefix + "/energy-factors", dict(name="DEMO — энергозатраты хранения",
        energyKwhPerGbMonth=0.012, sourceReference="Учебный коэффициент", validFrom="2020-01-01"), ("name",))
    changed |= created
    current = api(prefix + "/metrics/current", missing_ok=True)
    if changed or not current:
        api(prefix + "/recalculate", dict(periodStart=at(30), periodEnd=iso(NOW),
            volumeBudgetBytes=2 * 10**12, staleDays=90, qualityProfileId=quality["id"],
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
