# Decisions

The decisions that shape the Nimbus service platform, one file each, numbered in the order they
were written down. An architecture board reads this folder before it reads the code.

Each record says what was decided, what it costs, when to look at it again, and what holds it:
a test that fails when the code stops doing what the record says, or a person who looks at it by
a date. `DecisionRecordsTest` (in `nimbus-assistant`) reads every record in this folder and fails
when one is badly formed, when a test it names does not exist, or when this list is out of date.
`DecisionRecordsOverdueTest` fails when a record's date to look again has passed; it runs only with
`-Dnimbus.board=strict`, so that an old checkout of the course still builds.

| Record | Decision | Status |
|---|---|---|
| [0001](0001-decisions-are-written-down-here.md) | Decisions are written down here, and each names what holds it | accepted |
| [0002](0002-the-model-proposes-and-code-writes.md) | The model proposes a credit; only code of ours writes one | accepted |
| [0003](0003-a-person-decides-and-the-token-names-them.md) | A person decides on a credit, and the token names the person | accepted |
| [0004](0004-one-decision-counts.md) | One decision counts, however many arrive | accepted |
| [0005](0005-billing-keeps-the-name-of-each-credit.md) | Each credit has a name, and billing keeps it | accepted |
| [0006](0006-the-trail-is-written-with-the-change.md) | The trail is written with the change, and each entry is chained to the one before | accepted |
| [0007](0007-offered-tools-are-pinned.md) | A tool is offered to a model only with a pin of its words | accepted |
| [0008](0008-the-loop-is-ours.md) | The agent loop is our own code, not a framework's | accepted |
| [0009](0009-one-agent-not-a-team.md) | Self-service stays one agent, not a supervisor with specialists | accepted |
| [0010](0010-the-trail-says-what-proposed-and-what-it-read.md) | The trail says what proposed a credit and what it had read | accepted |
