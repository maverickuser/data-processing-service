#!/usr/bin/env python3
"""Tests for check_contracts.rb: run it against small repository trees."""

import json
import os
import shutil
import subprocess
import tempfile
import unittest

SCRIPT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "check_contracts.rb")
REPOSITORY = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))


class CheckContractsTest(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp()
        for directory in ("contracts", os.path.join("docs", "specs")):
            shutil.copytree(os.path.join(REPOSITORY, directory), os.path.join(self.root, directory))

    def tearDown(self):
        shutil.rmtree(self.root)

    def run_check(self):
        return subprocess.run(["ruby", SCRIPT, self.root], capture_output=True, text=True)

    def path(self, *parts):
        return os.path.join(self.root, *parts)

    def test_committed_contracts_pass(self):
        self.assertEqual(self.run_check().returncode, 0)

    def test_missing_contract_fails(self):
        os.remove(self.path("contracts", "nsdl-security-mapping-v4.yaml"))
        self.assertEqual(self.run_check().returncode, 1)

    def test_unexpected_contract_fails(self):
        with open(self.path("contracts", "extra-v1.yaml"), "w", encoding="utf-8") as handle:
            handle.write("id: extra\nversion: v1\n")
        self.assertEqual(self.run_check().returncode, 1)

    def test_contract_without_required_keys_fails(self):
        with open(self.path("contracts", "nsdl-security-json-v4.yaml"), "w", encoding="utf-8") as handle:
            handle.write("id: nsdl-security-json\nversion: v1\n")
        result = self.run_check()
        self.assertEqual(result.returncode, 1)
        self.assertIn("missing dataset, format", result.stderr)

    def test_mapping_naming_unknown_source_contract_fails(self):
        target = self.path("contracts", "nsdl-security-mapping-v4.yaml")
        with open(target, encoding="utf-8") as handle:
            text = handle.read().replace("sourceContract: nsdl-security-json-v4", "sourceContract: nope-v1")
        with open(target, "w", encoding="utf-8") as handle:
            handle.write(text)
        self.assertEqual(self.run_check().returncode, 1)

    def test_yaml_and_json_mismatch_fails(self):
        target = self.path("docs", "specs", "data-processing-service-read-openapi.json")
        with open(target, encoding="utf-8") as handle:
            document = json.load(handle)
        document["info"]["version"] = "9.9.9"
        with open(target, "w", encoding="utf-8") as handle:
            json.dump(document, handle)
        self.assertEqual(self.run_check().returncode, 1)

    def test_document_that_is_not_openapi_fails(self):
        for extension, text in (("yaml", "a: 1\n"), ("json", '{"a": 1}')):
            with open(self.path("docs", "specs", f"data-processing-service-openapi.{extension}"), "w", encoding="utf-8") as handle:
                handle.write(text)
        result = self.run_check()
        self.assertEqual(result.returncode, 1)
        self.assertIn("missing openapi, info, paths, components", result.stderr)


    def write_read_openapi(self, document):
        """Writes the same document as both the YAML (JSON is YAML) and the JSON form."""
        for extension in ("yaml", "json"):
            with open(self.path("docs", "specs", f"data-processing-service-read-openapi.{extension}"), "w", encoding="utf-8") as handle:
                json.dump(document, handle)

    def read_openapi(self):
        with open(self.path("docs", "specs", "data-processing-service-read-openapi.json"), encoding="utf-8") as handle:
            return json.load(handle)

    def test_description_cut_short_by_a_comma_in_a_flow_mapping_fails(self):
        target = self.path("docs", "specs", "data-processing-service-read-openapi.yaml")
        with open(target, encoding="utf-8") as handle:
            text = handle.read()
        quoted = "description: 'Matching bonds rated AAA, AA or A.' }"
        self.assertIn(quoted, text)
        with open(target, "w", encoding="utf-8") as handle:
            handle.write(text.replace(quoted, "description: Matching bonds rated AAA, AA or A. }"))
        result = self.run_check()
        self.assertEqual(result.returncode, 1)
        self.assertIn('ratedAOrBetter: unknown schema keyword "AA or A."', result.stderr)

    def test_keyword_outside_the_vocabulary_fails_wherever_the_schema_is(self):
        document = self.read_openapi()
        document["components"]["parameters"]["Isin"]["schema"]["nullable"] = True
        document["components"]["headers"]["ScreenerNoStore"]["schema"]["contstant"] = "no-store"
        document["components"]["schemas"]["IsinPage"]["properties"]["items"]["items"]["minLenght"] = 12
        document["paths"]["/v1/securities"]["get"]["responses"]["200"]["content"]["application/json"]["schema"]["allOf"] = [{"maximun": 1}]
        self.write_read_openapi(document)
        result = self.run_check()
        self.assertEqual(result.returncode, 1)
        for failure in (
            'components/parameters/Isin/schema: unknown schema keyword "nullable"',
            'components/headers/ScreenerNoStore/schema: unknown schema keyword "contstant"',
            'components/schemas/IsinPage/properties/items/items: unknown schema keyword "minLenght"',
            'paths//v1/securities/get/responses/200/content/application/json/schema/allOf/0: unknown schema keyword "maximun"',
        ):
            self.assertIn(failure, result.stderr)

    def test_null_keyword_value_fails(self):
        document = self.read_openapi()
        document["components"]["schemas"]["IsinPage"]["properties"]["nextToken"]["description"] = None
        self.write_read_openapi(document)
        result = self.run_check()
        self.assertEqual(result.returncode, 1)
        self.assertIn("components/schemas/IsinPage/properties/nextToken: description is null", result.stderr)

    def test_null_literals_and_extensions_pass(self):
        document = self.read_openapi()
        next_token = document["components"]["schemas"]["IsinPage"]["properties"]["nextToken"]
        next_token.update({"default": None, "example": None, "x-note": None})
        document["components"]["schemas"]["Constant"] = {"const": None, "not": False, "anyOf": [True]}
        self.write_read_openapi(document)
        result = self.run_check()
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_schema_that_is_not_an_object_fails(self):
        document = self.read_openapi()
        document["components"]["schemas"]["IsinPage"]["properties"]["nextToken"] = "string"
        self.write_read_openapi(document)
        result = self.run_check()
        self.assertEqual(result.returncode, 1)
        self.assertIn("components/schemas/IsinPage/properties/nextToken: schema is not an object", result.stderr)


if __name__ == "__main__":
    unittest.main()
