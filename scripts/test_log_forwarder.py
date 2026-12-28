import base64
import gzip
import json
import os
import pathlib
import sys
import unittest
from unittest import mock

sys.dont_write_bytecode = True
sys.path.insert(0, str(pathlib.Path(__file__).parent.parent / "infra/log-forwarding/function"))
import forwarder  # noqa: E402

GROUP = "/aws/lambda/example"


def batch(*messages, kind="DATA_MESSAGE"):
    return {
        "messageType": kind,
        "logGroup": GROUP,
        "logStream": "stream",
        "logEvents": [{"timestamp": 1_000, "message": m} for m in messages],
    }


class ShortenAddressesTest(unittest.TestCase):
    def test_addresses_are_shortened(self):
        for given, expected in {
            "ip=203.0.113.77 ok": "ip=203.0.113.0 ok",
            "10.0.1.5(5432):user": "10.0.1.0(5432):user",
            "client 203.0.113.77.": "client 203.0.113.0.",
            "from 2001:db8:abcd:12:34:56:78:9a end": "from 2001:db8:abcd:: end",
            "::ffff:203.0.113.77": "::ffff:203.0.113.0",
        }.items():
            self.assertEqual(expected, forwarder.shorten_addresses(given), given)

    def test_other_text_is_untouched(self):
        for text in ["at 12:34:56.789", "List::add", "version 1.2.3", "999.1.1.1", "isin=INE001A07ABC"]:
            self.assertEqual(text, forwarder.shorten_addresses(text))


class PayloadsTest(unittest.TestCase):
    def test_record_carries_service_name_time_and_severity(self):
        [body] = forwarder.payloads(batch('{"level":"warn","ip":"203.0.113.77"}\n'), {GROUP: "app"})
        [resource] = body["resourceLogs"]
        self.assertIn(
            {"key": "service.name", "value": {"stringValue": "app"}},
            resource["resource"]["attributes"],
        )
        [record] = resource["scopeLogs"][0]["logRecords"]
        self.assertEqual("1000000000", record["timeUnixNano"])
        self.assertEqual("WARN", record["severityText"])
        self.assertEqual('{"level":"warn","ip":"203.0.113.0"}', record["body"]["stringValue"])

    def test_large_batches_are_split(self):
        bodies = forwarder.payloads(batch(*["x"] * (forwarder.BATCH_SIZE + 1)), {GROUP: "app"})
        self.assertEqual(2, len(bodies))

    def test_control_messages_send_nothing(self):
        self.assertEqual([], forwarder.payloads(batch("x", kind="CONTROL_MESSAGE"), {}))


class HandlerTest(unittest.TestCase):
    def test_posts_gzipped_json_with_the_key(self):
        data = base64.b64encode(gzip.compress(json.dumps(batch("hello")).encode())).decode()
        environment = {
            "SERVICE_NAMES": json.dumps({GROUP: "app"}),
            "ENDPOINT": "https://example.test/v1/logs",
        }
        with mock.patch.dict(os.environ, environment), mock.patch.object(
            forwarder, "_api_key", "key"
        ), mock.patch("urllib.request.urlopen") as urlopen:
            forwarder.handler({"awslogs": {"data": data}}, None)
        request = urlopen.call_args.args[0]
        self.assertEqual("key", request.get_header("Authorization"))
        self.assertIn(b"hello", gzip.decompress(request.data))


if __name__ == "__main__":
    unittest.main()
