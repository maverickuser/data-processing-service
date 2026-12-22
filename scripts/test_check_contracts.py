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

    def test_missing_reported_trades_contract_fails(self):
        os.remove(self.path("contracts", "bse-icdm-csv-v1.yaml"))
        self.assertEqual(self.run_check().returncode, 1)

    def test_reported_trades_mapping_naming_another_source_fails(self):
        target = self.path("contracts", "bse-icdm-mapping-v1.yaml")
        with open(target, encoding="utf-8") as handle:
            text = handle.read().replace("sourceContract: bse-icdm-csv-v1", "sourceContract: nope-v1")
        with open(target, "w", encoding="utf-8") as handle:
            handle.write(text)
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
        bad = {"bogus": 1}
        document["components"]["schemas"]["Planted"] = {
            "oneOf": [bad], "anyOf": [bad], "not": bad, "additionalProperties": bad, "$defs": {"d": bad},
            "prefixItems": [bad], "if": bad, "then": bad, "else": bad, "patternProperties": {"^a": bad},
            "dependentSchemas": {"a": bad}, "contentSchema": bad, "propertyNames": bad,
            "unevaluatedItems": bad, "unevaluatedProperties": bad, "contains": bad,
        }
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
        for location in (
            "oneOf/0", "anyOf/0", "not", "additionalProperties", "$defs/d", "prefixItems/0", "if", "then", "else",
            "patternProperties/^a", "dependentSchemas/a", "contentSchema", "propertyNames", "unevaluatedItems",
            "unevaluatedProperties", "contains",
        ):
            self.assertIn(f'components/schemas/Planted/{location}: unknown schema keyword "bogus"', result.stderr)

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
        next_token.update({"default": None, "example": None, "x-note": None, "enum": ["a", None], "examples": [None]})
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


    def test_example_payloads_and_extensions_are_not_inspected(self):
        document = self.read_openapi()
        media = document["paths"]["/v1/securities"]["get"]["responses"]["200"]["content"]["application/json"]
        media["example"] = {"schema": {"bogus": None}, "nextToken": None}
        media["examples"] = {"first": {"value": {"schema": {"bogus": 1}, "items": [None]}}}
        document["paths"]["/v1/securities"]["get"]["x-note"] = {"schema": {"bogus": None}, "owner": None}
        document["x-generator"] = None
        self.write_read_openapi(document)
        result = self.run_check()
        self.assertEqual(result.returncode, 0, result.stderr)

    def test_null_outside_a_schema_fails(self):
        document = self.read_openapi()
        document["info"]["description"] = None
        document["servers"].append(None)
        document["components"]["schemas"]["IsinPage"]["properties"]["nextToken"]["type"] = ["string", None]
        self.write_read_openapi(document)
        result = self.run_check()
        self.assertEqual(result.returncode, 1)
        for failure in (
            "data-processing-service-read-openapi/info/description: null value",
            "data-processing-service-read-openapi/servers/1: null value",
            "components/schemas/IsinPage/properties/nextToken/type/1: null value",
        ):
            self.assertIn(failure, result.stderr)

    def test_response_description_cut_short_by_a_comma_in_a_flow_mapping_fails(self):
        target = self.path("docs", "specs", "data-processing-service-read-openapi.yaml")
        with open(target, encoding="utf-8") as handle:
            text = handle.read()
        reference = "'404': { $ref: '#/components/responses/NotFound' }"
        self.assertIn(reference, text)
        with open(target, "w", encoding="utf-8") as handle:
            handle.write(text.replace(reference, "'404': { description: Not found, or never existed }", 1))
        result = self.run_check()
        self.assertEqual(result.returncode, 1)
        self.assertIn("/responses/404/or never existed: null value", result.stderr)

    def test_malformed_subschema_list_or_map_fails(self):
        document = self.read_openapi()
        document["components"]["schemas"]["Malformed"] = {
            "properties": ["a"], "patternProperties": "a", "$defs": [], "dependentSchemas": 1,
            "allOf": {"a": {}}, "anyOf": "a", "oneOf": 1, "prefixItems": {},
        }
        self.write_read_openapi(document)
        result = self.run_check()
        self.assertEqual(result.returncode, 1)
        for keyword in ("properties", "patternProperties", "$defs", "dependentSchemas"):
            self.assertIn(f"components/schemas/Malformed/{keyword}: not a mapping", result.stderr)
        for keyword in ("allOf", "anyOf", "oneOf", "prefixItems"):
            self.assertIn(f"components/schemas/Malformed/{keyword}: not a list", result.stderr)

    def test_enum_and_examples_that_are_not_lists_fail(self):
        document = self.read_openapi()
        properties = document["components"]["schemas"]["IsinPage"]["properties"]
        properties["nextToken"].update({"enum": None, "examples": {"a": 1}})
        properties["items"]["items"].update({"enum": "a", "examples": None})
        self.write_read_openapi(document)
        result = self.run_check()
        self.assertEqual(result.returncode, 1)
        for location in ("nextToken", "items/items"):
            for keyword in ("enum", "examples"):
                self.assertIn(f"components/schemas/IsinPage/properties/{location}/{keyword}: not a list", result.stderr)

    def test_example_object_is_checked_except_its_value(self):
        document = self.read_openapi()
        media = document["paths"]["/v1/securities"]["get"]["responses"]["200"]["content"]["application/json"]
        media["examples"] = {
            "first": {"summary": None, "description": None, "value": None},
            "second": None,
            "third": {"value": {"items": [None]}, "x-note": None},
        }
        document["components"]["parameters"]["Isin"]["examples"] = ["not", "a", "mapping"]
        self.write_read_openapi(document)
        result = self.run_check()
        self.assertEqual(result.returncode, 1)
        examples = "paths//v1/securities/get/responses/200/content/application/json/examples"
        for failure in (
            f"{examples}/first/summary: null value",
            f"{examples}/first/description: null value",
            f"{examples}/second: null value",
            "components/parameters/Isin/examples: not a mapping",
        ):
            self.assertIn(failure, result.stderr)
        self.assertNotIn("first/value", result.stderr)
        self.assertNotIn("/third", result.stderr)

    def test_extension_inside_a_schema_keyword_value_is_not_inspected(self):
        document = self.read_openapi()
        next_token = document["components"]["schemas"]["IsinPage"]["properties"]["nextToken"]
        next_token["xml"] = {"name": "token", "x-note": None}
        next_token["externalDocs"] = {"url": "https://example.com", "x-owner": {"team": None}}
        self.write_read_openapi(document)
        self.assertEqual(self.run_check().returncode, 0, self.run_check().stderr)
        next_token["xml"]["name"] = None
        self.write_read_openapi(document)
        result = self.run_check()
        self.assertEqual(result.returncode, 1)
        self.assertIn("components/schemas/IsinPage/properties/nextToken/xml/name: null value", result.stderr)


if __name__ == "__main__":
    unittest.main()
