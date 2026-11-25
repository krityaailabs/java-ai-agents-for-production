# A forge on your own machine

The pipeline of this repository is in `.github/workflows`. A pipeline only means
something on a forge: a server that holds the repository, runs the workflows for every pull
request, and refuses a merge when a required check is red.

This folder starts such a forge in Docker, on `http://localhost:3300`. Nothing leaves your
machine, and you need no account anywhere. It is optional: every lab of this course also works
without it.

## What it needs

- Docker, with about 4 GB of free disk. The first pipeline run downloads the image that jobs
  run in, and the Maven dependencies. On the course machine the first run of the build took
  about four minutes and later ones about two.
- A shell with `bash` and `curl`. On Windows, Git Bash has both.

## The commands

```
ci/forge/forge.sh up          # start it, and push your local main
ci/forge/forge.sh protect     # main: the checks must pass before a merge
ci/demo/shorter-answers.sh    # a branch with a change that makes the answers worse
ci/forge/forge.sh pr shorter-answers "Shorter answers"
ci/forge/forge.sh checks 1    # waits, then one line for each check
ci/forge/forge.sh comments 1  # what the gate wrote on the pull request
ci/forge/forge.sh merge 1     # the forge's answer
ci/forge/forge.sh down        # stop it and delete everything in it
```

`ci/forge/forge.sh` with no argument lists every command. You can also open the address in a
browser and log in as `dev`; the password is in `ci/forge/.secrets`.

## What is in it

| Piece | Version | Note |
|---|---|---|
| Forge | Gitea 28.4.0 | Reads workflows from `.github/workflows`, in the format most hosted forges use |
| Runner | `gitea/runner:5-dind` (5.4.1 when this was written) | Starts its own Docker daemon, so the tests can start PostgreSQL containers |
| Job image | `docker.gitea.com/runner-images:ubuntu-latest` | Has `git`, `curl`, `jq` and Node for the actions |

Two users are created: `dev`, who administers the forge and opens the pull requests, and
`owner`, who stands for the person that owns the rules and approves a change to them.

## If the gate blocks everything

The gate reads the dates in `docs/eval/accepted.tsv` and compares them with today. After
31 January 2027 the line of `call-abroad` is over, and the gate blocks every pull request with
"UNNAMED call-abroad". That is lecture 10.6 working. To follow the lectures after that day, move
the dates in your clone forward, as the owner of the rules would.

## What differs from a hosted forge

- The actions (`actions/checkout`, `actions/setup-java`) are downloaded from the public
  internet the first time a job uses them.
- `forge.sh protect owner` asks for the owner's approval on every pull request. A hosted forge
  can ask for it only when certain paths change (a "code owners" file). This one cannot make
  that a condition of the merge.
- A key for the model is given to the pipeline with `forge.sh secret OPENAI_API_KEY`. It is
  stored in the forge's database in a Docker volume on your machine, and `forge.sh down`
  deletes it. Only the job `eval-live` uses it, and only that job costs money.
