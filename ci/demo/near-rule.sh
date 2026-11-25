#!/usr/bin/env bash
# The pull request of lectures 10.4 to 10.6: a fifth version of the instructions, which says when
# a rule is close to a question. Its recordings are already in the repository. Run it from the
# root of the repository, on a clean tree. It leaves you on a new branch, near-rule, with one commit.
set -euo pipefail
git checkout -q -B near-rule
cp ci/demo/near-rule/policy-v5.txt nimbus-assistant/src/main/resources/prompts/policy-v5.txt
sed -i 's/^nimbus.policies.prompt=v4/nimbus.policies.prompt=v5/' nimbus-assistant/src/main/resources/application.properties
cp ci/demo/near-rule/baseline.tsv docs/eval/baseline.tsv
# From lecture 10.6: two accepted failures would not be needed any more.
cp ci/demo/near-rule/accepted.tsv docs/eval/accepted.tsv
git add -A
git commit -qm "Say when a rule is close: instructions v5"
git log --oneline -1
