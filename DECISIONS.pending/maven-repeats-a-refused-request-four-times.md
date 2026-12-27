### Maven repeats a request which Central refuses with 429 or 503 four times

Decided by the maintainer on 2026-12-21.

**What.** `.mvn/maven.config` sets `aether.connector.http.retryHandler.count` and
`aether.transport.http.retryHandler.count` to `4`. So the resolver repeats one refused request at
most four times instead of twice. The pause before each repeat stays as it was: as long as
`Retry-After` asks, up to 35 minutes, and n times 15 seconds without the header.
`bin/client-api-changes.sh` names the same values for the throwaway project it resolves a client
with, so it takes `4` as well.

**Why.** A build which runs into the block of Maven Central should wait it out and go on, not fail.
With two repeats, a second block during the same request ended the build. Each repeat costs only
time, and a build which still fails after four repeats has met more than an hour and a half of
blocks.

**What this replaces.** Decision 103 in the repository's `DECISIONS.md` says, in the part "A refused
request is repeated", that Maven "repeats a request at most twice". That sentence is superseded by
this entry. The rest of decision 103 still holds. The entry itself is not edited until this one
gets its number.
