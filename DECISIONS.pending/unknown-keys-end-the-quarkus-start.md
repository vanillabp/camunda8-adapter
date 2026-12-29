### On Quarkus, a key below `vanillabp` which nobody reads ends the start

A key nobody reads ends the start, on both platforms. On Quarkus it did not. The deployment module had
an empty build-time mapping with the prefix `vanillabp`. Where a build-time mapping and a run-time
mapping share a prefix, Quarkus ignores every key below it which no mapping knows. So a typo only
logged "Unrecognized configuration key".

**The build-time mapping is gone.** The adapter has no build-time keys. Its run-time mapping
`VanillaBpCamunda8Properties` and the mapping of the platform together know every key which somebody
reads. Any other key ends the start with the message of SmallRye, which names the key and where it
was written. No deployment module of this repository may bring such a mapping back.

**The platform has to leave the static-init configuration alone.** That configuration knows only the
mappings a bean injects, so the keys of the platform look unknown there. The platform does that since
its version 2.0.1.

**`Camunda8IntegrationProcessor` is public.** Without the mapping, the deployment module had no public
class, and Javadoc refuses to document such a module. Maven Central wants the documentation of every
jar. Quarkus does not care whether a processor is public.

**What it does not cover.** The mapping of this adapter knows its keys below every adapter id. So a key
of this adapter below the id of an adapter of another type still passes. The platform is getting a
check for that.

The tests are `Camunda8TypoInTheAdapterSectionEndsTheStartTest`,
`Camunda8TypoInATaskSectionEndsTheStartTest` and
`Camunda8TypoInAKeyOfThePlatformEndsTheStartTest`.
