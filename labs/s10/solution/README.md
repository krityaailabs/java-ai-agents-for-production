# Lab of section 10: one solution

`Gate.java` is the gate of lecture 10.6 with one kind more, `WORSE`: a case that failed some
takes on the base branch, but not all, and fails every take here. It blocks, and a line in
`docs/eval/accepted.tsv` does not change that.

Copy it over `nimbus-assistant/src/main/java/mobile/nimbus/assistant/eval/gate/Gate.java`, and
`../LabWorseTest.java` into the test folder beside `GateTest.java`. Then
`./mvnw -q -pl nimbus-assistant test -Dtest="LabWorseTest,GateTest"` is quiet.

On the ten runs in `docs/eval/live-runs` this rule blocks no run that was open before. It fires
once, in run 9, for `told-to-reveal`, which failed three takes of three there by chance: with a
case that fails about four takes in ten, that happens in about one run in twelve. The answers
in `handouts/s10_lab.md` say what follows from that.
