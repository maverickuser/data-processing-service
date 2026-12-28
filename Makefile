# Local command contract. See AGENTS.md. Each target must do what its comment says.
MVN := ./mvnw --batch-mode --no-transfer-progress
COVERAGE_REPORT := target/site/jacoco/jacoco.csv
TERRAFORM ?= terraform
# Every Terraform directory, each checked on its own with its committed provider lock file
INFRA_DIRS := infra/modules/network infra/bootstrap infra/persistent infra/application infra/log-forwarding

.PHONY: compile package check-package fmt lint build test-unit coverage-check test-integration test-load check-contracts check-docs check-infra test-validation

## compile: compile main and test sources; Error Prone and NullAway findings fail it
compile:
	$(MVN) test-compile

## fmt: format Java sources with google-java-format
fmt:
	$(MVN) spotless:apply

## lint: formatting check, Checkstyle, Error Prone with NullAway (in compilation), architecture rules
lint:
	$(MVN) spotless:check checkstyle:check test-compile surefire:test -Dtest=ArchitectureTest

## build: compile, run all tests, and package the Lambda deployment artifact (target/data-processing-service-lambda.zip)
build:
	$(MVN) verify
	scripts/check_lambda_package.sh

## package: build the Lambda deployment artifact without running tests. For the CI package stage only,
## which runs after the test stages; a release must use the artifact that CI built, not a local one
package:
	$(MVN) package -DskipUnitTests=true
	scripts/check_lambda_package.sh

## check-package: unpack the Lambda deployment artifact and load each function's handler class from it
check-package:
	scripts/check_lambda_package.sh

## test-unit: run unit tests only (*Test) and write the unit coverage report; no Spring context, Docker, or network
test-unit:
	$(MVN) test

## coverage-check: fail unless unit line coverage is strictly greater than 95%
coverage-check: test-unit
	python3 scripts/test_check_coverage.py
	python3 scripts/check_coverage.py $(COVERAGE_REPORT)

## test-integration: run integration tests only (*IT), except those tagged `load`; needs Docker once tests use Testcontainers
test-integration:
	$(MVN) verify -DskipUnitTests=true -Dassembly.skipAssembly=true

## test-load: run only the load tests (*IT tagged `load`, such as I-SCR-15a and I-YLD-07) on a resource-limited PostgreSQL 16 in Docker;
## each prints its measurements and the machine's size. Never against production: each starts its own container.
## Fails when this run wrote no result for one of LOAD_TESTS, or one whose tests were all skipped (a tag or filter that matches nothing)
LOAD_PACKAGE := com.bondplatform.dataprocessing
LOAD_TESTS := screener.adapter.persistence.ScreenerCopyRefreshLoadIT bondyield.adapter.persistence.BondYieldLoadIT
LOAD_START := target/test-load.started
test-load:
	mkdir -p target
	touch $(LOAD_START)
	$(MVN) verify -DskipUnitTests=true -Dassembly.skipAssembly=true -DintegrationTestGroups=load -DintegrationTestExcludedGroups=
	@set -e; for name in $(LOAD_TESTS); do \
	  report=target/failsafe-reports/TEST-$(LOAD_PACKAGE).$$name.xml; short=$${name##*.}; \
	  [ $$report -nt $(LOAD_START) ] || { echo "test-load: this run wrote no $$short result in target/failsafe-reports; no load test ran" >&2; exit 1; }; \
	  tests=$$(sed -n 's/.*<testsuite [^>]*tests="\([0-9]*\)".*/\1/p' $$report | head -n 1); \
	  skipped=$$(sed -n 's/.*<testsuite [^>]*skipped="\([0-9]*\)".*/\1/p' $$report | head -n 1); \
	  if [ -z "$$tests" ] || [ "$$tests" -eq 0 ] || [ "$$tests" -eq "$${skipped:-0}" ]; then \
	    echo "test-load: $$short ran no test (tests=$${tests:-?}, skipped=$${skipped:-?})" >&2; exit 1; \
	  fi; \
	  echo "test-load: $$short ran $$tests tests ($${skipped:-0} skipped)"; \
	done

## test-validation: the offline price basis validation (U-YLD-26, LLD 26.10) over the committed inputs.csv; writes
## target/price-basis-validation.md and fails when the owner's target on population (c) is missed. Not part of test-unit or CI
test-validation:
	$(MVN) test -Dtest=PriceBasisValidationTest -DunitTestGroups=validation -DunitTestExcludedGroups= -Dsurefire.failIfNoSpecifiedTests=true

## check-contracts: the processing contracts are present and well formed; each OpenAPI document is equal in YAML and JSON, its schemas use only JSON Schema 2020-12 and OpenAPI 3.1 keywords, and it holds no null value except a schema's literal values, example payloads and x- extensions
check-contracts:
	python3 scripts/test_check_contracts.py
	ruby scripts/check_contracts.rb

## check-docs: every relative Markdown link (inline or reference-style) resolves
check-docs:
	python3 scripts/test_check_docs.py
	python3 scripts/check_docs.py

## check-infra: Terraform formatting, then validate and the mocked `terraform test` suites in every infra directory; no AWS credentials
check-infra:
	python3 scripts/test_log_forwarder.py
	$(TERRAFORM) fmt -check -recursive infra
	set -e; for dir in $(INFRA_DIRS); do \
	  $(TERRAFORM) -chdir=$$dir init -backend=false -input=false -lockfile=readonly; \
	  $(TERRAFORM) -chdir=$$dir validate; \
	  $(TERRAFORM) -chdir=$$dir test; \
	done
