"""Check the release's refusal paths without AWS credentials or network access."""

import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest


ROOT = Path(__file__).resolve().parent
FAKE_AWS = """#!/usr/bin/env python3
import json
import os
from pathlib import Path
import sys

args = sys.argv[1:]
with open(os.environ["AWS_CALLS"], "a", encoding="utf-8") as calls:
    calls.write(" ".join(args) + " AWS_MAX_ATTEMPTS=" + os.environ.get("AWS_MAX_ATTEMPTS", "unset") + "\\n")
if args[:2] == ["s3api", "get-object"]:
    state = {
        "outputs": {
            "vpc_id": {"value": "vpc-test"},
            "interface_endpoint_ids": {"value": {} if os.environ.get("NO_ENDPOINT") else {"secretsmanager": "vpce-secret"}},
            "nat_gateway_ids_by_az": {"value": {"az-a": "nat-test"} if os.environ.get("NAT_ENABLED") else {}},
        }
    }
    Path(args[-1]).write_text(json.dumps(state), encoding="utf-8")
    print("{}")
elif args[:2] == ["ec2", "describe-vpc-endpoints"]:
    print(json.dumps({"VpcEndpoints": [{
        "VpcEndpointId": "vpce-secret", "VpcId": "vpc-test",
        "VpcEndpointType": "Interface",
        "ServiceName": "com.amazonaws.ap-south-1.secretsmanager",
        "PrivateDnsEnabled": not bool(os.environ.get("NO_PRIVATE_DNS")),
        "State": os.environ.get("ENDPOINT_STATE", "available"),
    }]}))
elif args[:3] == ["lambda", "wait", "published-version-active"]:
    if os.environ.get("WAIT_FAIL_FOR") == args[args.index("--function-name") + 1]:
        raise SystemExit(255)
elif args[:2] == ["lambda", "invoke"]:
    if os.environ.get("INVOKE_EXIT"):
        raise SystemExit(255)
    repair = json.loads(args[args.index("--payload") + 1]) == {"repair": True}
    if repair:
        payload = os.environ.get("REPAIR_PAYLOAD", "repaired droppedIndexes=none removedMigrations=none")
    else:
        payload = os.environ.get("MIGRATION_PAYLOAD", "applied migrations=1 schemaVersion=6")
    Path(args[-1]).write_text(json.dumps(payload), encoding="utf-8")
    if os.environ.get("REPAIR_FAIL" if repair else "MIGRATION_FAIL") == "1":
        print('{"StatusCode":200,"FunctionError":"Unhandled"}')
    else:
        print('{"StatusCode":200}')
elif args[:2] == ["lambda", "get-alias"]:
    function = args[args.index("--function-name") + 1]
    aliases = Path(os.environ["AWS_ALIASES"])
    moved = json.loads(aliases.read_text(encoding="utf-8")) if aliases.exists() else {}
    alias = {"FunctionVersion": moved.get(function, "1"), "RevisionId": "revision-one"}
    if os.environ.get("WEIGHTED"):
        alias["RoutingConfig"] = {"AdditionalVersionWeights": {"2": 0.1}}
    print(json.dumps(alias))
elif args[:2] == ["lambda", "update-alias"]:
    function = args[args.index("--function-name") + 1]
    if os.environ.get("UPDATE_FAIL_FOR") == function:
        raise SystemExit(254)
    aliases = Path(os.environ["AWS_ALIASES"])
    moved = json.loads(aliases.read_text(encoding="utf-8")) if aliases.exists() else {}
    moved[function] = args[args.index("--function-version") + 1]
    aliases.write_text(json.dumps(moved), encoding="utf-8")
    print("{}")
else:
    raise SystemExit("Unexpected AWS call: " + " ".join(args))
"""


class ReleaseScriptsTest(unittest.TestCase):
    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        root = Path(self.directory.name)
        fake = root / "aws"
        fake.write_text(FAKE_AWS, encoding="utf-8")
        fake.chmod(0o755)
        self.calls = root / "calls"
        self.environment = os.environ.copy()
        self.environment.update(
            PATH=f"{root}:{os.environ['PATH']}",
            AWS_CALLS=str(self.calls),
            AWS_ALIASES=str(root / "aliases.json"),
            AWS_REGION="ap-south-1",
        )

    def run_script(self, name, *args):
        return subprocess.run(
            ["bash", str(ROOT / name), *map(str, args)],
            env=self.environment,
            capture_output=True,
            text=True,
            check=False,
        )

    def test_network_requires_available_endpoint(self):
        self.assertEqual(self.run_script("check_network_endpoint.sh").returncode, 0)
        self.environment["ENDPOINT_STATE"] = "pending"
        self.assertNotEqual(self.run_script("check_network_endpoint.sh").returncode, 0)
        self.environment.pop("ENDPOINT_STATE")
        for refusal in ("NO_ENDPOINT", "NO_PRIVATE_DNS"):
            with self.subTest(refusal=refusal):
                self.environment[refusal] = "1"
                self.assertNotEqual(self.run_script("check_network_endpoint.sh").returncode, 0)
                self.environment.pop(refusal)

    def test_network_with_nat_only_warns(self):
        self.environment["NAT_ENABLED"] = "1"
        result = self.run_script("check_network_endpoint.sh")
        self.assertEqual(result.returncode, 0)
        self.assertIn("::warning::", result.stdout)

    def write_outputs(self, versions):
        outputs = Path(self.directory.name) / "outputs.json"
        outputs.write_text(
            json.dumps(
                {
                    "alias_name": {"value": "live"},
                    "function_names": {"value": {name: f"processor-{name}" for name in versions}},
                    "published_versions": {"value": versions},
                }
            ),
            encoding="utf-8",
        )
        return outputs

    def test_failed_migration_never_moves_an_alias(self):
        outputs = self.write_outputs({"migration": "2", "worker": "3"})
        self.environment["MIGRATION_FAIL"] = "1"
        self.assertNotEqual(self.run_script("migrate_and_promote.sh", outputs).returncode, 0)
        self.assertNotIn("update-alias", self.calls.read_text(encoding="utf-8"))
        self.environment.pop("MIGRATION_FAIL")
        self.assertEqual(self.run_script("migrate_and_promote.sh", outputs).returncode, 0)
        self.assertEqual(self.calls.read_text(encoding="utf-8").count("update-alias"), 2)

    def test_migration_refusals_never_move_an_alias(self):
        outputs = self.write_outputs({"migration": "2", "worker": "3"})
        for name, value in (("INVOKE_EXIT", "1"), ("MIGRATION_PAYLOAD", "something else")):
            with self.subTest(refusal=name):
                self.environment[name] = value
                self.assertNotEqual(self.run_script("migrate_and_promote.sh", outputs).returncode, 0)
                self.assertNotIn("update-alias", self.calls.read_text(encoding="utf-8"))
                self.environment.pop(name)

    def test_weighted_alias_is_refused(self):
        outputs = self.write_outputs({"migration": "2", "worker": "3"})
        self.environment["WEIGHTED"] = "1"
        self.assertNotEqual(self.run_script("migrate_and_promote.sh", outputs).returncode, 0)
        self.assertNotIn("update-alias", self.calls.read_text(encoding="utf-8"))

    def test_failed_promotion_stops_and_a_rerun_completes_it(self):
        outputs = self.write_outputs({"migration": "2", "read": "4", "worker": "3"})
        self.environment["UPDATE_FAIL_FOR"] = "processor-read"
        self.assertNotEqual(self.run_script("migrate_and_promote.sh", outputs).returncode, 0)
        self.assertNotIn("processor-worker --name live --function-version", self.calls.read_text(encoding="utf-8"))
        self.environment.pop("UPDATE_FAIL_FOR")
        self.calls.write_text("", encoding="utf-8")
        result = self.run_script("migrate_and_promote.sh", outputs)
        self.assertEqual(result.returncode, 0)
        self.assertIn("migration already points to version 2.", result.stdout)
        self.assertEqual(self.calls.read_text(encoding="utf-8").count("update-alias"), 2)

    def test_every_version_is_active_before_the_migration_runs(self):
        outputs = self.write_outputs({"migration": "2", "worker": "3"})
        self.assertEqual(self.run_script("migrate_and_promote.sh", outputs).returncode, 0)
        calls = self.calls.read_text(encoding="utf-8").splitlines()
        invoke = next(i for i, line in enumerate(calls) if line.startswith("lambda invoke"))
        waits = [line for line in calls[:invoke] if line.startswith("lambda wait published-version-active")]
        self.assertEqual(len(waits), 2)
        self.assertIn("--function-name processor-migration --qualifier 2", waits[0])
        self.assertIn("--function-name processor-worker --qualifier 3", waits[1])

    def test_a_version_that_never_activates_stops_the_release(self):
        outputs = self.write_outputs({"migration": "2", "worker": "3"})
        self.environment["WAIT_FAIL_FOR"] = "processor-worker"
        self.assertNotEqual(self.run_script("migrate_and_promote.sh", outputs).returncode, 0)
        calls = self.calls.read_text(encoding="utf-8")
        self.assertNotIn("lambda invoke", calls)
        self.assertNotIn("update-alias", calls)

    def test_migration_waits_past_the_function_timeout_without_retrying(self):
        outputs = self.write_outputs({"migration": "2"})
        self.assertEqual(self.run_script("migrate_and_promote.sh", outputs).returncode, 0)
        invoke = next(
            line
            for line in self.calls.read_text(encoding="utf-8").splitlines()
            if line.startswith("lambda invoke")
        )
        self.assertIn("--cli-read-timeout 360", invoke)
        self.assertIn("AWS_MAX_ATTEMPTS=1", invoke)

    def invocations(self):
        return [
            line
            for line in self.calls.read_text(encoding="utf-8").splitlines()
            if line.startswith("lambda invoke")
        ]

    def test_without_the_repair_input_only_migrates(self):
        outputs = self.write_outputs({"migration": "2", "worker": "3"})
        self.assertEqual(self.run_script("migrate_and_promote.sh", outputs).returncode, 0)
        invocations = self.invocations()
        self.assertEqual(len(invocations), 1)
        self.assertIn("--payload {}", invocations[0])
        self.assertNotIn("repair", invocations[0])

    def test_repair_runs_before_the_normal_migration(self):
        outputs = self.write_outputs({"migration": "2", "worker": "3"})
        self.environment["REPAIR_SCREENER_INDEXES"] = "true"
        self.environment["REPAIR_PAYLOAD"] = (
            "repaired droppedIndexes=securities_data.security_daily_market_summaries_bse_by_isin"
            " removedMigrations=12"
        )
        result = self.run_script("migrate_and_promote.sh", outputs)
        self.assertEqual(result.returncode, 0)
        invocations = self.invocations()
        self.assertEqual(len(invocations), 2)
        self.assertIn('--payload {"repair": true}', invocations[0])
        self.assertIn("--payload {}", invocations[1])
        for invocation in invocations:
            self.assertIn("--qualifier 2", invocation)
            self.assertIn("--cli-read-timeout 360", invocation)
            self.assertIn("AWS_MAX_ATTEMPTS=1", invocation)
        self.assertIn("removedMigrations=12", result.stdout)
        self.assertEqual(self.calls.read_text(encoding="utf-8").count("update-alias"), 2)

    def test_failed_repair_never_migrates_or_moves_an_alias(self):
        outputs = self.write_outputs({"migration": "2", "worker": "3"})
        self.environment["REPAIR_SCREENER_INDEXES"] = "true"
        for name, value in (("REPAIR_FAIL", "1"), ("REPAIR_PAYLOAD", "applied migrations=0 schemaVersion=14")):
            with self.subTest(refusal=name):
                self.environment[name] = value
                self.calls.write_text("", encoding="utf-8")
                self.assertNotEqual(self.run_script("migrate_and_promote.sh", outputs).returncode, 0)
                self.assertEqual(len(self.invocations()), 1)
                self.assertNotIn("update-alias", self.calls.read_text(encoding="utf-8"))
                self.environment.pop(name)

    def test_repair_input_must_be_true_or_false(self):
        outputs = self.write_outputs({"migration": "2"})
        self.environment["REPAIR_SCREENER_INDEXES"] = "yes"
        result = self.run_script("migrate_and_promote.sh", outputs)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("must be true or false", result.stdout)
        self.assertFalse(self.calls.exists())


if __name__ == "__main__":
    unittest.main()
