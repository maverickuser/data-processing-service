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


FAKE_PROBE_AWS = """#!/usr/bin/env bash
# head-object on the application state: absent when NO_STATE is set
if [ -n "$NO_STATE" ]; then echo 'An error occurred (404) when calling the HeadObject operation' >&2; exit 254; fi
echo '{}'
"""
FAKE_TERRAFORM = """#!/usr/bin/env bash
case "$*" in
  *"state list"*) cat "$STATE_LIST" ;;
  *" apply "*) echo "live=$TF_VAR_enable_live_triggers screener=$TF_VAR_enable_screener_triggers" >> "$APPLIES" ;;
  *"output -json"*) echo '{}' ;;
esac
"""


def deploy_step(name):
    """Returns the env lines and the run script of one step of deploy.yml, as written."""
    lines = (ROOT.parent / ".github" / "workflows" / "deploy.yml").read_text(encoding="utf-8").splitlines()
    start = lines.index(f"      - name: {name}")
    end = next((i for i in range(start + 1, len(lines)) if lines[i].startswith("      - ")), len(lines))
    step = lines[start + 1:end]
    if "        run: |" not in step:
        return step, ""
    body = step[step.index("        run: |") + 1:]
    return step, "\n".join(line[10:] for line in body) + "\n"


class DeployTriggerProbeTest(unittest.TestCase):
    """LLD section 23.6: the first apply keeps the screener's triggers only when they already exist."""

    FIRST_APPLY = "Apply application without exposing an unmigrated first release"

    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        root = Path(self.directory.name)
        for name, text in (("aws", FAKE_PROBE_AWS), ("terraform", FAKE_TERRAFORM)):
            (root / name).write_text(text, encoding="utf-8")
            (root / name).chmod(0o755)
        self.state = root / "state.txt"
        self.applies = root / "applies.txt"
        self.environment = os.environ.copy()
        self.environment.update(
            PATH=f"{root}:{os.environ['PATH']}",
            RUNNER_TEMP=str(root),
            STATE_BUCKET="state-bucket",
            AWS_REGION="ap-south-1",
            STATE_LIST=str(self.state),
            APPLIES=str(self.applies),
        )
        self.environment.pop("NO_STATE", None)
        self.environment.pop("TF_VAR_enable_screener_triggers", None)

    def first_apply(self, state):
        if state is None:
            self.environment["NO_STATE"] = "1"
        else:
            self.state.write_text("".join(line + "\n" for line in state), encoding="utf-8")
        _, script = deploy_step(self.FIRST_APPLY)
        result = subprocess.run(
            ["bash", "-c", script], env=self.environment, capture_output=True, text=True, check=False
        )
        self.assertEqual(result.returncode, 0, result.stderr)
        return self.applies.read_text(encoding="utf-8").strip()

    def test_first_release_starts_without_any_trigger(self):
        self.assertEqual(self.first_apply(None), "live=false screener=false")

    def test_the_release_that_adds_the_screener_keeps_live_triggers_and_waits_for_its_own(self):
        state = ['aws_apigatewayv2_route.read["GET /v1/securities"]', "aws_lambda_event_source_mapping.worker[0]"]
        self.assertEqual(self.first_apply(state), "live=true screener=false")

    def test_a_later_release_keeps_the_screener_routes(self):
        state = [
            'aws_apigatewayv2_route.read["GET /v1/securities"]',
            'aws_apigatewayv2_route.screener["GET /v1/screener/bonds"]',
        ]
        self.assertEqual(self.first_apply(state), "live=true screener=true")

    def test_a_state_without_routes_keeps_every_trigger_off(self):
        self.assertEqual(self.first_apply(["aws_cloudwatch_event_rule.screener_warm_up"]), "live=false screener=false")

    def test_the_final_apply_turns_every_trigger_on(self):
        step, _ = deploy_step("Activate API, queue, and schedules")
        self.assertIn("          TF_VAR_enable_live_triggers: 'true'", step)
        self.assertIn("          TF_VAR_enable_screener_triggers: 'true'", step)


FAKE_RECOMPUTE_AWS = """#!/usr/bin/env python3
import json
import os
from pathlib import Path
import sys

args = sys.argv[1:]
with open(os.environ["AWS_CALLS"], "a", encoding="utf-8") as calls:
    calls.write(" ".join(args) + " AWS_MAX_ATTEMPTS=" + os.environ.get("AWS_MAX_ATTEMPTS", "unset") + "\\n")
if args[:2] != ["lambda", "invoke"]:
    raise SystemExit("Unexpected AWS call: " + " ".join(args))
if os.environ.get("INVOKE_EXIT"):
    raise SystemExit(255)
answers = Path(os.environ["ANSWERS"])
queue = json.loads(answers.read_text(encoding="utf-8"))
answer = queue.pop(0)
answers.write_text(json.dumps(queue), encoding="utf-8")
Path(args[-1]).write_text(json.dumps(answer), encoding="utf-8")
if os.environ.get("FUNCTION_ERROR_AT") == str(int(os.environ.get("BATCH_BASE", "0")) + 1 + len(json.loads(os.environ["ANSWERS_ALL"])) - len(queue) - 1):
    print('{"StatusCode":200,"FunctionError":"Unhandled"}')
else:
    print('{"StatusCode":200}')
"""


def batch(done, next_isin, isins, summaries=10):
    return {"done": done, "nextIsin": next_isin, "isins": isins, "summaries": summaries, "outcomes": {"AVAILABLE": summaries}}


class RecomputeYieldsScriptTest(unittest.TestCase):
    """The owner's recompute loop (LLD section 24.8) against a scripted fake of the AWS CLI."""

    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        root = Path(self.directory.name)
        fake = root / "aws"
        fake.write_text(FAKE_RECOMPUTE_AWS, encoding="utf-8")
        fake.chmod(0o755)
        self.calls = root / "calls"
        self.answers = root / "answers.json"
        self.environment = os.environ.copy()
        self.environment.update(
            PATH=f"{root}:{os.environ['PATH']}",
            AWS_CALLS=str(self.calls),
            ANSWERS=str(self.answers),
        )

    def run_script(self, answers, *args):
        self.answers.write_text(json.dumps(answers), encoding="utf-8")
        self.environment["ANSWERS_ALL"] = json.dumps(answers)
        return subprocess.run(
            ["bash", str(ROOT / "recompute_yields.sh"), "processor-yield-recompute", *args],
            env=self.environment,
            capture_output=True,
            text=True,
            check=False,
        )

    def invocations(self):
        return self.calls.read_text(encoding="utf-8").splitlines() if self.calls.exists() else []

    def test_loops_with_next_isin_until_done_and_never_retries(self):
        result = self.run_script(
            [batch(False, "INE000000011", 500), batch(False, "INE000000029", 500), batch(True, "INE000000037", 40)]
        )
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        calls = self.invocations()
        self.assertEqual(len(calls), 3)
        self.assertIn('"afterIsin":null', calls[0])
        self.assertIn('"afterIsin":"INE000000011"', calls[1])
        self.assertIn('"afterIsin":"INE000000029"', calls[2])
        for call in calls:
            self.assertIn("--function-name processor-yield-recompute", call)
            self.assertIn("--qualifier live", call)
            self.assertIn("--invocation-type RequestResponse", call)
            self.assertIn("--cli-read-timeout 960", call)
            self.assertIn("AWS_MAX_ATTEMPTS=1", call)
        self.assertIn("Batch 1: done=false isins=500", result.stdout)
        self.assertIn("Recompute finished.", result.stdout)

    def test_resumes_from_the_given_isin(self):
        result = self.run_script([batch(True, "INE000000037", 3)], "INE000000011")
        self.assertEqual(result.returncode, 0, result.stdout)
        self.assertIn('"afterIsin":"INE000000011"', self.invocations()[0])

    def test_refuses_a_malformed_start_before_any_call(self):
        result = self.run_script([batch(True, None, 0)], "not-an-isin")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("after_isin must be 12 letters and digits", result.stdout)
        self.assertEqual(self.invocations(), [])

    def test_a_blocked_batch_stops_the_script_and_points_at_the_log(self):
        result = self.run_script([batch(False, "INE000000011", 500), batch(False, "INE000000011", 0, 0), batch(True, None, 1)])
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(len(self.invocations()), 2)
        self.assertIn("Yield recompute lock timeout", result.stdout)
        self.assertIn("after_isin='INE000000011'", result.stdout)

    def test_a_blocked_first_batch_names_the_start_from_the_beginning(self):
        result = self.run_script([batch(False, None, 0, 0)])
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(len(self.invocations()), 1)
        self.assertIn("after_isin=''", result.stdout)

    def test_a_failed_invocation_stops_with_the_last_next_isin(self):
        result = self.run_script([batch(False, "INE000000011", 500), batch(True, None, 1)])
        self.assertEqual(result.returncode, 0)
        self.calls.write_text("", encoding="utf-8")
        self.environment["INVOKE_EXIT"] = "1"
        result = self.run_script([batch(False, "INE000000011", 500)], "INE000000011")
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(len(self.invocations()), 1)
        self.assertIn("after_isin='INE000000011'", result.stdout)

    def test_a_function_error_stops_the_script(self):
        self.environment["FUNCTION_ERROR_AT"] = "2"
        result = self.run_script([batch(False, "INE000000011", 500), batch(False, "INE000000029", 500), batch(True, None, 1)])
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(len(self.invocations()), 2)
        self.assertIn("Yield recompute failed", result.stdout)
        self.assertIn("after_isin='INE000000011'", result.stdout)

    def test_an_answer_of_the_wrong_shape_stops_the_script(self):
        for answer in ({"done": "yes"}, {"done": False, "nextIsin": "short", "isins": 1, "summaries": 1, "outcomes": {}}):
            with self.subTest(answer=answer):
                self.calls.write_text("", encoding="utf-8")
                result = self.run_script([answer, batch(True, None, 1)])
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(len(self.invocations()), 1)
                self.assertIn("unexpected shape", result.stdout)

    def test_not_done_without_a_next_isin_stops_the_script(self):
        result = self.run_script([batch(False, None, 5), batch(True, None, 1)])
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(len(self.invocations()), 1)
        self.assertIn("names no nextIsin", result.stdout)

    def test_the_loop_is_bounded(self):
        self.environment["MAX_BATCHES"] = "2"
        result = self.run_script([batch(False, "INE000000011", 5), batch(False, "INE000000029", 5), batch(True, None, 1)])
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(len(self.invocations()), 2)
        self.assertIn("without finishing", result.stdout)


FAKE_SLEEP = """#!/usr/bin/env bash
echo "$*" >> "$SLEEP_CALLS"
"""


def reprocess_answer(done, next_group, stop_reason=None, admitted=1):
    return {"done": done, "nextGroup": next_group, "stopReason": stop_reason, "admitted": admitted,
            "alreadyAdmitted": 0, "previouslyFailed": 0, "skipped": 0, "unsent": 0, "delivered": 0}


def refetch_answer(done, next_isin, isins):
    return {"done": done, "nextIsin": next_isin, "isins": isins}


class ReprocessSourcesScriptTest(unittest.TestCase):
    """U-ADM-09: the owner's reprocess loop (LLD section 25.5) against a scripted fake AWS CLI."""

    def setUp(self):
        self.directory = tempfile.TemporaryDirectory()
        self.addCleanup(self.directory.cleanup)
        root = Path(self.directory.name)
        fake = root / "aws"
        fake.write_text(FAKE_RECOMPUTE_AWS, encoding="utf-8")
        fake.chmod(0o755)
        sleep = root / "fake-sleep"
        sleep.write_text(FAKE_SLEEP, encoding="utf-8")
        sleep.chmod(0o755)
        self.calls = root / "calls"
        self.sleeps = root / "sleeps"
        self.answers = root / "answers.json"
        self.refetch = root / "refetch-isins.txt"
        self.environment = os.environ.copy()
        self.environment.update(
            PATH=f"{root}:{os.environ['PATH']}", AWS_CALLS=str(self.calls), ANSWERS=str(self.answers),
            SLEEP=str(sleep), SLEEP_CALLS=str(self.sleeps), REFETCH_FILE=str(self.refetch),
        )

    def run_script(self, answers, *args):
        self.answers.write_text(json.dumps(answers), encoding="utf-8")
        self.environment["ANSWERS_ALL"] = json.dumps(answers)
        return subprocess.run(
            ["bash", str(ROOT / "reprocess_sources.sh"), "processor-source-reprocess", *args],
            env=self.environment, capture_output=True, text=True, check=False,
        )

    def reprocess(self, answers, after=""):
        return self.run_script(answers, "reprocess", "BSE", "run-1", after)

    def invocations(self):
        return self.calls.read_text(encoding="utf-8").splitlines() if self.calls.exists() else []

    def waits(self):
        return self.sleeps.read_text(encoding="utf-8").splitlines() if self.sleeps.exists() else []

    def test_loops_with_next_group_until_done_and_never_retries(self):
        result = self.reprocess([
            reprocess_answer(False, "trade-date:2026-10-01", "TIME_BUDGET"),
            reprocess_answer(False, "trade-date:2026-10-02", "CATCH_UP_LIMIT"),
            reprocess_answer(True, None),
        ])
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        calls = self.invocations()
        self.assertEqual(len(calls), 3)
        self.assertIn('"afterGroup":null', calls[0])
        self.assertIn('"afterGroup":"trade-date:2026-10-01"', calls[1])
        self.assertIn('"afterGroup":"trade-date:2026-10-02"', calls[2])
        for call in calls:
            self.assertIn("--function-name processor-source-reprocess", call)
            self.assertIn("--qualifier live", call)
            self.assertIn("--invocation-type RequestResponse", call)
            self.assertIn("--cli-read-timeout 360", call)
            self.assertIn("AWS_MAX_ATTEMPTS=1", call)
            self.assertIn('"dataset":"BSE","label":"run-1"', call)
        self.assertEqual(self.waits(), [])
        self.assertIn("stopReason=TIME_BUDGET admitted=1", result.stdout)
        self.assertIn("Reprocess finished.", result.stdout)

    def test_resumes_after_the_given_group(self):
        result = self.reprocess([reprocess_answer(True, None)], "trade-date:2026-10-05")
        self.assertEqual(result.returncode, 0, result.stdout)
        self.assertIn('"afterGroup":"trade-date:2026-10-05"', self.invocations()[0])

    def test_refuses_malformed_input_before_any_call(self):
        for args in (["reprocess", "NSE", "run-1", ""], ["reprocess", "BSE", "Run_1", ""],
                     ["reprocess", "BSE", "run-1", "isin:INE000000A01"], ["reprocess", "NSDL", "run-1", "trade-date:2026-10-01"],
                     ["other"]):
            with self.subTest(args=args):
                result = self.run_script([reprocess_answer(True, None)], *args)
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(self.invocations(), [])

    def test_temporary_failure_waits_thirty_seconds_and_continues(self):
        result = self.reprocess([
            reprocess_answer(False, None, "LOCK_TIMEOUT", 0),
            reprocess_answer(False, "trade-date:2026-10-01", "DATABASE_ERROR"),
            reprocess_answer(True, None),
        ])
        self.assertEqual(result.returncode, 0, result.stdout)
        self.assertEqual(self.waits(), ["30", "30"])
        self.assertEqual(len(self.invocations()), 3)

    def test_three_temporary_failures_in_a_row_without_a_committed_group_fail(self):
        stuck = reprocess_answer(False, "trade-date:2026-10-01", "LOCK_TIMEOUT", 0)
        result = self.reprocess([
            reprocess_answer(False, "trade-date:2026-10-01", "DATABASE_ERROR"),
            stuck, stuck, reprocess_answer(True, None),
        ])
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(len(self.invocations()), 3)
        self.assertEqual(self.waits(), ["30", "30"])
        self.assertIn("Three temporary failures", result.stdout)
        self.assertIn("after_group='trade-date:2026-10-01'", result.stdout)

    def test_a_committed_group_resets_the_temporary_count(self):
        result = self.reprocess([
            reprocess_answer(False, None, "LOCK_TIMEOUT", 0),
            reprocess_answer(False, None, "LOCK_TIMEOUT", 0),
            reprocess_answer(False, "trade-date:2026-10-01", "LOCK_TIMEOUT"),
            reprocess_answer(False, "trade-date:2026-10-01", "LOCK_TIMEOUT", 0),
            reprocess_answer(True, None),
        ])
        self.assertEqual(result.returncode, 0, result.stdout)
        self.assertEqual(len(self.invocations()), 5)

    def test_send_failed_stops_with_the_last_next_group_and_the_runbook(self):
        result = self.reprocess([
            reprocess_answer(False, "trade-date:2026-10-01", "TIME_BUDGET"),
            reprocess_answer(False, "trade-date:2026-10-03", "SEND_FAILED"),
            reprocess_answer(True, None),
        ])
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(len(self.invocations()), 2)
        self.assertIn("SEND_FAILED", result.stdout)
        self.assertIn("after_group='trade-date:2026-10-03'", result.stdout)
        self.assertIn("22:00 IST sweep", result.stdout)
        self.assertIn("runbook step 6", result.stdout)

    def test_a_failed_invocation_stops_with_the_last_next_group(self):
        self.environment["INVOKE_EXIT"] = "1"
        result = self.reprocess([reprocess_answer(True, None)], "trade-date:2026-10-02")
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(len(self.invocations()), 1)
        self.assertIn("after_group='trade-date:2026-10-02'", result.stdout)

    def test_a_function_error_stops_the_script(self):
        self.environment["FUNCTION_ERROR_AT"] = "2"
        result = self.reprocess([
            reprocess_answer(False, "trade-date:2026-10-01", "TIME_BUDGET"),
            reprocess_answer(True, None), reprocess_answer(True, None),
        ])
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(len(self.invocations()), 2)
        self.assertIn("Reprocess batch failed", result.stdout)
        self.assertIn("after_group='trade-date:2026-10-01'", result.stdout)

    def test_an_answer_of_the_wrong_shape_stops_the_script(self):
        for answer in ({"done": "yes"}, reprocess_answer(True, None, "TIME_BUDGET"),
                       reprocess_answer(False, "trade-date:2026-10-01", None),
                       reprocess_answer(False, "x", "OTHER")):
            with self.subTest(answer=answer):
                self.calls.write_text("", encoding="utf-8")
                result = self.reprocess([answer, reprocess_answer(True, None)])
                self.assertNotEqual(result.returncode, 0)
                self.assertEqual(len(self.invocations()), 1)
                self.assertIn("unexpected shape", result.stdout)

    def test_the_loop_is_bounded(self):
        self.environment["MAX_INVOCATIONS"] = "2"
        result = self.reprocess([reprocess_answer(False, "trade-date:2026-10-01", "TIME_BUDGET")] * 3)
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(len(self.invocations()), 2)

    def test_list_refetch_writes_every_isin_to_the_artifact_file(self):
        result = self.run_script([
            refetch_answer(False, "INE000000A02", ["INE000000A01", "INE000000A02"]),
            refetch_answer(True, None, ["INE000000A03"]),
        ], "list-refetch")
        self.assertEqual(result.returncode, 0, result.stdout + result.stderr)
        calls = self.invocations()
        self.assertIn('"afterIsin":null', calls[0])
        self.assertIn('"afterIsin":"INE000000A02"', calls[1])
        for call in calls:
            self.assertIn("--cli-read-timeout 360", call)
            self.assertIn("AWS_MAX_ATTEMPTS=1", call)
        self.assertEqual(self.refetch.read_text(encoding="utf-8").splitlines(), ["INE000000A01", "INE000000A02", "INE000000A03"])

    def test_list_refetch_stops_on_a_failure_or_a_wrong_shape(self):
        result = self.run_script([refetch_answer(False, None, [])], "list-refetch")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("unexpected shape", result.stdout)
        self.calls.write_text("", encoding="utf-8")
        self.environment["INVOKE_EXIT"] = "1"
        result = self.run_script([refetch_answer(True, None, [])], "list-refetch")
        self.assertNotEqual(result.returncode, 0)
        self.assertEqual(len(self.invocations()), 1)


if __name__ == "__main__":
    unittest.main()
