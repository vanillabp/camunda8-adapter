### Every setting of a worker is read at all four levels

Decided by the maintainer on 2026-12-29: no worker setting stays at the adapter level only. The
details below follow the suggestions of that story.

A task which takes minutes needs a limit of its own, or its jobs fill every execution slot. So
`max-jobs-active`, `poll-interval`, `request-timeout`, `stream-enabled`, `stream-timeout`,
`stream-inactivity-timeout`, `job-lease` and `name` are read at the adapter, the workflow module, the
workflow and the task. The most specific value wins, for each key on its own. `Camunda8WorkerKeys`
holds what one level says, and `Camunda8WorkerSettings` puts the levels together, once for both
platforms.

**Where a value is set.** What the adapter level says stays on the client, as decision 7 says. A value
from a level below is set on the worker. So nothing changes for an application which writes nothing
below the adapter.

**Environment variables.** Read in the clients 8.8.50, 8.9.31 and 8.10.13: the client puts its
variables over the defaults its builder got. A worker builder starts with these defaults and reads no
variable itself. So a value of a worker wins over a variable, and no value per task can get lost to
one. The start therefore says nothing about it. The one variable about a worker setting is
`CAMUNDA_CLIENT_WORKER_STREAM_ENABLED`.

**Which workers have a task level.** A worker which serves elements with a task definition: tasks,
user-task listeners and modelled listeners. The key below `tasks` is the task definition for all of
them, because every other key of that section uses it too. The element id would have made a
second meaning of the same section. `job-timeout` has the task level for the listeners as well now, so
one section does not hold a key which is read and one which is not. The workers for start events, for the
end of a workflow and for the cancelation of a process serve no task.

**One worker, one value.** A job type shared by several elements needs the same value for all of
them. Otherwise the start ends and names both places, as for conflicting job timeouts.

**What that means for `job-timeout` at a listener.** All processes of a module which use the same form share
one listener worker. If only one of them has a `job-timeout` for that user task, 2.0 ignored the key and
started. Now two values meet, and the start ends, as it does for a service task. The message names both
tasks, both values and the keys to write. The same holds for a listener somebody modelled.

**`job-lease`.** Decision 36 still holds: a worker leases only where no task of its job type completes
later. `use` at the adapter, a module or a workflow leaves such a task out. `use` written for the
asynchronous task itself could never do anything, so it ends the start. The adapter level still has
to say `use` or `do-not-use`, because it covers every worker nobody wrote anything for, and the
workers of an extension. The advice of decision 107 is given where any level leases, and names that
key.

**The shutdown.** The drain waits for the activation requests of all workers. So the checks behind
decisions 6 and 50 take the longest `request-timeout` in force, not the one of the adapter.

**The name.** Without a `name`, a worker takes the worker id the way version 1 read it: `WORKER_ID` from
the environment, `WORKER_ID` as a system property, `workerId` as a system property. Without a worker id
it keeps `vanillabp-<adapter id>-<job type>`, which says more than the client's `default`.

**What stays out.** `type` comes from the model. The adapter answers and repeats the commands itself
(`auto-complete`, `max-retries`). It works out the variables to fetch (decisions 8 and 74). The tenant
separates workflow modules (decisions 26 and 29). Switching a worker off per instance (`enabled`)
would collide with the check for tasks nobody serves.

#### What this changes in older entries

- Decision 7: "Everything except the stream timeout is configured on the CLIENT, not per worker" now
  holds for the adapter level only.
- Decision 105: `poll-interval`, `stream-enabled` and `stream-timeout` below a workflow module are read
  again, so they no longer end the start. `poll-request-timeout` still does, and its line names
  `request-timeout` at the same level.
- Decision 113: the times of a worker are read at all four levels, and `stream-inactivity-timeout` is
  a new one with one millisecond as its lowest value.

