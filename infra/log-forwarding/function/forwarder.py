"""Forwards CloudWatch Logs subscription batches to HyperDX as OTLP/HTTP JSON (decision 0044).

IP addresses are shortened before anything leaves AWS. Nothing from a log message is ever logged
here: this function's own output is not forwarded, but it must not repeat what it shortened.
"""

import base64
import gzip
import ipaddress
import json
import os
import re
import urllib.request

BATCH_SIZE = 500
TIMEOUT_SECONDS = 10

_IPV4 = re.compile(r"(?<![\w.])(?:\d{1,3}\.){3}\d{1,3}(?!\w|\.\d)")
_IPV6 = re.compile(r"(?<![\w:.])[0-9A-Fa-f]{0,4}(?::[0-9A-Fa-f]{0,4}){2,7}(?![\w:]|\.\d)")

_api_key = None


def _shorten(match):
    try:
        address = ipaddress.ip_address(match.group(0))
    except ValueError:
        return match.group(0)
    prefix = 24 if address.version == 4 else 48
    return str(ipaddress.ip_network(f"{address}/{prefix}", strict=False).network_address)


def shorten_addresses(text):
    """Zeroes the last octet of IPv4 addresses and all but the first 48 bits of IPv6 ones."""
    return _IPV6.sub(_shorten, _IPV4.sub(_shorten, text))


def _severity(message):
    try:
        parsed = json.loads(message)
    except ValueError:
        return None
    if not isinstance(parsed, dict):
        return None
    level = parsed.get("level") or parsed.get("log.level")
    return level.upper() if isinstance(level, str) else None


def _text(key, value):
    return {"key": key, "value": {"stringValue": value}}


def _record(event):
    message = shorten_addresses(event["message"].rstrip("\n"))
    record = {
        "timeUnixNano": str(event["timestamp"] * 1_000_000),
        "body": {"stringValue": message},
    }
    severity = _severity(message)
    if severity:
        record["severityText"] = severity
    return record


def payloads(batch, service_names):
    """Returns the OTLP request bodies of one decoded subscription batch."""
    if batch.get("messageType") != "DATA_MESSAGE":
        return []
    group = batch["logGroup"]
    resource = {
        "attributes": [
            _text("service.name", service_names[group]),
            _text("aws.log.group.name", group),
            _text("aws.log.stream.name", shorten_addresses(batch["logStream"])),
        ]
    }
    events = batch["logEvents"]
    return [
        {
            "resourceLogs": [
                {
                    "resource": resource,
                    "scopeLogs": [{"logRecords": [_record(e) for e in events[i : i + BATCH_SIZE]]}],
                }
            ]
        }
        for i in range(0, len(events), BATCH_SIZE)
    ]


def _key():
    global _api_key
    if _api_key is None:
        import boto3  # provided by the Lambda runtime

        _api_key = boto3.client("ssm", region_name=os.environ.get("API_KEY_REGION")).get_parameter(
            Name=os.environ["API_KEY_PARAMETER"], WithDecryption=True
        )["Parameter"]["Value"]
    return _api_key


def handler(event, _context):
    batch = json.loads(gzip.decompress(base64.b64decode(event["awslogs"]["data"])))
    for body in payloads(batch, json.loads(os.environ["SERVICE_NAMES"])):
        request = urllib.request.Request(
            os.environ["ENDPOINT"],
            data=gzip.compress(json.dumps(body).encode()),
            headers={
                "authorization": _key(),
                "content-type": "application/json",
                "content-encoding": "gzip",
            },
        )
        # A non-2xx answer raises, so Lambda retries the batch
        with urllib.request.urlopen(request, timeout=TIMEOUT_SECONDS):
            pass
