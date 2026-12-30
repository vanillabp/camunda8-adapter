### The ids of a calling workflow and of a called one with its own aggregate stay apart

A call activity may call a process which is a workflow of its own, with an aggregate of its own. The
id of the aggregate is a variable, and the default mapping of the cluster copies all variables down and
all of them back. Two aggregates which both name their id attribute `id` then exchange their ids. The
platform can tell an inherited id from a real one only if the adapter names the caller, and it hears
nothing of the way back at all. So this adapter changes the call activity in the model it deploys
(`Camunda8IdOfTheCaller`).

**The copy.** An input mapping `=id` into `id` makes a local copy. What comes back is written into the
copy. The copy is the caller's own id and not `null`: the cluster hands a variable the called process did
not change past the copy, so `null` would erase the caller's id. Measured on 2026-12-29 against
`camunda/camunda:8.10.13`, with a call by name, by expression and per item, and with a called process
which never writes the variable, writes the same value and writes another one.

**The name of the caller.** An input mapping into `vanillabpCaller` holds the workflow module, the
process, the name of the id variable and the id. The module is named because two modules may each have a
process of the same id. A caller of another module never shares the aggregate. A model without the module
still works: the platform then looks the process up in the module of the called one. The job which reports the start carries it, so
`BpmsInitiatedStartContext#getCallingWorkflow` needs no search. It answers only where the started
workflow keeps its id in a variable of the same name. Otherwise a number of the application could be
taken for an inherited id. The mapping comes first, because the cluster evaluates mappings in order.

**The direct caller, always.** The variable travels on through every call. So every call which can
reach a reported start writes it again, also one on the same aggregate, where it goes without the
copy. Example: `Ordering` calls `Shipping`, which has an aggregate of its own, and `Shipping` calls
`Packing` on the same aggregate. With the number 5 as both ids, `Packing` would be told that
`Ordering` with the id 5 called it, and the platform would throw its right id away. A process which is
only a part of its caller reports no start, so nobody there reads the variable, and the call stays as
it was modelled.

**Where.** At every call activity of a claimed process, with that one exception. For a process named by
an expression and for one nobody here serves, the id still arrives, so nothing breaks there.

**An id without a value.** `=id` is `null` where the variable has no value yet. The copy is `null` then and
the caller is not named, and nothing is lost, because there was no id to keep.

**Where not.** A mapping the application wrote for the variable is left alone (decision 5). It names the
called workflow, so `vanillabpCaller` is set to `null` there, and no caller further up travels past
it.

**A shadowed variable is treated the same way.** The call activity may see another value under the name of
the id, although the caller's own id is still there further out. That is the item of a loop, its output
collection or its output element, at the call activity or around it, an input mapping of a subprocess
around it, and the output collection or output element of an ad-hoc subprocess. An item is a usual way to
name each called workflow, so it must not be taken for the id of the caller. `Camunda8IdOfTheCallerIT`
measures each kind. An output mapping, also the one of a start event, and the payload of an event are
different: the cluster writes them into the variable of the caller, so the caller itself has the new
value, and naming it is right.

A model which
says `propagateAllParentVariables="false"` for a process nobody here is known to serve is left alone
too, because the copy would hand the id down. In all three cases an id may still come back, and the start
warns with the way out. The start does not end, because such a model worked before.

**A foreign process in between.** Its model is not changed, so it passes the variable on. If it passes
the id on as well, the two belong together, and the id is known as inherited. If it hands over an id
of its own, that one differs from the id of the named caller and counts as the name of the called
workflow, as before. Two cases stay open, because this application does not see that model: an id
which the foreign process means as a name and which is by chance the number of the caller in front of
it, and an id of its own which is by chance the number of an aggregate.

**What comes back up.** The variable passes the copy like every unchanged value and ends in the scope of
the caller. There it names that very workflow. Nobody reads it, because the start of that workflow is
over, and the next call writes it again. In a foreign caller it stays and is handed to what that one
calls next. It arrives there together with the id which came back the same way.

**The push.** The push of a changed aggregate looks for called instances with the id of the aggregate
(decision 77). A process served here on another aggregate may have the same number, so it is left out.

**What it costs.** One new version of each calling process, and one more variable. A workflow on an
older version keeps the old behaviour until it ends.

#### Older entries

Decisions 5 and 77 already say what this adds to them: the two input mappings at a call activity, and
that the push stops at a process this application serves on another aggregate.
