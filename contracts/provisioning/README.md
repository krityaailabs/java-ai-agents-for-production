# What the provisioning platform says, as we recorded it

The provisioning platform is not ours, and its owners run none of our tests. These files are
what it answered on the day we asked: one request and one response for each case we rely on.

- Our own tests answer from these files (`FakeProvisioning.answersAsRecorded`), so no test of ours holds
  a hand-written copy of the platform's XML.
- `ProvisioningProbe` sends each request to a running platform and compares the answer with the
  file. It is not part of the build: the build must not depend on a system that takes six
  seconds and fails every fifth time. Run it on a schedule, and before each release of theirs:

  ```
  ./mvnw -q -pl nimbus-tools test -Dtest=ProvisioningProbe -Dnimbus.provisioning.probe=http://localhost:8083/ws/provisioning
  ```

- To record again on purpose, add `-Dnimbus.contract.write=true`, read the difference with
  `git diff contracts/provisioning`, and commit it with the change to the translation that it needs.
  Read it before you commit it: in record mode the first HTTP 500 that the working request gets is
  taken for the busy fault only if its fault string says busy; any other text stops the run.

The case `busy` cannot be asked for. The probe sends a request up to six times and waits for
the fault to come by.
