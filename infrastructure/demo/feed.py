"""Почасовой набор seed.py дополняется свежими точками каждые 10 секунд."""

import argparse
import hashlib
import json
import os
import random
import sys
import time
from datetime import datetime, timezone
from urllib.error import HTTPError, URLError

INTERVAL = 10


def targets(client):
    centers = {c["id"] for c in client.rows("/data-centers")
               if c["status"] == "ACTIVE" and c["code"].startswith("DEMO-")}
    sources = {s["dataCenterId"]: s["id"] for s in client.rows("/sources")
               if s["dataCenterId"] in centers and s["name"].startswith("DEMO ")
               and s["type"] == "SIMULATOR" and s["status"] == "ACTIVE"}
    racks = {r["id"]: sources[r["dataCenterId"]] for r in client.rows("/racks")
             if r["dataCenterId"] in sources and r["status"] == "ACTIVE" and r["code"].startswith("DEMO-")}
    return sorted((s["id"], racks[s["rackId"]]) for s in client.rows("/servers")
                  if s["rackId"] in racks and s["status"] == "ACTIVE" and s["hostname"].startswith("demo-"))


def measurement(server, source, timestamp):
    rng = random.Random(f"{server}:{timestamp}")
    load = round(rng.uniform(20, 85), 2)
    power = round(220 + 4.2 * load, 2)
    return dict(serverId=server, sourceId=source, measuredAt=timestamp,
                powerW=power, energyIntervalKwh=round(power * INTERVAL / 3_600_000, 6),
                cpuLoadPct=load, memoryUsagePct=round(45 + load / 3, 2),
                temperatureC=round(32 + load / 3, 2), qualityStatus="VALID")


def upload(client, slot):
    servers = targets(client)
    if not servers:
        raise RuntimeError("Нет активных демосерверов с источником SIMULATOR")
    timestamp = client.iso(datetime.fromtimestamp(slot, timezone.utc))
    # Предыдущая точка точно на левой границе завершает смежный интервал.
    start = datetime.fromtimestamp(slot - INTERVAL, timezone.utc)
    occupied = {row["serverId"] for row in client.rows("/measurements", **{"from": client.iso(start)})
                if datetime.fromisoformat(row["measuredAt"].replace("Z", "+00:00")) > start}
    points = [measurement(server, source, timestamp) for server, source in servers if server not in occupied]
    for offset in range(0, len(points), 1000):
        batch = points[offset:offset + 1000]
        body = {"measurements": batch}
        key = hashlib.sha256(json.dumps(body, sort_keys=True).encode()).hexdigest()
        result = client.api("/measurements/bulk", body, key=f"feed-{key}")
        if result["savedCount"] != len(batch):
            raise RuntimeError(f"Сохранено {result['savedCount']} из {len(batch)} измерений")
    print(f"{timestamp} Добавлено измерений: {len(points)} из {len(servers)}", flush=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--once", action="store_true", help="выполнить один проход")
    args = parser.parse_args()
    if not os.environ.get("DEMO_PASSWORD"):
        parser.error("Задайте DEMO_PASSWORD")
    os.environ.setdefault("GATEWAY_URL", "http://127.0.0.1:5188")
    import seed

    seed.login()
    while True:
        now = int(time.time())
        slot = now - now % INTERVAL
        try:
            upload(seed, slot)
        except (RuntimeError, URLError, TimeoutError) as error:
            if args.once or isinstance(error.__cause__, HTTPError) and error.__cause__.code in (401, 403):
                raise
            print(f"Ошибка загрузки: {error}", file=sys.stderr)
        if args.once:
            return
        time.sleep(INTERVAL - time.time() % INTERVAL)


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
    except (RuntimeError, URLError, TimeoutError) as error:
        sys.exit(str(error))
