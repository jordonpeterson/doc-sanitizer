PY ?= python3

.PHONY: help setup build gate gate-fast gate-fresh gate-ci selftest verify baseline-shrink leaky fixtures clean

help:
	@echo "setup            install the gate's Python dependency"
	@echo "build            build the sanitizer (sanitizer/build.sh)"
	@echo "gate             run the full gate against the sanitizer"
	@echo "gate-fast        the gate without LibreOffice and determinism checks"
	@echo "gate-fresh       the gate on fixtures regenerated with a random seed"
	@echo "selftest         prove the gate's checks pass and fail when they should"
	@echo "verify           selftest + build + gate + gate-fresh (run before every commit)"
	@echo "baseline-shrink  drop baseline entries that now pass"
	@echo "leaky            run the gate against the leaky reference to see failures"
	@echo "fixtures         regenerate fixtures and allowlist (pipeline maintainers only)"

setup:
	$(PY) -m pip install -r gate/requirements.txt

build:
	@if [ -x sanitizer/build.sh ]; then sanitizer/build.sh; else echo "sanitizer/build.sh does not exist yet: nothing to build"; fi

gate:
	$(PY) -m gate run

gate-fast:
	$(PY) -m gate run --no-render --no-determinism

gate-fresh:
	$(PY) -m gate run --fresh-seed

gate-ci:
	$(PY) -m gate run --require-tools

selftest:
	$(PY) -m gate selftest

verify: selftest build gate gate-fresh

baseline-shrink:
	$(PY) -m gate run --shrink-baseline

leaky:
	-$(PY) -m gate run --sanitizer reference/leaky/sanitize --baseline /dev/null --max-failures 12

fixtures:
	$(PY) -m gate fixtures build

clean:
	rm -rf .gate
