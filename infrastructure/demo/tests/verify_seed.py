#!/usr/bin/env python3
"""Read-only acceptance checks for the demo fixture through API Gateway."""

import argparse
from collections import Counter
from datetime import datetime, timedelta, timezone
import json
import math
import os
from pathlib import Path
import sys
import time
from urllib.error import HTTPError, URLError
from urllib.parse import urlencode
from urllib.request import Request, urlopen


REGIONS = ("MSK", "SPB", "KZN")
ECOLOGY_SOURCES = (
    "DEMO — управляемое хранилище", "DEMO — корпоративный архив", "DEMO — аналитическая БД",
)


def require(condition, message):
    if not condition:
        raise ValueError(message)


def timestamp(value):
    return datetime.fromisoformat(value.replace("Z", "+00:00")).astimezone(timezone.utc)


class Api:
    def __init__(self):
        self.base = os.environ.get("GATEWAY_URL", "http://127.0.0.1:5173").rstrip("/") + "/api/v1"
        self.token = None
        self.refresh_token = None
        self.refresh_at = 0
        self.remember(self.request("/auth/login", {
            "username": os.environ.get("DEMO_USERNAME", "admin"),
            "password": os.environ["DEMO_PASSWORD"],
        }))

    def request(self, path, body=None):
        headers = {"Content-Type": "application/json"}
        if self.token and not path.startswith("/auth/"):
            headers["Authorization"] = f"Bearer {self.token}"
        payload = None if body is None else json.dumps(body).encode()
        try:
            with urlopen(Request(self.base + path, payload, headers), timeout=90) as response:
                return json.load(response)
        except HTTPError as error:
            raise ValueError(f"{path}: HTTP {error.code}") from error

    def remember(self, response):
        self.token = response["accessToken"]
        self.refresh_token = response["refreshToken"]
        lifetime = response["expiresIn"]
        self.refresh_at = time.monotonic() + lifetime - min(30, lifetime / 2)

    def get(self, path, **filters):
        if time.monotonic() >= self.refresh_at:
            self.remember(self.request("/auth/refresh", {"refreshToken": self.refresh_token}))
        return self.request(path + ("?" + urlencode(filters) if filters else ""))

    def rows(self, path, **filters):
        result = []
        page = 0
        while True:
            response = self.get(path, **filters, page=page, size=100)
            result.extend(response.get("items", response.get("content", [])))
            if page + 1 >= response["totalPages"]:
                require(len(result) == response["totalElements"], f"{path}: inconsistent pagination count")
                return result
            page += 1


def indexed(rows, fields, label):
    result = {}
    for row in rows:
        key = tuple(row[field] for field in fields)
        require(key not in result, f"{label}: duplicate logical key {key}")
        result[key] = row
    require(len({row["id"] for row in rows}) == len(rows), f"{label}: duplicate UUID")
    return result


def record(snapshot, name, rows, fields=("id",)):
    entries = indexed(rows, fields, name)
    snapshot[name] = {json.dumps(key, ensure_ascii=False): row["id"] for key, row in entries.items()}
    return entries


def verify_monitoring(api, snapshot, now):
    centers = [row for row in api.rows("/data-centers") if row["code"].startswith("DEMO-")]
    center_map = record(snapshot, "centers", centers, ("code",))
    require(set(center_map) == {(f"DEMO-{region}",) for region in REGIONS}, "expected 3 DEMO data centers")
    require(len({row["pueTarget"] for row in centers}) == 3, "PUE values must differ")
    racks = [row for row in api.rows("/racks") if row["code"].startswith("DEMO-")]
    rack_map = record(snapshot, "racks", racks, ("code",))
    servers = [row for row in api.rows("/servers") if row["hostname"].startswith("demo-")]
    server_map = record(snapshot, "servers", servers, ("hostname",))
    require(len(rack_map) == 9 and len(server_map) == 36, "expected 9 racks and 36 servers")
    sources = [row for row in api.rows("/sources") if row["name"].startswith("DEMO ")]
    source_map = record(snapshot, "monitoring_sources", sources, ("dataCenterId", "name"))
    require(len(source_map) == 4, "expected 4 DEMO monitoring sources")
    all_jobs = []
    measurements = []
    for region in REGIONS:
        center = center_map[(f"DEMO-{region}",)]
        source = source_map[(center["id"], f"DEMO {region} — телеметрия")]
        require(source["type"] == "SIMULATOR" and source["status"] == "ACTIVE", f"{region}: simulator inactive")
        jobs = api.rows("/collector/jobs", sourceId=source["id"])
        require(len(jobs) == 1 and jobs[0]["status"] == "SUCCEEDED" and jobs[0]["recordsSaved"] > 0,
                f"{region}: expected one successful collection job")
        all_jobs.extend(jobs)
        for rack_number in range(1, 4):
            rack = rack_map[(f"DEMO-{region}-R{rack_number}",)]
            require(rack["dataCenterId"] == center["id"], f"{rack['code']}: incorrect data center")
            for server_number in range(1, 5):
                hostname = f"demo-{region.lower()}-r{rack_number}-s{server_number}"
                server = server_map[(hostname,)]
                require(server["rackId"] == rack["id"], f"{hostname}: incorrect rack")
                rows = api.rows("/measurements", serverId=server["id"], sourceId=source["id"])
                verify_measurements(rows, server, source, now)
                measurements.extend(rows)
    unavailable = source_map[(center_map[("DEMO-MSK",)]["id"], "DEMO MSK — недоступный CSV")]
    require(unavailable["type"] == "CSV" and unavailable["status"] == "UNAVAILABLE", "CSV must be UNAVAILABLE")
    jobs = api.rows("/collector/jobs", sourceId=unavailable["id"])
    require(len(jobs) == 1 and jobs[0]["status"] == "FAILED" and bool(jobs[0]["errorMessage"]), "expected one failed CSV job")
    all_jobs.extend(jobs)
    record(snapshot, "collector_jobs", all_jobs, ("sourceId", "status"))
    record(snapshot, "measurements", measurements, ("serverId", "sourceId", "measuredAt"))
    require(11_500 <= len(measurements), f"expected about 12,000 measurements, got {len(measurements)}")
    print(f"Monitoring: {len(centers)} centers, {len(racks)} racks, {len(servers)} servers, {len(measurements)} measurements, 3 SUCCEEDED / 1 FAILED")


def verify_measurements(rows, server, source, now):
    label = server["hostname"]
    require(len(rows) >= 320, f"{label}: too few measurements ({len(rows)})")
    times = [timestamp(row["measuredAt"]) for row in rows]
    require(len(set(times)) == len(times), f"{label}: duplicate measurement timestamp")
    require(sum(point >= now - timedelta(hours=24) for point in times) >= 20, f"{label}: missing daily series")
    require(sum(point >= now - timedelta(days=7) for point in times) >= 164, f"{label}: missing weekly series")
    require(min(times) <= now - timedelta(days=13), f"{label}: missing history")
    require(len({row["powerW"] for row in rows}) > 20, f"{label}: power lacks variety")
    for row, point in zip(rows, times):
        require(row["serverId"] == server["id"] and row["sourceId"] == source["id"], f"{label}: measurement association")
        require(point <= now, f"{label}: future measurement")
        require(row["qualityStatus"] == "VALID", f"{label}: unexpected quality")
        require(0 < row["powerW"] <= server["ratedPowerW"], f"{label}: power out of range")
        require(0 <= row["cpuLoadPct"] <= 100 and 0 <= row["memoryUsagePct"] <= 100, f"{label}: load out of range")
        require(-50 <= row["temperatureC"] <= 150, f"{label}: temperature out of range")
        # Clean seeding uses one-hour intervals; retained previous demo seed uses three-hour intervals.
        energy = row["energyIntervalKwh"]
        require(any(math.isclose(energy, row["powerW"] * hours / 1000, abs_tol=0.000002)
                    for hours in (1, 3)), f"{label}: energy inconsistent with power and interval")


def verify_ecology(api, snapshot):
    prefix = "/ecology"
    sources = [row for row in api.rows(prefix + "/sources") if row["name"] in ECOLOGY_SOURCES]
    source_map = record(snapshot, "ecology_sources", sources, ("name",))
    require(set(source_map) == {(name,) for name in ECOLOGY_SOURCES}, "expected 3 DEMO ecology sources")
    managed = source_map[(ECOLOGY_SOURCES[0],)]
    inventory = api.rows(prefix + "/inventory/jobs", sourceId=managed["id"])
    require(len(inventory) == 1 and inventory[0]["status"] == "SUCCEEDED", "expected one successful managed inventory")
    record(snapshot, "inventory_jobs", inventory)
    objects = []
    for source in sources:
        objects.extend(api.rows(prefix + "/data-objects", sourceId=source["id"], includeInactive="true"))
    object_map = record(snapshot, "catalog", objects, ("sourceId", "externalObjectId"))
    require(len(objects) >= 16, "catalog is incomplete")
    analytics_id = source_map[(ECOLOGY_SOURCES[2],)]["id"]
    versions = [object_map[(analytics_id, f"demo/analytics-report-v{version}.csv")] for version in (1, 2, 3)]
    require([row["versionNo"] for row in versions] == [1, 2, 3], "versionNo sequence must be 1..3")
    require(not versions[0].get("parentObjectId") and versions[1]["parentObjectId"] == versions[0]["id"]
            and versions[2]["parentObjectId"] == versions[1]["id"], "invalid version parent chain")
    checksums = Counter(row["checksumSha256"] for row in objects if row.get("checksumSha256"))
    require(any(count > 1 for count in checksums.values()), "no duplicated SHA-256")
    anomaly = object_map[(analytics_id, "demo/quality-anomaly.bin")]
    profiles = [row for row in api.rows(prefix + "/quality-profiles") if row["name"].startswith("DEMO —")]
    profile_map = record(snapshot, "quality_profiles", profiles, ("name",))
    require(len(profile_map) == 2, "expected two DEMO quality profiles")
    profile = profile_map[("DEMO — расширенные проверки качества",)]
    require(not anomaly.get("ownerRef") and "ownerRef" in profile["requiredFields"]
            and anomaly["dataType"] not in profile["allowedDataTypes"]
            and anomaly["sizeBytes"] > profile["maxSizeBytes"], "quality anomaly does not meet profile criteria")
    for path in ("storage-cost-profiles", "energy-factors"):
        values = [row for row in api.rows(prefix + "/" + path) if row["name"].startswith("DEMO —")]
        require(len(values) == 1, f"expected one DEMO {path}")
        record(snapshot, path, values, ("name",))

    current = api.get(prefix + "/metrics/current")
    index = api.get(prefix + "/index/current")
    require(index["snapshotId"] == current["id"] and index["analysisRunId"] == current["analysisRunId"], "metrics/index mismatch")
    require(isinstance(index["integralIndex"], (int, float)) and 0 <= index["integralIndex"] <= 100, "ecology index is not numeric/ranged")
    require(current["estimatedStorageCost"] > 0 and current["estimatedStorageEnergyKwh"] > 0, "storage estimates absent")
    run_id = current["analysisRunId"]
    version_results = api.rows(prefix + "/versions", runId=run_id)
    require(any(set(group["memberIds"]) == {row["id"] for row in versions}
                and group["currentObjectId"] == versions[-1]["id"] for group in version_results), "version group absent from actual analysis")
    duplicates = api.rows(prefix + "/duplicates", runId=run_id)
    require(any(len(group["memberIds"]) >= 2 for group in duplicates), "duplicate analysis empty")
    dark = api.rows(prefix + "/dark-data", runId=run_id)
    ages = [row["daysSinceAccess"] for row in dark]
    require(all(any(lower < age <= upper for age in ages) for lower, upper in ((90, 180), (180, 365), (365, math.inf))),
            "dark data lacks 90/180/365-day age groups")
    require(any(timestamp(row["lastAccessedAt"]) > datetime.now(timezone.utc) - timedelta(days=90)
                for row in objects if row.get("lastAccessedAt")), "fresh catalog objects absent")
    require(any(timestamp(row["retentionUntil"]) < datetime.now(timezone.utc)
                for row in objects if row.get("retentionUntil")), "expired objects absent")
    quality = api.rows(prefix + "/quality/results", runId=run_id)
    result = next((row for row in quality if row["objectId"] == anomaly["id"]), None)
    require(result and result["defectCount"] >= 3 and result["qualityScore"] < 100, "analysis did not catch three quality defects")
    recommendations = api.rows(prefix + "/recommendations", snapshotId=current["id"])
    require(recommendations, "recommendations absent")
    record(snapshot, "recommendations", recommendations)
    record(snapshot, "analysis_runs", api.rows(prefix + "/analysis/runs"))
    record(snapshot, "metric_history", api.rows(prefix + "/metrics/history"))
    record(snapshot, "index_history", api.rows(prefix + "/index/history"))
    snapshot["current"] = {"metrics": current["id"], "index": index["id"], "analysis": run_id}

    policies = [row for row in api.rows(prefix + "/retention-policies", sourceId=managed["id"]) if row["name"].startswith("DEMO —")]
    require(len(policies) == 1 and policies[0]["approvalRequired"] and policies[0]["active"], "retention approval policy missing")
    record(snapshot, "retention_policies", policies, ("sourceId", "name"))
    actions = api.rows(prefix + "/retention/actions", policyId=policies[0]["id"])
    require(actions and all(row["status"] == "PENDING_APPROVAL" for row in actions), "pending approval retention actions absent")
    record(snapshot, "retention_actions", actions)
    print(f"Ecology: {len(objects)} catalog objects, {len(duplicates)} duplicate groups, {len(dark)} dark objects, {len(quality)} quality results, index {index['integralIndex']}, {len(actions)} pending actions")


def compare_snapshot(before, after):
    require(set(before) == set(after), "snapshot sections changed")
    for name in before.keys() - {"measurements"}:
        require(before[name] == after[name], f"repeat changed IDs/count in {name}")
    old = before["measurements"]
    new = after["measurements"]
    require(all(new.get(key) == value for key, value in old.items()), "repeat removed or replaced measurement UUID")
    latest = {}
    for key in old:
        server, source, measured_at = json.loads(key)
        pair = server, source
        moment = timestamp(measured_at)
        latest[pair] = max(moment, latest.get(pair, moment))
    for key in new.keys() - old.keys():
        server, source, measured_at = json.loads(key)
        require(timestamp(measured_at) > latest[(server, source)], "repeat added a measurement in an already populated time window")
    print(f"Repeat: all original UUIDs/counters preserved, {len(new) - len(old)} new time points")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--snapshot-out", type=Path)
    parser.add_argument("--compare-snapshot", type=Path)
    args = parser.parse_args()
    snapshot = {}
    api = Api()
    users = [row for row in api.rows("/users") if row["username"] in ("operator", "steward", "storage", "auditor")]
    require(len(users) == 4, "expected four additional demo users")
    record(snapshot, "users", users, ("username",))
    verify_monitoring(api, snapshot, datetime.now(timezone.utc))
    verify_ecology(api, snapshot)
    if args.compare_snapshot:
        compare_snapshot(json.loads(args.compare_snapshot.read_text()), snapshot)
    if args.snapshot_out:
        args.snapshot_out.write_text(json.dumps(snapshot, ensure_ascii=False, sort_keys=True, indent=2) + "\n")
    print("Demo verification passed")


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, TypeError, OSError, URLError) as error:
        print(f"Demo verification failed: {error}", file=sys.stderr)
        sys.exit(1)
