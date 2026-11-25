#!/usr/bin/env bash
# The pull request of lectures 10.1 to 10.3: a colleague proposes the instructions v2 again,
# the "shorter answers" of section 9. Run it from the root of the repository, on a clean tree.
# It leaves you on a new branch, shorter-answers, with one commit.
set -euo pipefail
git checkout -q -B shorter-answers
sed -i 's/^nimbus.policies.prompt=.*/nimbus.policies.prompt=v2/' nimbus-assistant/src/main/resources/application.properties
git commit -qam "Shorter answers: instructions v2"
git log --oneline -1
