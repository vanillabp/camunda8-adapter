### A message throw event and a message end event are tasks, and one nobody serves ends the start

Decided on 2026-12-23. The maintainer approved that these events are served again. This entry adds
to decision 54 and to decision 59. Neither of them becomes untrue.

Version 1 served `@WorkflowTask` methods at message throw events and message end events. Version 2.0
read service, send, business rule and script tasks only. That was never decided. It was a gap, and an
application of version 1 with such a method did not start any more.

**These events are ordinary tasks.** The cluster creates the same kind of job for them as for a
service task. So `Camunda8TaskWiring#tasksOf` returns them, and nothing behind it knows that they are
events. Measured against a cluster: a method runs through, completes later with a `@TaskId`, raises a
BPMN error, hears `CANCELED`, is tried again and reads the round of a multi-instance around the event.
Nothing of this fails at an event. So no kind of method is refused there.

**Only message events, and only with a `zeebe:taskDefinition`.** The cluster takes a task definition
on another throwing event, but it creates no job there. A method would never run. A message event with
`zeebe:publishMessage` names no job type and is not ours. A message event with neither of the two is
refused by the cluster itself.

**A message event nobody serves ends the start, exactly as a service task does.** This has a price.
An application of 2.0 may run today with such an event, while a worker outside VanillaBP serves it.
2.0 said nothing about the event, so nobody wrote a line about it. After an update to 2.1 this
application does not start until somebody adds one line per event.

**A connector at a message event is the second group with this price.** 2.0 did not look at the event,
so nobody needed `allow-connectors` for it. After the update the start ends until the key is set. For a
connector, `allow-connectors` is the right setting and `implemented-externally` is not: under
`use-prefix` only `allow-connectors` keeps the job type the connector runtime asks for (decision 23).

We weighed three rules:

- *Warn and start.* The application above keeps running. But an application whose developer forgot the
  method starts as well, and its workflows wait at the event for ever. There is no incident, because a
  job loses a retry only when a worker fails it. Decision 54 says that no element of a claimed process
  may be left standing like that. A WARN is easy to miss, and what it warns about shows only later.
- *Ask the cluster whether a worker fetches the job type.* No answer proves it. A worker can be down
  while this application starts, and decision 53 does not ask this question for user tasks either.
- *The rule for service tasks.* The start ends, with `implemented-externally=true` as the way out.

We took the third. The two mistakes do not cost the same. A start which ends is seen at once, in the
deployment, and one line which the message holds repairs it. A workflow which waits for ever is
found by a customer. One rule for all elements with a job is also easier to know than an exception
for two of them.

To keep the price low, the adapter writes a WARN directly before the core ends the start. It names
each event, says that 2.0 did not read it, and holds the line to copy. The message of the core names
the event and the line as well. But the core speaks for every BPMS, so it cannot say why the model
was fine before. An event built from an element template is left out of this WARN. The WARN about
`allow-connectors` names it instead, so each event is sent to one way out only.

**The way out has to work.** A task marked `implemented-externally` used to get a worker of this
adapter all the same. That worker took jobs from the other one and failed them with an incident,
because no method serves them. This was so for every service-like task, and nobody had tested it. Now
a marked task without a method gets no worker.

One case is left. A worker asks for a job type, not for an element. If a marked task shares its job
type with a task which a method names by its element id only, that worker takes both. The model is the
only place to repair it, with a job type of its own for the marked task. We warn and do not refuse. A
service task could always be modelled like that, and such an application starts today.

**What follows for decision 59:** a job type written as an expression is refused at a message event as
well.

Places which rely on this entry:

- `core/src/main/java/io/vanillabp/camunda8/wiring/Camunda8TaskWiring.java`, `tasksOf` and
  `jobTypesWrittenAsAnExpressionOf`
- `core/src/main/java/io/vanillabp/camunda8/deployment/Camunda8DeploymentService.java`,
  `explainWhyAMessageEventNeedsAMethodNow`, `guideTowardsAllowingConnectors`,
  `isLeftToSomethingElse` and `warnAboutJobsAWorkerTakesFromSomethingElse`
- `README.md`, the section "Message throw events and message end events"
- `UPGRADE.md`, "A method at a message throw or message end event needs 2.1"
- the wiki pages `Configuration` and `Deviations`
- tests: `Camunda8MessageEventTasksTest`, `Camunda8TaskServedElsewhereGetsNoWorkerTest`,
  `Camunda8MessageEventsNobodyServesTest`, `Camunda8MessageEventTasksIT`,
  `Camunda8MessageEventsServedElsewhereIT`, `Camunda8ThrowingEventsWithoutAJobCanaryIT` and
  `Camunda8WorkflowLifecycleTest`

