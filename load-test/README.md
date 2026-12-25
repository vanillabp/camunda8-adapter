![Header](../readme/vanillabp-headline.png)

# The weekly load run

Once a week, this repository runs the fixed work of the
[platform's load run](https://github.com/vanillabp/adapter-platform-integration/blob/main/load-test/README.md)
against a real Camunda 8 cluster. It runs it once with the adapter of the current commit of `main`
and once with the newest release of the same release line, in the same job. It keeps the numbers,
draws a trend, and opens an issue when something moved. This page says what is different from the
platform's run, how to run it on your own machine, and what to look at when it turns red. What the
numbers mean is said once, on the platform's page.

1. [What it measures](#what-it-measures)<br>
   The work of one round, and the numbers the run records.
2. [What it may claim](#what-it-may-claim)<br>
   What the numbers say about this repository, and what they cannot say about another one.
3. [The parts](#the-parts)<br>
   The application, the script and the record which make up the run.
4. [Running it yourself](#running-it-yourself)<br>
   What you need, and the command which runs it on your own machine.
5. [When it turns red](#when-it-turns-red)<br>
   What each kind of red issue means, and what to look at first.
6. [What the weekly workflow needs](#what-the-weekly-workflow-needs)<br>
   Who starts the workflow, and the settings it reads.

## What it measures

The work is the platform's: every workflow starts, runs three service tasks, runs one task which the
application completes later, and ends with one message correlation. A round runs 20 workflows to warm
up and count statements, then 100, then 1000 which are timed. It runs on four slots, with four
workflows per slot at the same time. The round, the record and the verdict are those of
`io.vanillabp:load-harness`, the same artifact the platform publishes and uses.

What differs is the BPMS. In the platform's run a double answers at once, so that run says what
VanillaBP costs. Here a Camunda 8 cluster runs the model, and the job workers of the adapter deliver
the tasks. So this run says what the adapter and the cluster add on top. That has three
consequences:

- **The driver only does what an application does.** It starts the workflows, completes the task
  which the application completes later once it was delivered, and correlates the message. A
  workflow is done when its `@WorkflowEnded` method ran. `ClusterLoadDriver` replaces the run of the
  harness's driver for that, and keeps its slots and its counting.
- **`statements.task` is 0 in every row.** A task is delivered on a thread of the Camunda client,
  and the harness can only count the statements of work it runs itself. Both sides show 0, so the
  number never turns a week red. The statements of a start, a completion and a correlation are
  counted as on the platform.
- **The phase-two delay is not used.** The cluster answers as fast as it answers.

The baseline is the newest release of the line which this commit builds by default, taken from Maven
Central as an application takes it. The application in this directory is built twice from the same
commit. It differs only in `load.adapter.version`, and with the adapter in the platform and the
Camunda client which come with it. That is why `pom.xml` here has no parent from this repository and
no module of the root POM lists it: the root POM manages the platform and the client at the numbers
of this commit, and under it the release would arrive with them. So a normal build and the
pull-request checks never build this application. Only the release line which this repository ships
as its default is measured, never a preview line. Every round runs on a fresh cluster of the image
which the integration tests of that line use. Both sides deploy the same file through two adapter
versions, and a cluster which kept the other side's process version would hand its jobs to the wrong
side.

Every row of the record names the release line, the cluster image and the client of each side
(`bpms.line`, `bpms.image`, `bpms.client.baseline`, `bpms.client.candidate`). A new cluster version
is a step in the graph, and without these columns nobody could tell it from a change of ours. The
harness has no option for columns of its own, so `RecordTheRun` lets the harness judge the run and
write its row into a copy of the record, and then appends that row with the four columns to the
record itself.

The application configures the adapter with `name-clash-avoidance: use-prefix`. The default mode
deploys into a tenant per workflow module, and the stock image has no multi-tenancy. The
configuration holds only keys which the release reads as well, because a key it does not know ends
its start.

## What it may claim

The run may claim how the numbers of this repository moved from week to week, and which gauge turns
first at which load. It may not claim anything about another repository. The platform's run and the
runs of the other adapters use the same work and the same record, but another BPMS. Two BPMS are not
comparable, and a table of their numbers side by side would be read as a ranking. So no page of this
repository puts them side by side.

## The parts

- `pom.xml` and `src` in this directory are the application. It is a Spring Boot application which
  reaches the platform in the same few lines as the platform's load application.
  `LoadProcess.bpmn` is the platform's process as a model the cluster executes.
- [`bin/load-run.sh`](../bin/load-run.sh) installs this commit, builds the application against it
  and against the release, starts one PostgreSQL and a cluster per round, runs the rounds and
  appends one row to the record. It draws the graph with `bin/render-load-graph` of the platform,
  from the tag of the harness version, so the graph and the record come from the same release.
- The record is `load/spring-boot.csv` in the wiki, next to its graph. The page
  [Load measurement](https://github.com/vanillabp/camunda8-adapter/wiki/Load-measurement) shows the
  graph. `wiki/Load-measurement.md` in this directory is the first version of that page, which the
  workflow writes once.

## Running it yourself

You need a JDK 21 or newer, Maven 3.9, Docker, curl and git. From the root of this repository:

```bash
bin/load-run.sh --record-dir target/load-record
```

This installs the current checkout into a Maven repository below `target/load-run`, so your own
`~/.m2` stays untouched. Then it runs five rounds per side and writes
`target/load-record/spring-boot.csv` and its graph. Expect half an hour. `--workflows 5
--counting-workflows 3` makes every work smaller, which is enough to see whether the wiring holds and
whether a statement count moved. `--baseline 2.0.1-8.10` compares with another release.
`MVN=/path/to/mvn` takes another Maven.

To run a single round against a cluster and a database of your own:

```bash
mvn -f load-test/pom.xml -Dload.adapter.version=2.0.1-8.10 package
LOAD_JDBC_URL=jdbc:counting:postgresql://localhost:5432/load LOAD_JDBC_USER=postgres LOAD_JDBC_PASSWORD=secret \
  LOAD_CAMUNDA_REST_ADDRESS=http://localhost:8080 \
  java -jar load-test/target/camunda8-load-test.jar --load.output=round.properties
```

The keys of a round, `load.workflows`, `load.counting-workflows`, `load.timeout` and the others, are
described in `RoundSettings` of the harness. `load.service-tasks` has to stay 3, because that is
what the model holds.

## When it turns red

The issue names the reasons and links the run. The rounds and the verdict are an artifact of that
run.

- **A statement count moved.** Somebody added or removed a statement in a start, a completion or a
  correlation, in the adapter or in the platform it builds against. Run the same commit with
  `--workflows 5 --counting-workflows 3` and compare the counts with the row before. If the change is
  wanted, say so in the commit. The weekly run stays red until the next release becomes the baseline.
- **A number which has to be zero is not.** The current commit discarded or blocked an outbox entry,
  ran a handler twice, failed a delivery, or did not finish a workflow. The log of the round says
  which workflow. That is a defect, however fast the run was.
- **A time missed the threshold twice.** Look at the graph and at the row first. A new cluster image
  or a new client on one side is a step which is not ours. A step in this repository and in the
  platform at the same week, with a new runner model in the record, is the machine. Otherwise run
  both on your machine with `--rounds 9` to see whether it holds.

A week which proved nothing, because the run broke before it judged anything, gets an issue too. It
looks different from a red week on purpose.

## What the weekly workflow needs

The workflow `.github/workflows/load-run.yaml` runs on demand. It has no schedule of its own, because
GitHub starts the schedules of this organization late or not at all. `vanillabp/ops` starts it once a
week. It needs:

- the secrets `VANILLABP_USER_NAME` and `VANILLABP_USER_TOKEN`, which may push to the wiki. The token
  of a workflow run cannot write a wiki, not even the wiki of its own repository. Only the step
  which pushes sees them: the wiki is cloned without a token, so no build, application or
  downloaded script of the run can read it,
- Docker on the runner, which `ubuntu-latest` has,
- nothing on `main`: the run writes to the wiki only, like the platform's run, so the ruleset of
  `main` needs no exception, and a row starts no build.

