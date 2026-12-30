### Addition to decision 81: an incident loses the plumbing of its stack trace before anything is cut

Built and measured on 2026-12-30. Decision 81 cut a long stack trace at its end. With a failure
below two Spring proxies, that cut took all frames of the innermost cause. Most of what stayed was
the same for every job. So the adapter now takes out what says nothing about the failure, and only
then looks at the length. The chain of causes at the top, the four levels of the key and the one
line of a `DeliveryOfAnUnknownWorkflowException` stay as decision 81 says.

**Where the text gets cut.** Measured over REST and over gRPC, both with the same result, with the
incident search, the job search and the version 1 API of Operate. The last one answers on 8.8 and
8.9 with Elasticsearch only:

| Cluster |  Secondary storage   | Text of 4001 | Text of 10000 | Text of 10001 or longer | 10000 times `ä` |
|---------|----------------------|--------------|---------------|-------------------------|-----------------|
| 8.8.50  | Elasticsearch 8.18   | whole        | whole         | 10000 and `...`         | whole           |
| 8.9.31  | Elasticsearch 8.18   | whole        | whole         | 10000 and `...`         | whole           |
| 8.9.31  | H2                   | 4000         | 4000          | 4000                    | 4000            |
| 8.10.13 | Elasticsearch 8.18   | whole        | whole         | 10000 and `...`         | whole           |
| 8.10.13 | H2 and PostgreSQL 16 | 4000         | 4000          | 4000                    | 4000            |

The numbers are characters, not bytes: 10000 times `ä` are 20000 bytes. A text of exactly 4000
characters came back whole everywhere. The 8.8.50 cluster did not start with H2 as its secondary
storage, so there was nothing to measure. OpenSearch was not measured. The same handler of the
exporter writes it and Elasticsearch. Oracle was not measured either, its number is from the
artifacts.

The engine cuts first. `JobFailProcessor` keeps 10000 characters of the message and writes `...`
behind them, on all three lines and before any storage sees the text. That is where the number 10000
comes from which users report. It shows on Elasticsearch, which adds no limit of its own. A command
of more than 4 MB is refused as a whole, with the settings the cluster comes with. A database cuts
once more, to 4000 characters. Read in the artifacts of the clusters, `errorMessage.size=4000` holds
for every database, and on Oracle it counts bytes. So decision 81 is wrong in one sentence, "Neither
the client nor the engine cuts the text".

**The limit stays 4000 bytes in UTF-8, on every line and every storage.** It is the smallest limit
of all of them. One application does not know which storage its cluster uses, and what the storage
cuts away is lost without a note. An installation on Elasticsearch loses little by that: the
recorded traces are 8300, 9700 and 3900 characters long, and need 3900, 4700 and 3900 with the chain
of causes and without the plumbing.

**What counts as plumbing.** Decided with real traces, recorded from the integration tests of both
platforms and from the Camunda client. They are in `core/src/test/resources/stack-traces`:

- reflection, `java.lang.reflect`, `java.lang.invoke` and `jdk.internal.reflect`;
- the proxies and interceptors of Spring and Quarkus, and the classes which Spring, Hibernate, Quarkus
  and the JDK generate. A generated class lives in the package of the application, so its name
  decides, for example `OrderService$$SpringCGLIB$$0` or `OrderService_Subclass`;
- the way from the thread pool to the method: `java.util.concurrent`, the Camunda client, the VanillaBP
  core and this adapter.

A call through one Spring proxy costs 11 frames, a call through one Quarkus interceptor 14, and the
way from the thread pool to the method 23 to 27. One line takes their place:

```
... 11 frames left out (org.springframework.aop, org.springframework.transaction, jdk.internal.reflect and 2 more)
```

It names the packages most frames are from. A single frame is written as it is, because the line
would not be shorter. The plumbing goes from a short trace as well, so an incident looks
the same at any length.

**What repeats.** A recursion is there once, with a line which says how often it repeats. The frames
a cause shares with the exception around it are `... 35 more`, as Java writes it. The traces had
nothing more in common, so there is no rule for more.

**When the text is still too long.** The adapter takes these steps and stops at the first text which
fits: ten frames of other libraries per exception, then five, then none; long messages in the trace
cut to 300 characters; at most 20, 10, 5, 3 and then one frame of the application per exception,
always the ones next to the failure. If that is still too much, it leaves out whole exceptions. The
outermost one stays, then the causes from the innermost one outwards, then the suppressed ones.
Every place says how much is missing, and the last line says that the text was cut. A cut at the end
of the text is left for one case, an exception which alone does not fit.

**What always stays** is the innermost cause, the top frame of every exception which is shown, and
its first frame of the application. The adapter does not know the packages of an application. It
knows the common libraries instead, and what it does not know counts as the application. So a
library missing from `Camunda8IncidentText` costs room, and never a frame of the application.

**Version 1** gets the same text in a patch of its own. `Camunda8IncidentText` uses nothing but the
JDK, and nothing newer than Java 17, so it can be copied.

Places which rely on this entry:

- `Camunda8IncidentText`, and `Camunda8Errors#incidentMessage(Throwable, boolean)` which calls it
- `Camunda8IncidentTextTest`, `Camunda8ErrorsTest` and `Camunda8IncidentMessageLengthCanaryIT`
- `README.md`, the paragraph about `report-errors-as-stack-trace`

