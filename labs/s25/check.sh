#!/usr/bin/env bash
# Runs the regression test of one incident on what you have checked out, broken or fixed.
#
#   bash labs/s25/check.sh 07
#
# It copies the test files of the fix (branch incident-07-fixed) over yours, runs those test classes,
# and puts your own test files back afterwards. Write your own test first; read ours afterwards.
cd "$(git rev-parse --show-toplevel)" || exit 1
NN=$1
[ -n "$NN" ] || { echo "usage: bash labs/s25/check.sh NN"; exit 2; }
if [ "$NN" = 12 ]; then
  # Incident 12 is a race in a test, and its fix is in that test. So the check runs YOUR ParallelToolsTest,
  # three times, with a probe in it: the cut-off tool waits 50 ms before it says that it was cut off.
  T=nimbus-assistant/src/test/java/mobile/nimbus/assistant/loop/ParallelToolsTest.java
  mkdir -p labs/s25/run
  grep -q "catch (InterruptedException cutOff) {" "$T" || { echo "the probe needs the catch block of FiveSeconds.call as the branch has it"; exit 2; }
  sed -i.probe '/catch (InterruptedException cutOff) {/a\
                try { Thread.sleep(50); } catch (InterruptedException again) { }
' "$T"
  RC=0
  for i in 1 2 3; do
    rm -rf nimbus-assistant/target/surefire-reports
    ./mvnw -q -pl nimbus-assistant test -Dtest=ParallelToolsTest > labs/s25/run/check-12.txt 2>&1 || RC=1
    grep -h "Tests run" nimbus-assistant/target/surefire-reports/*.txt 2> /dev/null | sed -E 's/, Time elapsed.*-- in mobile\.nimbus\.[a-z]+\.([a-z]+\.)*/ in /'
  done
  mv "$T.probe" "$T"
  [ $RC -eq 0 ] && echo "incident 12: the test survives the probe" || echo "incident 12: the test fails with the probe in"
  exit $RC
fi
FIXED=incident-$NN-fixed
git rev-parse -q --verify "$FIXED" > /dev/null || FIXED=origin/incident-$NN-fixed
FILES=$(git diff --name-only "origin/incident-$NN" "$FIXED" -- '*/src/test/*' 2> /dev/null \
  || git diff --name-only "incident-$NN" "$FIXED" -- '*/src/test/*')
[ -n "$FILES" ] || { echo "no regression test found for incident $NN"; exit 2; }
mkdir -p labs/s25/run
SAVED=$(mktemp -d)
for f in $FILES; do
  [ -f "$f" ] && mkdir -p "$SAVED/$(dirname "$f")" && cp "$f" "$SAVED/$f"
  git show "$FIXED:$f" > "$f"
done
MODULE=$(echo "$FILES" | head -1 | cut -d/ -f1)
CLASSES=$(for f in $FILES; do basename "$f" .java; done | paste -sd, -)
rm -rf "$MODULE/target/surefire-reports"
./mvnw -q -pl "$MODULE" test -Dtest="$CLASSES" -Dsurefire.failIfNoSpecifiedTests=false > labs/s25/run/check-$NN.txt 2>&1
RC=$?
grep -h "Tests run" "$MODULE"/target/surefire-reports/*.txt 2> /dev/null | sed -E 's/, Time elapsed.*-- in mobile\.nimbus\.[a-z]+\.([a-z]+\.)*/ in /'
# Each failing test, and the first lines of its message: what it expected, and what it got.
for r in "$MODULE"/target/surefire-reports/*.txt; do
  awk '/<<< FAILURE!/ { n = 4; sub(/ -- Time elapsed.*/, ""); sub(/^.*\./, ""); print "FAILED " $0; next }
       n > 0 && !/^	at / && NF > 0 { print "  " $0; n-- }' "$r" 2> /dev/null | cut -c1-160
done
# Your own files back, as they were.
for f in $FILES; do
  if [ -f "$SAVED/$f" ]; then cp "$SAVED/$f" "$f"; else git checkout -q -- "$f" 2> /dev/null || rm -f "$f"; fi
done
rm -rf "$SAVED"
[ $RC -eq 0 ] && echo "incident $NN: the regression test passes" || echo "incident $NN: the regression test fails"
exit $RC
