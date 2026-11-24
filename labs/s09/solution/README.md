# Lab of section 9: one way to do it

Three files in this folder and its parent belong to the lab.

1. `../policy-lab.txt` is the change under review. It is copied to
   `nimbus-assistant/src/main/resources/prompts/`. It differs from `policy-v4.txt` in its last
   line: "Reply in one short sentence."

2. `label.json` is one entry for `docs/eval/judge-labels.json` (Part 4). It labels the answer
   that the judge failed as supported, and says why. The opposite label is as defensible. With
   this one, judge v3 agrees with 39 of 40 labelled answers, and `JudgeCalibrationTest` still
   passes, because it allows one good answer to be failed in a take.

3. `LabOneSentenceTest.java` replaces the file of the same name that the lab has you copy to
   `nimbus-assistant/src/test/java/mobile/nimbus/assistant/eval/` (Part 5). Its method `longer()`
   collects the answers with more than one sentence. The sentence "From a document for advisers
   only." is taken out before counting. Without that, four answers to advisers fail: another line
   of the same instructions tells the model to end such an answer with exactly that sentence.

Nothing in `src/main` was changed. The lab adds a file of instructions, a label and a test.
