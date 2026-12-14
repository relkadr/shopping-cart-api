# AI Usage

This document records how I used AI tools while completing the Trackunit technical assessment (a Java shopping cart API with event emission, built within 90 minutes). It covers what the tools recommended, what I accepted, modified, rejected or deferred, and why.

It will be updated after each implementation stage.

**Current stage:** architecture agreed; data layer implemented and tested. The service layer, REST API, event publishing logic and frontend are **not yet implemented**.

---

## Tools Used

| Tool | What I used it for |
|---|---|
| **ChatGPT** | Analysing the requirements, planning the architecture, explaining technical concepts, evaluating alternatives and reviewing implementation summaries. |
| **Claude Code** (Claude Opus 5.5, in the terminal against this repository) | Reviewing the architecture, implementation, debugging and automated testing. |

---

## Development Approach

- **I designed first and asked for criticism second.** I wrote my own proposed architecture and business rules, then asked Claude Code to review it critically and not simply agree with it.
- **I decided explicitly.** I sorted every recommendation into Accepted, Modified, Rejected or Deferred before any code was written.
- **I built in small steps.** I asked for one layer at a time and told the AI not to go beyond it. The data layer was implemented first, and nothing else.
- **I approved changes by hand.** File edits and commands run in Claude Code needed my approval. I review the generated code before starting the next stage.
- **I verified the results myself.** I run `./mvnw test` after each stage and record the actual results, not expected ones.
- **The constraints decided.** I judged recommendations against the stated requirements and the 90-minute limit. Ideas that were valid but out of scope were deferred, not implemented.

---

## Architecture Decision Log

"Status" separates what is already in the code from what is only planned.

| # | Recommendation / topic | Decision | Reasoning | Status |
|---|---|---|---|---|
| 1 | Persist data in a **file-based H2** database instead of an external database server. *(My proposal; the AI review agreed, noting that H2 defaults to in-memory unless a file URL is configured.)* | Accepted | Satisfies "persist the data" with no infrastructure, and the application runs with a single command. | Implemented |
| 2 | **Avoid Docker, Kafka and RabbitMQ.** *(My proposal; the AI review agreed for this scope and named Kafka/CDC as the production path.)* | Accepted | Keeps the solution easy to run locally and focused on the requirements. Broker-based delivery is something to discuss in the interview, not something to build. | Applied (no such dependencies) |
| 3 | **Save each cart change and its event in the same database transaction**, and expose a polling API (`GET /api/events?afterId=`) for downstream consumers. *(My proposal; the AI review confirmed this avoids the dual-write problem and lets each consumer track its own position.)* | Modified | The AI called this a "transactional outbox". I describe it as a **durable transactional event feed**, because there is no relay or broker, so it is not a complete outbox. | Event table and repository implemented; transactional writes and the API endpoint planned |
| 4 | **Serialize cart writes.** The AI pointed out that auto-increment IDs are assigned at insert, not at commit. Under concurrent writes, a consumer polling with `afterId` could skip an event (a cursor gap), and concurrent quantity updates could be lost. The AI suggested a pessimistic row lock or optimistic `@Version` with retry. | Modified | I accepted the problem but chose a simpler fix: a single-instance Java lock that covers the whole transaction **including the commit**, probably using `TransactionTemplate`. This is enough for one instance; I know it does not work across multiple instances. | Planned (service layer) |
| 5 | Give each event a **UUID** that consumers can use to deduplicate. | Modified | The persistent numeric event ID is already unique and ordered, so it serves as both the cursor and the deduplication key. A second identifier adds no value at this scale. | Implemented (numeric ID) |
| 6 | Store the event payload as a **JSON column**. | Rejected | I use **typed columns** instead. They are easier to query, validated by the database, and fit a small fixed set of event types. | Implemented (typed columns) |
| 7 | Include **`newQuantity`, `unitPrice` and `schemaVersion`** in events, alongside a signed quantity change. | Accepted | Consumers can act on an event without rebuilding cart state, and `schemaVersion` allows the event format to change later. | Implemented in the entity |
| 8 | **Paginate the events feed** with `afterId` and `limit` (default 100, maximum 1000). | Accepted | Responses stay bounded however much history accumulates. | Repository query implemented; default and maximum to be enforced in the API layer |
| 9 | Add **stub payment and analytics consumers** with an after-commit relay to show push-style delivery. | Deferred | Not required within the time limit. The polling feed already lets any number of consumers read events independently. | Not implemented |
| 10 | Use **`ProblemDetail`** (RFC 9457) for API errors, and return DTO records instead of JPA entities. | Accepted | A standard error format, and entities stay out of the API contract. | Planned (API layer) |
| 11 | Keep the **frontend minimal and optional**, built last. | Accepted | It demonstrates the API and real backend events, but it is not a requirement, so it comes after the backend is complete and tested. | Planned |

### Related business-rule decisions

| Recommendation / topic | Decision | Reasoning | Status |
|---|---|---|---|
| Support multiple carts. | Modified | One default cart with `cartId = 1`. Events carry a `cartId` so multiple carts are easier to add later. | Partly implemented (`cartId` on events) |
| Delete by `productId`. | Rejected | I kept `DELETE /api/cart/items/{id}` using the generated cart item ID, which is the resource's own identifier. | Planned |
| For a nonexistent item, either 404 or an idempotent 204. | Modified | I chose **404**, so the client learns the item did not exist. | Planned |
| Re-adding a product with a different name or price: keep the stored values, or return 409. | Modified | I chose **409 Conflict**, rejecting the mismatch explicitly instead of hiding it. | Planned |
| Flyway migrations, authentication, multiple carts, product catalog, payment processing. | Deferred | Outside the assessment scope; to be discussed as improvements. | Not implemented |

---

## Implementation Decisions (data layer)

These come from the completed data layer, which Claude Code implemented under my instructions and constraints: no Lombok, no extra dependencies, and no foreign keys from events to items.

| Decision | Reasoning |
|---|---|
| **Package-by-feature organization** (`cart` for `CartItem` and its repository; `event` for `CartEvent`, `EventType` and its repository) | Related code stays together and each area can grow on its own. |
| **`Math.addExact()`** in `CartItem.increaseQuantity()` | Integer overflow throws `ArithmeticException` and the quantity stays unchanged, instead of silently wrapping to a negative number. |
| **`BigDecimal` with precision 19, scale 2** for item price and event unit price | Avoids floating-point rounding errors with money. A test confirms that `9.5` is stored and read back as `9.50`. |
| **`occurredAt`** (column `occurred_at`) instead of `timestamp` | `timestamp` is an SQL keyword, and `occurredAt` describes the field more clearly. Type is `Instant`. |
| **Automatic schema version** | The `CartEvent` constructor sets `schemaVersion` from `CURRENT_SCHEMA_VERSION` (1), so callers cannot forget or misstate it. |
| **Event types stored as strings** | Uses `@Enumerated(EnumType.STRING)`. In the first test run, the generated SQL showed Hibernate creating a native H2 `enum` column. I added `@JdbcTypeCode(SqlTypes.VARCHAR)` so it is a `varchar(32)`. Known limitation: Hibernate still adds a `CHECK` constraint listing the allowed values, and `ddl-auto=update` will not update it when new event types are added. That is one reason to adopt Flyway later. |
| **Events kept independently of deleted cart items** | `itemId` and `productId` on `CartEvent` are plain columns, **not foreign keys**, so deleting a cart item does not affect its history. A test covers this. |
| **Unique constraint on `productId`** | The database enforces one cart line per product, in addition to the application logic. |
| **Separate in-memory database for tests** | `src/test/resources/application.properties` replaces the main configuration on the test classpath. Every test, run from Maven or an IDE, uses in-memory H2 with `create-drop` and never touches the file database. |
| **Repository integration tests** (`RepositoryTests`, `@DataJpaTest`) | Six tests: lookup by product ID with price scale, duplicate product ID rejected, overflow detection, `afterId` paging in ascending order with a limit, event type stored as a string, and events surviving item deletion. |

---

## Verification

Results so far, from running `./mvnw test`:

| Check | Result |
|---|---|
| Automated tests | **7 tests run, 0 failures, 0 errors, 0 skipped**: 1 application context test and 6 repository tests. Build exit code 0. |
| Test isolation | Confirmed: no `./data` directory was created during the test run. |
| Generated schema | Checked in the test log: `numeric(19,2)` money columns, `varchar(32)` event type, the named unique constraint on `product_id`, and no foreign key from `cart_event` to `cart_item`. |
| Data surviving an application restart | **Not yet verified.** The application has not been run against the file database yet. Planned for after the API is implemented. |
| Service, API, event publishing, frontend | **Not yet implemented**, so not tested. |

---

## Reflection

*To be completed after the assessment.*

- What worked well with AI assistance:
- Where AI output needed correction or closer review:
- What I would do differently:
