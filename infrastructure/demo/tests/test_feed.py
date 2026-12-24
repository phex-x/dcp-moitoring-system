"""Проверки генератора без доступа к стенду."""

import sys
import unittest
from pathlib import Path
from unittest.mock import Mock, call, patch

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
import feed


class FeedTest(unittest.TestCase):
    def setUp(self):
        self.client = Mock()
        self.client.iso.side_effect = lambda dt: dt.isoformat().replace("+00:00", "Z")
        self.data = {
            "/data-centers": [dict(id="dc", status="ACTIVE", code="DEMO-MSK")],
            "/sources": [dict(id="sim", dataCenterId="dc", name="DEMO MSK",
                              type="SIMULATOR", status="ACTIVE")],
            "/racks": [dict(id="rack", dataCenterId="dc", code="DEMO-R1", status="ACTIVE")],
            "/servers": [dict(id="srv", rackId="rack", hostname="demo-msk", status="ACTIVE")],
            "/measurements": [],
        }
        self.client.rows.side_effect = lambda path, **filters: self.data[path]
        self.client.api.return_value = {"savedCount": 1}

    def test_only_active_demo_simulators(self):
        source = self.data["/sources"][0]
        self.data["/sources"].extend([dict(source, id="csv", type="CSV"),
                                      dict(source, id="off", status="INACTIVE")])
        server = self.data["/servers"][0]
        self.data["/servers"].extend([dict(server, id="prod", hostname="production"),
                                      dict(server, id="off", status="INACTIVE")])
        self.assertEqual(feed.targets(self.client), [("srv", "sim")])

    def test_adjacent_interval_energy_and_replay(self):
        self.data["/measurements"] = [dict(serverId="srv", measuredAt="2026-01-01T00:00:00Z")]
        for _ in range(2):
            feed.upload(self.client, 1767225610)
        first, retry = self.client.api.call_args_list
        self.assertEqual(first, retry)
        self.assertTrue(first.kwargs["key"])
        self.assertEqual(first.args[0], "/measurements/bulk")
        point, = first.args[1]["measurements"]
        self.assertEqual(point["measuredAt"], "2026-01-01T00:00:10Z")
        self.assertAlmostEqual(point["energyIntervalKwh"], point["powerW"] * 10 / 3600000, places=6)
        self.data["/measurements"].append(point)
        feed.upload(self.client, 1767225610)
        self.assertEqual(self.client.api.call_count, 2)

    def test_partial_save_is_reported(self):
        self.client.api.return_value = {"savedCount": 0}
        with self.assertRaises(RuntimeError):
            feed.upload(self.client, 1767225610)

    @patch.dict("os.environ", DEMO_PASSWORD="test")
    def test_once_and_clock_alignment(self):
        with patch.dict(sys.modules, seed=self.client), patch.object(feed, "upload") as upload, \
                patch.object(feed.time, "sleep", side_effect=[None, KeyboardInterrupt]), \
                patch.object(feed.time, "time", side_effect=[17, 17.5, 20, 20.25, 32]), \
                patch.object(sys, "argv", ["feed.py"]) as argv:
            with self.assertRaises(KeyboardInterrupt):
                feed.main()
            self.assertEqual(upload.call_args_list, [call(self.client, 10), call(self.client, 20)])
            self.assertEqual(feed.time.sleep.call_args_list, [call(2.5), call(9.75)])
            argv.append("--once")
            feed.main()
            upload.assert_called_with(self.client, 30)
