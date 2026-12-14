# AI Usage

This document records how I used AI tools for the Trackunit 90-minute technical assessment: a Java shopping cart API that emits events for downstream services. It covers what the tools recommended, what I accepted, modified, rejected or deferred, and why. It also distinguishes the work Claude Code performed from the work I performed myself.

It will be updated after each implementation stage.

**Current stage:** the backend is implemented. Claude Code built the data layer, business logic, REST API, transactional event publishing and event feed, and its automated tests pass. **I have not yet verified the backend independently.** The frontend is not yet implemented.

| Stage | Status |
|---|---|
| 1. Architecture review | Done. I proposed the architecture; Claude Code reviewed it; I made the final decisions. |
| 2. Data layer | Implemented and tested by Claude Code. I reviewed and accepted it. |
| 3. Business logic, REST API, transactional events, concurrency control | Implemented and tested by Claude Code. I reviewed the implementation summary and this document and accepted all nine implementation decisions Claude Code proposed. **My own independent verification is pending.** |
| 4. Frontend (HTML, CSS, vanilla JavaScript) | Not started. |

---

## Tools Used

| Tool | What I used it for |
|---|---|
| **ChatGPT** | Analysing the requirements, planning the architecture, explaining technical concepts, evaluating alternatives and reviewing implementation summaries. |
| **Claude Code** (in the terminal, working directly in this repository) | Reviewing the architecture, implementation, debugging and automated testing. |

---

## Who Did What

| Activity | Performed by |
|---|---|
| Analysing the requirements; proposing the initial architecture and business rules | Me (with ChatGPT) |
| Critical review of the proposed architecture | Claude Code |
| Accepting, modifying, rejecting or deferring each recommendation | Me |
| Writing the specification for each implementation stage (endpoints, status codes, validation, event semantics, locking approach) | Me |
| Writing the application code and the automated tests | Claude Code |
| Running `./mvnw test`, the manual restart check and the lock-removal check of the concurrency test | Claude Code |
| Spotting and fixing implementation issues (e.g. the Hibernate enum mapping) | Claude Code |
| Reviewing implementation summaries and this document; accepting implementation decisions | Me |
| Independent verification of the backend | Me (**pending**) |

---

## Development Approach

- **I designed first and asked for criticism second.** I wrote my own proposed architecture and business rules, then asked Claude Code to review it critically and not simply agree with it.
- **I decided explicitly.** I sorted every architectural recommendation into Accepted, Modified, Rejected or Deferred before any code was written.
- **I built in small steps.** I asked for one layer at a time and told Claude Code not to go beyond it: the data layer first, then business logic, API and events. The frontend waits until I have verified the backend.
- **I gave precise specifications.** For each stage I set exact contracts: status codes, validation rules, event field semantics, and the locking approach.
- **I reviewed before moving on.** Claude Code created and edited files and ran commands in my repository. At each stage I reviewed its summary and the decisions it made before authorizing the next stage.
- **Test results are recorded from actual runs.** So far, Claude Code has run all the tests, and the results below come from its output. I record them as Claude Code's results, not as my own verification.
- **The constraints decided.** I judged recommendations against the stated requirements and the 90-minute time limit. Ideas that were valid but out of scope were deferred, not implemented.

---

## Architecture Decision Log

The recommendations come from Claude Code's architecture review unless marked as my own proposal. "Status" separates what is already in the code from what is only planned. Any test mentioned was written and run by Claude Code.

| # | Recommendation / topic | Decision | Reasoning | Status |
|---|---|---|---|---|
| 1 | Persist data in a **file-based H2** database instead of an external database server. *(My proposal; Claude Code agreed, noting that H2 defaults to in-memory unless a file URL is configured.)* | Accepted | Satisfies "persist the data" with no infrastructure, and the application runs with a single command. | Implemented; Claude Code confirmed data survives a restart |
| 2 | **Avoid Docker, Kafka and RabbitMQ.** *(My proposal; Claude Code agreed for this scope and named Kafka/CDC as the production path.)* | Accepted | Keeps the solution easy to run locally and focused on the requirements. Broker-based delivery is something to discuss in the interview, not something to build. | Applied (no such dependencies) |
| 3 | **Save each cart change and its event in the same database transaction**, and expose a polling API (`GET /api/events?afterId=`) for downstream consumers. *(My proposal; Claude Code confirmed this avoids the dual-write problem and lets each consumer track its own position.)* | Modified | Claude Code called this a "transactional outbox". I describe it as a **durable transactional event feed**, because there is no relay or broker, so it is not a complete outbox. | Implemented; rollback covered by tests |
| 4 | **Serialize cart writes.** Claude Code pointed out that auto-increment IDs are assigned at insert, not at commit. Under concurrent writes, a consumer polling with `afterId` could skip an event (a cursor gap), and concurrent quantity updates could be lost. It suggested a pessimistic row lock or optimistic `@Version` with retry. | Modified | I accepted the problem but chose a simpler fix: a single-instance Java lock around `TransactionTemplate`, covering the whole transaction **including commit or rollback**. This is enough for one instance; I know it does not work across multiple instances. | Implemented; covered by a concurrency test |
| 5 | Give each event a **UUID** that consumers can use to deduplicate. | Modified | The persistent numeric event ID is already unique and ordered, so it serves as both the cursor and the deduplication key. A second identifier adds no value at this scale. | Implemented (numeric ID) |
| 6 | Store the event payload as a **JSON column**. | Rejected | I use **typed columns** instead. They are easier to query, validated by the database, and fit a small fixed set of event types. | Implemented (typed columns) |
| 7 | Include **`newQuantity`, `unitPrice` and `schemaVersion`** in events, alongside a signed quantity change. | Accepted | Consumers can act on an event without rebuilding cart state, and `schemaVersion` allows the event format to change later. | Implemented |
| 8 | **Paginate the events feed** with `afterId` and `limit` (default 100, maximum 1000). | Accepted | Responses stay bounded however much history accumulates. | Implemented; invalid values return 400 |
| 9 | Add **stub payment and analytics consumers** with an after-commit relay to show push-style delivery. | Deferred | Not required within the time limit. The polling feed already lets any number of consumers read events independently. | Not implemented |
| 10 | Use **`ProblemDetail`** (RFC 9457) for API errors, and return DTO records instead of JPA entities. | Accepted | A standard error format, and entities stay out of the API contract. | Implemented |
| 11 | Keep the **frontend minimal and optional**, built last. | Accepted | It demonstrates the API and real backend events, but it is not a requirement, so it comes after the backend is complete and verified. | Planned |

### Related business-rule decisions

| Recommendation / topic | Decision | Reasoning | Status |
|---|---|---|---|
| Support multiple carts. | Modified | One default cart with `cartId = 1`. Events carry a `cartId` so multiple carts are easier to add later. | Implemented (`CartService.DEFAULT_CART_ID`) |
| Delete by `productId`. | Rejected | I kept `DELETE /api/cart/items/{id}` using the generated cart item ID, which is the resource's own identifier. | Implemented |
| For a nonexistent item, either 404 or an idempotent 204. | Modified | I chose **404**, so the client learns the item did not exist. | Implemented |
| Re-adding a product with a different name or price: keep the stored values, or return 409. | Modified | I chose **409 Conflict**, rejecting the mismatch explicitly instead of hiding it. Prices are compared numerically (`compareTo`), so `9.5` and `9.50` do not conflict. | Implemented |
| Flyway migrations, authentication, multiple carts, product catalog, payment processing. | Deferred | Outside the assessment scope; to be discussed as improvements. | Not implemented |

---

## Implementation Decisions: Data Layer (stage 2, accepted)

Claude Code implemented the data layer under my instructions and constraints: no Lombok, no extra dependencies, and no foreign keys from events to items. I reviewed the implementation and accepted it.

| Decision | Reasoning |
|---|---|
| **Package-by-feature organization** (`cart` for `CartItem` and its repository; `event` for `CartEvent`, `EventType` and its repository) | Related code stays together and each area can grow on its own. |
| **`Math.addExact()`** in `CartItem.increaseQuantity()` | Integer overflow throws `ArithmeticException` and the quantity stays unchanged, instead of silently wrapping to a negative number. |
| **`BigDecimal` with precision 19, scale 2** for item price and event unit price | Avoids floating-point rounding errors with money. A test confirms that `9.5` is stored and read back as `9.50`. |
| **`occurredAt`** (column `occurred_at`) instead of `timestamp` | `timestamp` is an SQL keyword, and `occurredAt` describes the field more clearly. Type is `Instant`. |
| **Automatic schema version** | The `CartEvent` constructor sets `schemaVersion` from `CURRENT_SCHEMA_VERSION` (1), so callers cannot forget or misstate it. |
| **Event types stored as strings** | Uses `@Enumerated(EnumType.STRING)`. **Claude Code found and fixed an issue here:** in its first test run, the generated SQL showed Hibernate creating a native H2 `enum` column rather than a string column. Claude Code added `@JdbcTypeCode(SqlTypes.VARCHAR)` so the column is `varchar(32)`. Known limitation: Hibernate still adds a `CHECK` constraint listing the allowed values, and `ddl-auto=update` will not update it when new event types are added. That is one reason to adopt Flyway later. |
| **Events kept independently of deleted cart items** | `itemId` and `productId` on `CartEvent` are plain columns, **not foreign keys**, so deleting a cart item does not affect its history. Tested at both the repository and the API level. |
| **Unique constraint on `productId`** | The database enforces one cart line per product, in addition to the application logic. |
| **Separate in-memory database for tests** | `src/test/resources/application.properties` replaces the main configuration on the test classpath. Every test, run from Maven or an IDE, uses in-memory H2 with `create-drop` and never touches the file database. |
| **Repository integration tests** (`RepositoryTests`, `@DataJpaTest`) | Six tests: lookup by product ID with price scale, duplicate product ID rejected, overflow detection, `afterId` paging in ascending order with a limit, event type stored as a string, and events surviving item deletion. |

---

## Implementation Decisions: Business Logic, API and Events (stage 3)

### Specified by me and implemented by Claude Code

- `CartService` with constructor injection: list items, add a product, increase the quantity of an existing product, and remove a line by its generated item ID.
- Endpoint contracts:
  - `GET /api/cart/items` → 200, returning `[]` when the cart is empty.
  - `POST /api/cart/items` → 201 when created, 200 when the quantity increased, 400 for an invalid request, 409 for a conflict.
  - `DELETE /api/cart/items/{id}` → 204 on success, 404 if the item does not exist.
  - `GET /api/events?afterId=0&limit=100` → 200, with a default limit of 100 and a maximum of 1000. A negative `afterId` or an invalid limit returns 400.
- Request and response DTOs as Java records. Validation lengths match the database columns: product ID up to 100 characters, name up to 255. Quantity must be positive. Price must be nonnegative with at most 2 decimal places and fit `numeric(19,2)` (`@Digits(integer = 17, fraction = 2)`).
- Event semantics:
  - Additions: `quantityChange` is the quantity added and `newQuantity` is the resulting quantity.
  - Removals: `quantityChange` is minus the removed quantity and `newQuantity` is 0. The item is read before it is deleted.
  - `cartId` is always 1.
- No events for reads or failed changes. Reading the event feed never deletes anything.
- A `ReentrantLock` wrapped around `TransactionTemplate.execute(...)`. Every cart mutation uses this same lock. It is documented as single-instance only.

Claude Code chose which test cases to write and wrote them; I specified only the behaviour to be tested.

### Chosen by Claude Code within my specification

I reviewed all nine choices and **accepted all nine**. Claude Code raised the first five for explicit confirmation in its implementation summary. I accepted the other four after reviewing them in this document.

| Claude Code's choice | Reasoning | My decision |
|---|---|---|
| **HTTP 422 Unprocessable Content** for quantity overflow | My spec said "an appropriate client error". 422 means the request was valid but cannot be applied to the current state, and keeps overflow distinct from 409 (product conflict) and 400 (invalid request). | **Accepted** |
| **Names compared exactly** (case-sensitive) for the 409 check | Simplest predictable rule. "mug" and "Mug" count as a conflict. | **Accepted** |
| **No `Location` header on 201** | There is no `GET /api/cart/items/{id}` endpoint for it to point to in the current API. It could be added together with such an endpoint. | **Accepted** (for the current API scope) |
| **Price normalised to scale 2** before saving (`setScale(2, UNNECESSARY)`) | The POST response then shows `9.50`, matching what is stored and what later reads return. Validation guarantees no rounding is needed. | **Accepted** |
| **The `event` package does not depend on the `cart` package.** `EventPublisher.publish(...)` takes plain values rather than a `CartItem`. | Avoids a circular dependency between packages: `CartService` builds the event data. | **Accepted** |
| **`EventPublisher.publish` uses `@Transactional(propagation = MANDATORY)`** | Publishing fails immediately if it is ever called outside a transaction, so code can't accidentally save an event without its cart change. | **Accepted** |
| **Field-level validation messages**: 400 responses include an `errors` object such as `{"quantity": "must be greater than 0"}` | Clients can see which field failed, beyond the generic message. | **Accepted** |
| **Reads do not take the write lock** | With writes serialized, event IDs are committed in order, so readers cannot skip an event without locking. | **Accepted** |
| **Centralized error handler in a shared `common` package** (`ApiExceptionHandler`) | It handles errors from both features. Cart business errors are grouped in `cart.CartExceptions`. | **Accepted** |

### Debugging and verification findings during this stage

Claude Code identified and handled all of the following.

| Finding | What happened / action |
|---|---|
| **Spring Boot 4 API differences** | Before writing tests, Claude Code checked the Boot 4.2 jars instead of assuming Boot 3 APIs. `@AutoConfigureMockMvc` moved to `org.springframework.boot.webmvc.test.autoconfigure`. `HttpStatus.UNPROCESSABLE_CONTENT` is the Spring 7 name. Jackson 3 (`tools.jackson`) is on the classpath. `@MockitoBean` replaces `@MockBean`. The code compiled on the first build. |
| **Query parameter validation pitfall** | The `@Min`/`@Max` constraints on query parameters rely on Spring's built-in method validation, which returns 400 ProblemDetail responses. Claude Code deliberately left out `@Validated` on the controller, because it would make the same failures return 500 instead. Tests confirm 400 responses. |
| **Unordered test assertions** | While writing tests, Claude Code noticed that `findAll()` gives no ordering guarantee, so tests that check "the second event" sort by ID. |
| **Checked that the concurrency test works** | Claude Code temporarily disabled the lock and ran the concurrency test alone. It **failed** with unique-constraint violations from concurrent first inserts. Claude Code then restored the original code, and with the lock in place the test passes. |
| **Event ID gaps** | IDs are increasing but may skip numbers, because a rolled-back insert still uses up an identity value. Consumers must not expect consecutive IDs. Documented in `EventController`. |

---

## Verification

### Performed by Claude Code

Results from `./mvnw test` as run by Claude Code after stage 3:

| Check | Result |
|---|---|
| Automated tests | **44 tests run, 0 failures, 0 errors, 0 skipped.** Build exit code 0. |
| — `CartApiIntegrationTests` (33) | API contracts for list, add (201/200), conflicting name or price (409), overflow (422), 12 invalid request bodies (400), length limits, delete (204/404), event contents for add and remove, event feed paging, the default limit of 100, the maximum of 1000, invalid feed parameters (400), and events kept after reads and after item deletion. |
| — `CartTransactionTests` (3) | With event publishing made to fail, a new item, a quantity increase and a removal are each **rolled back**. |
| — `CartConcurrencyTests` (1) | 8 threads × 25 concurrent adds of the same product produce quantity 200, exactly one cart line, and 200 events whose `newQuantity` is 1…200 in ID order (no lost updates or reordering). |
| — `RepositoryTests` (6) and context test (1) | Unchanged from stage 2, still passing. |
| Data surviving an application restart (manual run) | Claude Code started the packaged app against a scratch file database (not the project's `./data`), added an item, stopped and restarted the app, and the item and its event were still returned. In the same run it also saw a 409 ProblemDetail for a conflicting name, a 204 delete, and a 400 for `limit=5000`. |

### Performed by me

| Check | Status |
|---|---|
| Review of the implementation summaries and of this document | Done. All implementation decisions accepted (see above). |
| Running the test suite myself | **Pending** |
| Running the application and exercising the API myself (including persistence across restarts) | **Pending** |

The frontend is not yet implemented.

---

## Reflection

*To be completed after the assessment.*

- What worked well with AI assistance:
- Where AI output needed correction or closer review:
- What I would do differently:
