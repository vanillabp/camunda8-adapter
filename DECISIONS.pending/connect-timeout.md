### Addition to decision 113: the connect timeout of the cluster connection accepts zero

Client 8.8.50 added `connectTimeout`, how long the client may take to open a REST connection to
the cluster. The adapter reads it as `vanillabp.adapters.<id>.connect-timeout`, at adapter level
only, because the client has one value for all its connections. It is a key which holds a time, so
decision 113 applies: an ISO-8601 duration only, on Spring Boot and on Quarkus.

**Its lowest value is zero.** `PT0S` switches the limit off, as the client does it. A negative
value ends the start, like at every other key. So the list of decision 113 gets one more line:

- `connect-timeout` (adapter): zero, which switches the limit off.

**One name, two places, two lowest values.** `Camunda8TimeKeys` knows a key by its last step, and
`connect-timeout` already stood in the `auth` section. There it is the timeout of the token
request, and the client refuses zero. The two keys are for two different connections. So
`Camunda8TimeKeys` asks first whether the key stands right in the adapter section, and only then
falls back to the last step. `auth.connect-timeout` keeps one millisecond as its lowest value.

**The highest value is one hour.** The client refuses a longer connect timeout when it is built,
in words which name no key. So the start refuses it first and names the key. This check is not part
of `IsoDuration`, which knows no upper bound. It sits in
`Camunda8AdapterConfiguration#validateConnectTimeout` and runs on every line, so a configuration
which starts on one line starts on every line.

**No default.** Without the key the adapter calls nothing, the client keeps its own default and
`CAMUNDA_CONNECT_TIMEOUT` still works. The empty value therefore gets the message which ends with
"or remove the key."

**Lines whose client has no such method** accept the key, ignore it and say so in one line at the
start, as decision 36 says about `job-lease`. Today these are the 8.9, the 8.10 and the 8.11
line.

Places which rely on this entry:

- `core/src/main/java/io/vanillabp/camunda8/client/Camunda8TimeKeys.java`, the javadoc of the
  class and of `LOWEST_IN_THE_ADAPTER_SECTION`
- `core/src/main/java/io/vanillabp/camunda8/client/Camunda8AdapterConfiguration.java`,
  `validateConnectTimeout`
- `core/src/main/java-line-*/io/vanillabp/camunda8/client/Camunda8ConnectTimeout.java`
- `README.md`, the sections "A key which holds a time takes an ISO-8601 duration" and "How long
  opening a connection may take"
- the wiki page `Configuration`
- tests: `Camunda8TimeKeysTest`, `Camunda8ConnectTimeoutConfigurationTest`,
  `Camunda8ConnectTimeoutTest` of each line, and both `Camunda8TimesNotWrittenAsIsoDurationsEndTheStartTest`

