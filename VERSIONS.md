# Pinned versions

Pinned on 2026-11-22. Change only on the instructor's instruction (CLAUDE.md §2).

## Core stack

| Component | Version | Released | How it was confirmed |
|---|---|---|---|
| Java | 21 (LTS) | — | Built and run on Oracle JDK 21.0.12.1 |
| Spring AI | 2.1.0 | 2026-11-19 | Listed as "Stable" in the version switcher of the Spring AI reference; latest non-milestone `spring-ai-bom` on Maven Central |
| MCP Java SDK | 2.2.0 | 2026-11-13 | The version `spring-ai-mcp` 2.1.0 depends on (`io.modelcontextprotocol.sdk:mcp`); also the release marked "Latest" on the SDK's GitHub releases page |
| Spring Boot | 4.2.0 | 2026-11-19 | The version the Spring AI 2.1.0 auto-configuration modules are built against |
| Spring Framework | 7.1.0 | — | Managed by Spring Boot 4.2.0; matches what Spring AI 2.1.0 depends on |
| Maven | 3.10.2 | — | Latest 3.x on Maven Central; run through the Maven Wrapper, never a local install |
| Maven Wrapper | 3.3.4 | 2025-09-11 | Latest `maven-wrapper-distribution` on Maven Central |

The MCP Java SDK version is never declared in this repository's POMs. It arrives
through the Spring AI BOM, so the two cannot drift apart.

MCP SDK 2.2.0 adds support for the 2026-07-28 revision of the MCP specification
(SDK release notes).

## Sources

- Spring AI reference: https://docs.spring.io/spring-ai/reference/
- Spring AI MCP overview: https://docs.spring.io/spring-ai/reference/api/mcp/mcp-overview.html
- MCP Java SDK releases: https://github.com/modelcontextprotocol/java-sdk/releases
- Maven Central: `org.springframework.ai:spring-ai-bom`, `io.modelcontextprotocol.sdk:mcp-bom`,
  `org.springframework.boot:spring-boot-starter-parent`

## Known gaps in the documentation on the pin date

- The Getting Started page still shows `2.0.0` in its BOM snippet and says
  "Spring AI 2.0.x supports Spring Boot 4.0.x and 4.1.x". It has no sentence for
  2.1.0. The Spring Boot 4.2.0 pin comes from the published 2.1.0 POMs.
- The MCP overview page says "Spring AI 2.0 requires MCP Java SDK 1.0.0". That
  sentence describes 2.0, not 2.1.0. The 2.1.0 POM depends on SDK 2.2.0.

## Model

Pinned on 2026-11-23, replacing `gpt-5-mini`, which the provider shuts down on 2026-12-11.

| Item | Value | How it was confirmed |
|---|---|---|
| Provider | OpenAI, through `spring-ai-starter-model-openai` | Instructor's decision |
| Endpoint | Responses API: `spring.ai.openai.chat.api=responses` | Current models reject function tools on Chat Completions unless reasoning is off (tested 2026-11-22); Spring AI 2.1.0 ships `OpenAiResponsesChatModel` |
| Chat model | `gpt-6-luna` | Instructor's decision. Listed by the provider as its model for cost-sensitive, high-volume work |
| Price, per 1M tokens | input $0.10, cached input $0.01, output $0.50 | Provider's pricing page, read 2026-11-22. Prices change: check before quoting |
| Limits | 1.05M context window, 128K max output tokens | Provider's model list, read 2026-11-22 |
| OpenAI Java SDK | 4.101.0 | Arrives through the Spring AI BOM; never declared here |
| Embedding model | `text-embedding-3-small`, vectors of 1,536 numbers | Used since s08 for the policy documents (`spring.ai.openai.embedding.model`). A change of model means a new ingestion, a new retrieval sheet and a new evaluation |
| Judge model (s09) | the chat model above | The judge of the evaluation is the same model as the one it judges. It was measured against answers that a person labelled; from section 9 the results are in `docs/eval/README.md` |

## Container images (s00)

| Image | Tag | Used for |
|---|---|---|
| `pgvector/pgvector` | `0.8.1-pg17` | PostgreSQL 17 with pgvector; Compose and Testcontainers |
| `rabbitmq` | `4.2-management` | Broker |
| `eclipse-temurin` | `21-jre` | Runtime for the three inherited services |

## The pipeline (s10)

Pinned on 2026-11-24. None of this is needed to build or run the capstone; it is the optional
forge of `ci/forge` and the two workflows in `.github/workflows`.

| Piece | Version | How it was confirmed |
|---|---|---|
| Forge: `docker.gitea.com/gitea` | `28.4.0` | The release in the forge's installation guide on the pin date; run in this course |
| Runner: `gitea/runner` | `5-dind` (reported itself as v5.4.1) | The tag the runner's Docker guide recommends |
| Job image | `docker.gitea.com/runner-images:ubuntu-latest` | The runner's default label for `ubuntu-latest` |
| `actions/checkout`, `actions/setup-java` | `v5` | Run on the forge above. `setup-java@v4` printed a deprecation warning |
| Maven Surefire | 3.6.1 | Managed by Spring Boot 4.2.0. Its `rerunFailingTestsCount` is shown in lecture 10.5, and is not switched on |

## MCP (s11)

Pinned on 2026-11-25.

| Item | Value | How it was confirmed |
|---|---|---|
| Revision of the protocol the tools server speaks | 2026-07-28, with `spring.ai.mcp.server.protocol=MODERN` | The revision the specification names as current, read 2026-11-25; run in lecture 11.5 |
| Earlier revisions | 2025-11-25 and older open with a handshake: `STREAMABLE`, `STATELESS` and `SSE` in Spring AI 2.1.0 | Run in lectures 11.3 and 11.4. A client of one generation cannot talk to a server of the other |
| With no `protocol` property | Spring AI 2.1.0 starts `SSE`, the oldest transport | Seen on a server started without the property; the reference lists `STREAMABLE` in one place and `SSE` in another |
| Stability | The SDK's notes for 2.2.0 say its API for the 2026-07-28 revision "may still change in minor releases until 3.0" | MCP Java SDK release notes |

## Orchestration (s14)

Checked on 2026-11-27. Nothing was added to a POM in this section.

| Item | Value | How it was confirmed |
|---|---|---|
| An orchestration or graph engine in Spring AI | None in 2.1.0 | The reference documentation of 2.1.0. Its page "Building Effective Agents" shows chain, parallelisation, routing, orchestrator-workers and evaluator-optimiser as plain Java over `ChatClient` |
| Spring AI's own tool loop | `ToolCallingAdvisor` and `DefaultToolCallingManager` | The tool calls of one reply run one after the other: a `for` loop in `DefaultToolCallingManager` (sources jar of `spring-ai-model` 2.1.0), and measured in lecture 14.10 |
| Virtual threads | Java 21, `Executors.newVirtualThreadPerTaskExecutor()` | A virtual thread that waits inside `synchronized` keeps its carrier thread on Java 21: seen with `-Djdk.tracePinnedThreads=short` in lecture 14.6. `StructuredTaskScope` is a preview API in Java 21 and is not used |
| Streaming to the app | `SseEmitter` of Spring MVC | Comes with Spring Boot 4.2.0. Run in lecture 14.8 |

## Security (s13)

Pinned on 2026-11-27. Nothing here has a version of its own in this repository's POMs.

| Item | Value | How it was confirmed |
|---|---|---|
| Spring Security | 7.2.0 | Managed by Spring Boot 4.2.0 |
| Resource server | `spring-boot-starter-security-oauth2-resource-server` | The starter's name in Spring Boot 4.2.0. With it and an issuer, a request without a token gets 401 and `WWW-Authenticate: Bearer resource_metadata=...` (RFC 9728) with no code of ours: run in lecture 13.2 |
| Authorization server | `spring-boot-starter-security-oauth2-authorization-server` | Part of Spring Security since 7.0. Run in lecture 13.2. It ignores the `resource` parameter (RFC 8707) until a token customizer reads it: lecture 13.3 |
| Authorization in MCP | Revision 2026-07-28: OAuth 2.1, protected resource metadata, resource indicators, audience validation | The specification's pages on authorization, read 2026-11-27 |
| Hosts without a person | The client credentials grant, which the specification lists as an extension | The page on authorization extensions, read 2026-11-27 |
| Not used | `org.springaicommunity:mcp-security` 0.1.14 | The Spring AI reference points to it and says it is not endorsed. Its README says that 0.1.x works with Spring AI 2.0.x and lists the older transports, not `MODERN` |

## Things that differ from older Spring Boot habits

- The web starter is `spring-boot-starter-webmvc`.
- RabbitMQ is `spring-boot-starter-rabbitmq`. In Spring Boot 4.2.0,
  `spring-boot-starter-amqp` brings the AMQP 1.0 client and has no `RabbitTemplate`.
- Testcontainers is 2.0.5: artefacts are `testcontainers-postgresql` and
  `testcontainers-junit-jupiter`; the class is `org.testcontainers.postgresql.PostgreSQLContainer`.
- JSON is Jackson 3 (`tools.jackson.*`).

## Added as sections first use them

Resilience4j, Testcontainers, LangChain4j (s16), Spring
Integration, Apache Camel and Spring Batch (s20) are pinned here in the section
that introduces them.

## Human approval and durable runs (s15)

Checked on 2026-11-27. Nothing was added to a POM in this section.

| Item | Value | How it was confirmed |
|---|---|---|
| Asking a person before a tool runs, in Spring AI | Tool-call confirmation in 2.1.0: `@Tool(requiresConfirmation = true)`, `ToolCallConfirmationPolicy`, `ToolCallDecisions`, and `ToolCallingManager.executeToolCalls(prompt, reply, decisions)` | The reference page "Tool Call Confirmation" of 2.1.0. The adviser's assistant has used it since section 4 |
| What the framework keeps while a call waits | Nothing. The application stores the paused reply and makes going on safe to repeat | The same page. It also says that no chat memory repository keeps the parts of a message yet, so a reply that is stored through one loses the provider's reasoning item |
| Durable runs, checkpoints, resuming a run | Nothing by those names in the reference of 2.1.0 | The navigation of the reference, searched on the date above |
| The run of this course while it waits | One column of text in PostgreSQL, written by `RunState.saved()` with a format number | Lecture 15.4 |
| One decision out of two | `UPDATE ... WHERE status = 'WAITING'`: under Read Committed the second statement waits, reads the row again and changes nothing | PostgreSQL 17, "Transaction Isolation"; run against PostgreSQL in `CreditsOnPostgresTest` |
| One credit for one reference | `INSERT ... ON CONFLICT (ref) DO NOTHING` with a unique index | PostgreSQL 17, `INSERT`; run in `BillingControllerTest` with twenty callers |
| Transactions | `TransactionTemplate` over the transaction manager that Spring Boot 4.2.0 configures for a `DataSource` | Run in lecture 15.8 |

## Advisers log in (s15, lecture 15.10)

Checked on 2026-11-30. One starter added to the assistant's POM, with no version of its own:
`spring-boot-starter-security-oauth2-resource-server`, as in the tools server since section 13.

| Item | Value | How it was confirmed |
|---|---|---|
| A person's login at the authorization server | The device authorization grant (RFC 8628) of the authorization server in Spring Security 7.2.0; its two endpoints are off until the configurer asks for them | The reference pages "Configuration Model" and "Protocol Endpoints"; `TokensTest`. Tried: with the two configurer calls removed, 5 of the 14 tests it had then failed |
| No password grant | The grants listed for the authorization server are authorization code, refresh token, client credentials, device code and token exchange | The same pages |
| A public client for the device grant | Not out of the box: the converter for public clients asks for a PKCE `code_verifier`, so the advisers' screen is a client with a secret | The class `PublicClientAuthenticationConverter` in the pinned jar |
| Every test of every module on the branch where lecture 15.10 ends | Pass, with the security filter chain in front of the assistant | `./mvnw -q verify` on `s15-l10-done`, exit 0, nothing printed |
| The issuer, with a key set of the tests' own | With `jwk-set-uri` and `issuer-uri` both set, Spring Boot 4.2.0 takes the keys from the key set and still checks `iss` | `WhoDecidesTest`: a token signed with the trusted key that says it comes from `http://localhost:9001` gets 401 |
| Required audience of a token | `spring.security.oauth2.resourceserver.jwt.audiences` | The Spring Boot 4.2.0 reference, "OAuth2" |

## A second framework (s16)

Pinned on 2026-11-27. LangChain4j is used in section 16 only, in `nimbus-assistant`, beside Spring AI.

| Item | Value | How it was confirmed |
|---|---|---|
| LangChain4j | 1.24.1 (`langchain4j`, `langchain4j-open-ai`) | The newest release on Maven Central on the pin date (published 2026-11-26); 1.24.0 is the release marked "Latest" on the project's releases page |
| Its agents module | `langchain4j-agentic` 1.24.1-beta34 | Published with every release under a beta version of its own. The documentation says that the whole module is experimental and may change; the release notes call it "Agentic (beta)" |
| The model, from LangChain4j | `OpenAiResponsesChatModel` of `langchain4j-open-ai`, on the Responses API, with `gpt-6-luna` | The documentation marks the class as experimental. Run in section 16: tool calling and structured output both work with the pinned model |
| HTTP client of `langchain4j-open-ai` | The JDK's `java.net.http.HttpClient` (`langchain4j-http-client-jdk`) | The dependency tree of `nimbus-assistant` |
| A second beta module | `langchain4j-reactive-streaming` 1.24.1-beta34, brought by `langchain4j-open-ai`, not used by our code | The dependency tree of `nimbus-assistant` |
| Spring Boot starters of LangChain4j | Not used | The documentation names `langchain4j-spring-boot4-starter` for Spring Boot 4.0 and later, at 1.24.1-beta34. This service builds the model and the agents in its own code |
| Jackson | LangChain4j 1.24.1 uses Jackson 2 (`com.fasterxml.jackson`), built against 2.23. Spring Boot 4.2.0 manages Jackson 2 at 2.21.8, and that is the version on the classpath | The dependency tree of `nimbus-assistant`. Spring's own JSON is Jackson 3 (`tools.jackson`), in other packages, so both are on the classpath |
| Its MCP client | `langchain4j-mcp` 1.24.1-beta34, not used | The documentation says that it speaks the 2026-07-28 revision and the one before. The designs of section 16 reach the tools server through this service's own client, so that they differ in the orchestration and in nothing else |
| Several agents in Spring AI | No type for an agent, a supervisor or a specialist in 2.1.0 | The reference documentation of 2.1.0: "Building Effective Agents" shows an orchestrator with workers as example code from another repository. A specialist is built as a tool whose code calls a `ChatClient` |

Sources: https://docs.langchain4j.dev/tutorials/agents, https://docs.langchain4j.dev/integrations/language-models/open-ai,
https://docs.langchain4j.dev/tutorials/spring-boot-integration, https://docs.langchain4j.dev/tutorials/mcp,
https://github.com/langchain4j/langchain4j/releases, Maven Central `dev.langchain4j:langchain4j-bom`.

## Reliability engineering (s17)

Checked on 2026-12-01. Two modules added to the assistant's POM, with their version: Resilience4j is not
managed by Spring Boot 4.2.0.

| Item | Value | How it was confirmed |
|---|---|---|
| Resilience4j | 2.4.0 (2026-03-14), the modules `resilience4j-retry` and `resilience4j-circuitbreaker`, used in plain code | Maven Central (`resilience4j-bom`, latest 2.4.0); the release notes of v2.4.0 ("Add support for Spring Boot 4"); the reference pages "Retry" and "CircuitBreaker" |
| Why not its Spring Boot 4 starter | 2.4.0 ships `resilience4j-spring-boot4` (built against Boot 4.0.0), but the reference has guides for Spring Boot 2 and 3 only, and says that an order of aspects other than its own needs the functional style | The reference's index, checked on the date above |
| Order of retry and circuit breaker | The retry outside, the breaker inside, written in code (`PatientWriter`) | Lecture 17.5; `BreakerTest` |
| Defaults of a circuit breaker | A window of 100 calls, at least 100 calls before it judges, 50 %, 60 s open; open becomes half open on the next call unless the automatic transition is on | The reference page "CircuitBreaker"; the builder in the 2.4.0 jar has `clock(Clock)` |
| Retry in the Spring Framework | `@Retryable` and `RetryTemplate` in the core since 7.0; no circuit breaker | The reference of 7.1.0, "Resilience Features" |
| Publisher confirms | `spring.rabbitmq.publisher-confirm-type=simple`, `RabbitTemplate.invoke(...)` with `waitForConfirmsOrDie(timeout)` | Spring AMQP 4.2.0 reference, "Scoped Operations"; Spring Boot 4.2.0 properties |
| A partial unique index | PostgreSQL 17 only. H2 2.5.252 has none (a syntax error), so it lives in `schema-postgresql.sql`, named after `schema.sql` in `spring.sql.init.schema-locations`: Spring Boot's default runs the platform's file first | Tried in H2; `SettingsCreator` in the spring-boot-sql 4.2.0 jar |
| `FOR UPDATE SKIP LOCKED` | PostgreSQL 17 and H2 2.5.252 both accept it | Run in both |
| Idempotency-Key | An IETF draft, `draft-ietf-httpapi-idempotency-key-header-09` (2026-11-21): 409 for a request that is still running, 422 for a key used with another request | The draft's text |

## Legacy systems (s18)

Checked on 2026-11-27. Nothing here has a version of its own in this repository's POMs.

| Item | Value | How it was confirmed |
|---|---|---|
| Spring Web Services | 5.1.0, through `spring-boot-starter-webservices` | Managed by Spring Boot 4.2.0. The Spring Boot reference names the starter and the `WebServiceTemplateBuilder` that it configures |
| SOAP client | `WebServiceTemplate`, SOAP 1.1, sent with the JDK's HTTP client | Run in lecture 18.2: the request's `User-Agent` is `Java-http-client` |
| Java objects to XML | `Jaxb2Marshaller` of `spring-oxm` 7.1.0 with `org.glassfish.jaxb:jaxb-runtime` 4.0.9 and `jakarta.xml.bind` annotations | Managed by Spring Boot 4.2.0. Run in lecture 18.2 |
| Time limits of the SOAP client | None of its own. A `WebServiceTemplate` from Spring Boot's builder takes `spring.http.clients.connect-timeout` and `read-timeout` | Seen in lecture 18.2. The Spring Boot reference shows `WebServiceMessageSenderFactory.http(HttpClientSettings)` for limits of its own |
| A SOAP fault on the client | `SoapFaultClientException`. As the template comes, only an answer with HTTP 500 is looked at for a fault; `setCheckConnectionForError(false)` with `setCheckConnectionForFault(false)` reads every answer | `FaultsAndStatusTest`, and lecture 18.4. The client chapter of the reference of Spring Web Services 5.1.0 does not describe it |
| The old database | `spring-boot-starter-jdbc` with `JdbcClient`, and the PostgreSQL driver | Managed by Spring Boot 4.2.0. `spring.datasource.hikari.connection-timeout` is in milliseconds and defaults to thirty seconds: lecture 18.6 |
| Comparing XML in the probe | XMLUnit 2.14.0 (`DiffBuilder`), from `spring-boot-starter-test` | Managed by Spring Boot 4.2.0. Run in lecture 18.7 |
| A DOCTYPE in an answer | Refused: the answer is not read, and an entity that names a file is not followed (no XXE) | `ErrorMappingTest`, run on 2026-12-03 |
| Not used | Apache CXF, and code generated from a WSDL | The provisioning platform has no WSDL |

## Brokers and events (s19)

Checked on 2026-11-27. The versions are the ones Spring Boot 4.2.0 manages; none is declared in a POM here.

| Item | Value | How it was confirmed |
|---|---|---|
| RabbitMQ server | 4.2.9, image `rabbitmq:4.2-management` | `rabbitmqctl version` in the running container |
| Spring AMQP | 4.2.0 | Managed by Spring Boot 4.2.0; the version the reference lists as stable |
| Quorum queues | Delivery limit 20 by default since RabbitMQ 4.0; over the limit a message is dead-lettered, or dropped without a dead-letter exchange; header `x-delivery-count` | RabbitMQ 4.2 documentation on quorum queues; run in lecture 19.3 with a limit of 5 |
| RabbitMQ 4.3 (named, not used) | From 4.3 a quorum queue counts only rejected deliveries toward the limit, not nacked ones; Spring AMQP 4.2 rejects a failed message when it holds only that one, and nacks when it settles several | RabbitMQ 4.3 documentation on negative acknowledgements and its release post; `BlockingQueueConsumer` in the `spring-rabbit` 4.2.0 jar. Named in lecture 19.3 so that an upgrade is checked |
| Classic queues | No delivery limit: a message that fails every time is delivered again for ever | RabbitMQ documentation on classic queues; run in lecture 19.3 |
| Listener defaults | Acknowledge mode AUTO; prefetch 250; a listener that throws has its message requeued, except for a message that cannot be converted | Spring AMQP reference (container attributes, exception handling); run in lectures 19.2 and 19.3 |
| JSON | `JacksonJsonMessageConverter` (Jackson 3) in `org.springframework.amqp.support.converter` | Spring AMQP reference on message converters |
| Testcontainers module | `testcontainers-rabbitmq` 2.0.5, `org.testcontainers.rabbitmq.RabbitMQContainer` | Built and run |
| Spring for Apache Kafka | 4.2.0, `spring-boot-starter-kafka` | Managed by Spring Boot 4.2.0; run in lecture 19.9 |
| Kafka client | 4.4.0 | Managed by Spring Boot 4.2.0 |
| Kafka broker | image `apache/kafka:4.4.0`, one KRaft node | The image the Kafka quickstart names; `docker-compose.brokers.yml` |
| Kafka error handling | `DefaultErrorHandler` tries a record 10 times, then logs it and goes on; `DeadLetterPublishingRecoverer` writes to `<topic>-dlt` | Spring for Apache Kafka reference; run in lecture 19.9 |
| ActiveMQ Artemis | 2.57.0, client `artemis-jakarta-client`, `spring-boot-starter-artemis`; image `apache/artemis:2.57.0` | Managed by Spring Boot 4.2.0; the image the Artemis manual names |
| Artemis redelivery | 10 deliveries, no delay, then the address `DLQ` | Artemis manual (undelivered messages); the image's `broker.xml`; run in lecture 19.10 |
| Provider limits for `gpt-6-luna` | Per organisation and project. Lowest paid tier: 5,000 requests and 2,000,000 tokens a minute | The provider's rate-limits page and model page, read 2026-11-27. Limits change: check before quoting |

## Integration frameworks (s20)

Checked on 2026-11-30. Camel is the one library of this course with versions that Spring Boot does
not manage: its own BOM is imported in `nimbus-integration/pom.xml` and nowhere else.

| Item | Value | How it was confirmed |
|---|---|---|
| Apache Camel | 4.22.3, through `camel-spring-boot-bom` | The release marked LTS on the Camel download page on the date above (end of life Aug 2027). 4.23.0 is newer and not LTS |
| What Camel 4.22.3 was built against | Spring Boot 4.1.3, Spring Framework 7.0.11 | `camel-parent-4.22.3.pom` (`spring-boot-version`, `spring-version`) and the release notes ("Upgrade to SB 4.1.3"). No Camel page lists Spring Boot 4.2. This course runs Camel on Spring Boot 4.2.0, whose versions of Spring win; every test of the module passes on it |
| Spring Integration | 7.2.0 | Managed by Spring Boot 4.2.0. Its "What's new" pages for 7.0, 7.1 and 7.2 have nothing on AI: an agent step is a `handle(...)` that calls a service |
| Spring Batch | 6.1.0 | Managed by Spring Boot 4.2.0. The chunk step of 6.0 (`ChunkOrientedStep`, from `StepBuilder.chunk(int)`); a skippable write error scans the chunk and calls the processor again for each item unless `processorNonTransactional()`: run in lecture 20.6 |
| Spring AMQP | 4.2.0 | Managed by Spring Boot 4.2.0. Camel's `camel-spring-rabbitmq` uses it as well |
| Apache HttpClient | 5.6.5 | Comes with `camel-http`. It sends a request again by itself once, a second later, after an answer of 503 or 429, a POST too: seen in lecture 20.4. `camel.component.http.automatic-retries-disabled=true` turns it off |
| Not used: `camel-spring-ai-chat` | 4.22.3, built on Spring AI 2.0.3 | Its POM on Maven Central. The course pins Spring AI 2.1.0: the agent stays in the assistant, and the routes call it over HTTP |
| Testcontainers | `testcontainers-rabbitmq`, `testcontainers-postgresql` 2.0.5 | Managed by Spring Boot 4.2.0. The broker and the database for the tests of `nimbus-integration` |
## Security architecture (s22)

Checked on 2026-11-30. Two starters were added; both are managed by Spring Boot 4.2.0, so no version
is written in a POM.

| Item | Value | How it was confirmed |
|---|---|---|
| Billing checks a token for a credit | `spring-boot-starter-security-oauth2-resource-server` (Spring Security 7.2.0) | Its reference, "Specifying the Authorization Server JWK Set Uri Directly": with `jwk-set-uri` and `issuer-uri` both set, nothing is fetched at start and the issuer is still checked |
| The tools server asks for a token of its own | `spring-boot-starter-security-oauth2-client` (Spring Security 7.2.0): `OAuth2ClientHttpRequestInterceptor` on a `RestClient`, `RequestAttributeClientRegistrationIdResolver.clientRegistrationId(..)`, `RestClientClientCredentialsTokenResponseClient` | The reference page "Authorized Client Features" of 7.2.0, and the classes in the jar |
| Where the JVM connects | `java.net.ProxySelector.setDefault(..)`; the JDK's HTTP client reads it when a client is built, and it is asked for `socket://host:port` before a plain socket connects | The Java 21 API documentation of `HttpClient.Builder.proxy` and `ProxySelector`; run in `EgressTest` |
| The provider's HTTP client | OkHttp, which asks `ProxySelector.getDefault()` when no proxy is set | OkHttp's source of `OkHttpClient.Builder.proxySelector`; the provider's Java SDK uses OkHttp by default |
| A network with no way out | Docker Compose `internal: true` | The Compose file reference, "networks"; run in lecture 22.7 |
| Lists the threats are mapped to | OWASP Top 10 for LLM Applications, 2026 edition (published 2026-08-04), and the OWASP Top 10 for Agentic Applications for 2026 | genai.owasp.org, read on the date above |
| MCP's security advice | "Security Best Practices" of the 2026-07-28 revision: SSRF, scope minimisation | modelcontextprotocol.io, read on the date above |


## Observability and cost (s23)

Checked on 2026-12-02. Everything on the Java side is managed by Spring Boot 4.2.0; nothing has a
version of its own in our POMs.

| Item | Value | How it was confirmed |
|---|---|---|
| Meters | Micrometer 1.18.0, `spring-boot-starter-actuator`, `micrometer-registry-prometheus` (Prometheus client 1.10.0) | Managed by Spring Boot 4.2.0 (its BOM); `/actuator/prometheus` on the management port, run in lecture 23.2 |
| Traces | `spring-boot-starter-opentelemetry`: Micrometer Tracing 1.8.0 with its OpenTelemetry bridge, OpenTelemetry SDK 1.68.0, OTLP over HTTP | The Spring Boot reference, "Tracing": the starter for OpenTelemetry with OTLP. Property names read from the configuration metadata in the 4.2.0 jars: `management.tracing.sampling.probability` (default 0.1), `management.opentelemetry.tracing.export.otlp.endpoint` (no default), `management.tracing.export.enabled` |
| Model calls as observations | Spring AI 2.1.0 observes its own chat model as `gen_ai.client.operation` and counts `gen_ai.client.token.usage` as input, output and total. It has no cost, no reasoning tokens and no cache tokens on a meter, and does not observe a call that does not go through it | The Spring AI reference, "Observability", 2.1.0; the sources jar of `spring-ai-openai` 2.1.0 (`ResponsesItemMapper.toUsage`) |
| Answers kept in memory | Caffeine 3.3.1 | Managed by Spring Boot 4.2.0 |
| Collector | `otel/opentelemetry-collector-contrib:0.166.0` (its `tail_sampling` processor) | Release of 2026-11-24 on GitHub; pulled and its configuration validated with the image's `validate` command |
| Trace store and screen | `jaegertracing/jaeger:2.23.0`, in memory | Release of 2026-11-05; without `--config` the image starts its all-in-one configuration with OTLP |
| Meter store and alert rules | `prom/prometheus:v3.16.0`, with `promtool` in the image | Release of 2026-11-04 (v3.17.0 was a release candidate on 2026-12-02) |
| Dashboard | `grafana/grafana:13.3.2` | Release of 2026-11-24 |
| Prices of `gpt-6-luna`, per 1M tokens | input $0.10, cached input $0.01, cache write $0.125 (30 minutes) or $0.25 (12 hours), output $0.50; flex and batch half, fast twice | The provider's pricing page and model page, read 2026-12-02. In `nimbus.prices.*` with that date |
| Prompt caching | On by default from 1,024 input tokens. A write is charged at 1.25 times the input price instead of the input price; a read at a tenth. `prompt_cache_options.mode=explicit` with no breakpoint means no write and no read | The provider's guide "Prompt caching" and the reference of `POST /responses`, read 2026-12-02 |
| Reasoning effort of `gpt-6-luna` | none, low, medium (the default), high, xhigh, max; reasoning tokens are billed as output | The provider's model page and its guide on reasoning, read 2026-12-02 |
## Deployment and release (s24)

Checked on 2026-12-02. Two dependencies of the assistant's POM, with no version of their own (Spring
Boot 4.2.0 manages them): `spring-boot-starter-actuator`, `micrometer-registry-prometheus` (1.18.0).
One of Spring AI 2.1.0, without its starter: `spring-ai-ollama`. Tools outside the repository are
not installed by the course; their versions are what the section was recorded with.

| Item | Value | How it was confirmed |
|---|---|---|
| The image | `eclipse-temurin:21-jre`, two stages, `java -Djarmode=tools -jar application.jar extract --layers`; without `--launcher` the loader layer is empty, so only `dependencies` and `application` are copied | The Spring Boot 4.2.0 reference, "Efficient Container Images" and "Dockerfiles". Its AOT cache needs Java 25 or later; this course stays on 21 |
| Probes on the main port | `management.endpoint.health.probes.add-additional-paths=true` gives `/livez` and `/readyz` | The Spring Boot 4.2.0 reference, "Kubernetes Probes". Liveness and readiness have no external checks unless they are added to their groups |
| kind | v0.33.0, `kind-windows-amd64`, checksum checked against the release's `.sha256sum` | kind.sigs.k8s.io, "Quick Start", and the project's releases page |
| The cluster's node | `kindest/node:v1.37.0` (`sha256:a1ed56cfb0e7b93589bdf97c8cd566405a265939e3620fc4f5de89adff580ae5`) | The image list of the kind v0.33.0 release |
| kubectl | v1.36.1, the one Docker Desktop ships | `kubectl version --client`; one minor version from the cluster is supported |
| A pause before a pod stops | `lifecycle.preStop.sleep.seconds` | Kubernetes documentation: the feature gate `PodLifecycleSleepAction` is stable since 1.34; the Pod API reference, `SleepAction` |
| Secrets | Stored unencrypted in the cluster's database by default; base64 is an encoding | Kubernetes documentation, "Secrets". That a changed Secret does not reach a running pod's environment was measured in lecture 24.4 |
| Rolling updates | `maxUnavailable` and `maxSurge` default to 25 %; `rollout undo` goes back to the previous pod template | Kubernetes documentation, "Deployments" |
| The provider's client | Spring AI 2.1.0 gives it a timeout of 60 seconds unless `spring.ai.openai.timeout` is set (we set 10 s); openai-java 4.101.0 on its own: 1 minute to connect, 10 minutes for a request | `DEFAULT_TIMEOUT` in `AbstractOpenAiProperties` (Spring AI's OpenAI auto-configuration) and `com.openai.core.Timeout`, both read in the pinned jars; the 60 seconds were measured with a provider that never answers |
| The local model's server | Ollama 0.24.0 on the recording machine (0.40.19 was the newest release on the check date) | `ollama --version`. The API used, `/api/chat` with a JSON schema in `format`, is in both |
| Local models | `mistral:7b-instruct-q4_K_M` (4.4 GB) and `llama3.2:3b-instruct-q4_K_M` (2.0 GB), already on the machine | `ollama list`. `qwen2.5:14b-instruct-q4_K_M` was there too, and failed to load on the shared graphics card |

Sources: https://docs.spring.io/spring-boot/reference/packaging/container-images/,
https://docs.spring.io/spring-boot/reference/actuator/endpoints.html, https://kind.sigs.k8s.io/docs/user/quick-start/,
https://kubernetes.io/docs/concepts/configuration/secret/, https://kubernetes.io/docs/concepts/workloads/controllers/deployment/,
https://kubernetes.io/docs/concepts/containers/container-lifecycle-hooks/, https://docs.ollama.com/api.
## Decisions that a machine checks (s26)

Pinned on 2026-12-02. One test dependency of `nimbus-assistant`, for the rules of section 26 that
say which classes may use which.

| Item | Value | How it was confirmed |
|---|---|---|
| ArchUnit | 1.5.1 (`com.tngtech.archunit:archunit`, the core library, test scope) | The newest release on Maven Central on the pin date (`maven-metadata.xml`, updated 2026-09-25) and the release marked newest on the project's releases page (published 2026-09-25: two bug fixes on top of 1.5.0) |
| Why the core library and not `archunit-junit5` | The rules are called from ordinary JUnit tests with `ArchRule.check(...)`, so they do not depend on which JUnit the build runs (Spring Boot 4.2.0 manages JUnit 6.1.3) | ArchUnit 1.5.0's release notes add a separate `archunit-junit6`; the core library works with either |
| Class files of Java 21 | Read by ArchUnit 1.5.1 | Its release notes list support up to class file version 71 (Java 27); `BoardRulesTest` imports the assistant's classes |

Sources: https://github.com/TNG/ArchUnit/releases, Maven Central `com.tngtech.archunit:archunit`.
