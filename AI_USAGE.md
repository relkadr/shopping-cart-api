# AI Usage

This document records how I used AI tools for the Trackunit 90-minute technical assessment: a Java shopping cart API that emits events for downstream services. It covers what the tools recommended, what I accepted, modified, rejected or deferred, and why. It distinguishes the work Claude Code performed from the work I performed and verified myself.

See [README.md](README.md) for the design itself.

| Stage | Status |
|---|---|
| 1. Architecture review | Done. I proposed the architecture, Claude Code reviewed it, and I made the final decisions. |
| 2. Data layer | Implemented and tested by Claude Code. Reviewed and accepted by me. |
| 3. Business logic, REST API, transactional events, concurrency control | Implemented and tested by Claude Code. Decisions accepted and backend independently verified by me. |
| 4. Frontend (HTML, CSS, vanilla JavaScript) | Implemented and checked by Claude Code. Decisions accepted and checked in a browser by me. |
| 5. Documentation and final repository review | README and final review by Claude Code; `./mvnw clean verify` run by Claude Code. Final review of the documentation by me. |

---

## Tools Used

| Tool | What I used it for |
|---|---|
| **ChatGPT** | Analysing the requirements, planning the architecture, explaining technical concepts, evaluating alternatives and reviewing implementation summaries. |
| **Claude Code** (in the terminal, working directly in this repository) | Reviewing the architecture, implementation, debugging, automated testing and documentation. |

## Who Did What

| Activity | Performed by |
|---|---|
| Analysing the requirements; proposing the initial architecture and business rules | Me (with ChatGPT) |
| Critical review of the proposed architecture | Claude Code |
| Accepting, modifying, rejecting or deferring each recommendation and implementation decision | Me |
| Writing the specification for each stage (endpoints, status codes, validation, event semantics, locking approach, frontend contents) | Me |
| Writing the application code, the frontend, the automated tests and the README | Claude Code |
| Running the automated tests, the restart check, the lock-removal check, the scripted frontend checks and `./mvnw clean verify` | Claude Code |
| Finding and fixing implementation issues (see Debugging findings) | Claude Code |
| Independent verification: `./mvnw test`, Postman API checks, browser check of the dashboard | Me |

## Development Approach

- **I designed first and asked for criticism second.** I wrote my own architecture and business rules, then asked Claude Code to review them critically rather than agree.
- **I decided explicitly.** Every recommendation was accepted, modified, rejected or deferred before code was written.
- **I built in small steps.** One stage at a time: data layer, then business logic, API and events, then frontend, then documentation. I told Claude Code not to go beyond the current stage, and I reviewed each stage before authorizing the next.
- **I gave precise specifications.** Exact status codes, validation rules, event field semantics and the locking approach.
- **I kept verification honest.** Checks performed by Claude Code are recorded separately from checks I performed myself.
- **The constraints decided.** Ideas that were valid but out of scope for a 90-minute assessment were deferred, not implemented.

---

## Architecture Decision Log

The recommendations come from Claude Code's architecture review unless marked as my own proposal.

| # | Recommendation / topic | Decision | Reasoning |
|---|---|---|---|
| 1 | **File-based H2** instead of an external database server. *(My proposal; Claude Code agreed and noted that H2 defaults to in-memory unless a file URL is configured.)* | Accepted | Satisfies "persist the data" with no infrastructure. |
| 2 | **No Docker, Kafka or RabbitMQ.** *(My proposal; Claude Code agreed for this scope.)* | Accepted | Easy to run locally. Broker-based delivery is documented as a future improvement. |
| 3 | **Save each cart change and its event in the same transaction**, with a polling API for consumers. *(My proposal.)* | Modified | Claude Code called this a "transactional outbox". I describe it as a **durable transactional event feed**, because there is no relay or broker. |
| 4 | **Serialize cart writes.** Auto-increment IDs are assigned at insert but become visible at commit, so concurrent writes could let a polling consumer skip an event, and quantity updates could be lost. Suggested a row lock or `@Version` with retry. | Modified | I accepted the problem and chose a single-instance Java lock around `TransactionTemplate`, covering commit and rollback. I know it does not scale across instances. |
| 5 | A **UUID** per event for consumer deduplication. | Modified | The numeric event ID is unique and ordered, so it serves as both cursor and deduplication key. |
| 6 | Event payload as a **JSON column**. | Rejected | Typed columns are easier to query and validate. |
| 7 | **`newQuantity`, `unitPrice`, `schemaVersion`** in events. | Accepted | Consumers don't need to rebuild state, and the event format can change later. |
| 8 | **Event pagination** (`afterId`, `limit` with default 100 and maximum 1000). | Accepted | Responses stay bounded. |
| 9 | **Stub payment and analytics consumers** with an after-commit relay. | Deferred | Not required. The feed already supports independent consumers. |
| 10 | **`ProblemDetail`** errors and DTO records. | Accepted | A standard error format, and entities stay out of the API. |
| 11 | **Minimal optional frontend**, built last. | Accepted | Demonstrates the API without being a requirement. |

**Business rules**

| Topic | Decision |
|---|---|
| Multiple carts | **Modified:** one default cart, `cartId = 1`, recorded on events. |
| Delete by product ID | **Rejected:** delete by generated item ID (`DELETE /api/cart/items/{id}`). |
| Deleting a missing item | **404**, not an idempotent 204. |
| Same product ID with a different name or price | **409 Conflict.** Prices are compared numerically. |
| Product identity | **Product ID, not name.** Different products may share a name. A matching product ID with the same name and price increases the quantity. |
| Deferred | Flyway, authentication, multiple carts, product catalog, payment processing. |

---

## Implementation Decisions Proposed by Claude Code

These are choices Claude Code made within my specifications. Data-layer choices were accepted when I accepted that stage. All later choices were explicitly reviewed and **accepted** by me.

| Stage | Decision | Reasoning |
|---|---|---|
| Data | Package-by-feature (`cart`, `event`, later `common`) | Related code stays together. |
| Data | `Math.addExact()` for quantity increases | Overflow raises an error instead of wrapping to a negative number. |
| Data | `BigDecimal` with precision 19, scale 2 | Exact money values. |
| Data | `occurredAt` instead of `timestamp` | `timestamp` is an SQL keyword. |
| Data | `schemaVersion` set automatically by the `CartEvent` constructor | Callers cannot forget it. |
| Data | No foreign key from events to items | Event history survives item deletion. |
| Data | Separate in-memory H2 database for tests | Tests never touch `./data`. |
| API | **422** for quantity overflow | Separate from 400 (invalid input) and 409 (conflicting details). |
| API | Case-sensitive name comparison | A simple, predictable rule. |
| API | No `Location` header on 201 | There is no per-item GET endpoint in the current scope. |
| API | Price normalised to scale 2 before saving | The POST response matches what is stored. |
| API | `EventPublisher` takes plain values, not `CartItem` | No circular dependency between packages. |
| API | `EventPublisher` uses `Propagation.MANDATORY` | An event cannot be written outside the cart transaction. |
| API | Field-level validation messages in 400 responses | Clients see which field failed. |
| API | Reads don't take the write lock | Serialized writes already keep event IDs in commit order. |
| API | Central `ApiExceptionHandler` in `common` | It handles errors from both features. |
| Frontend | Incremental event loading by cursor (`afterId`) until a short page | Never stops at 100 events, and reads the feed like a downstream consumer. |
| Frontend | Display totals in integer cents (`BigInt`) | No floating-point rounding errors. Display only, not business logic. |
| Frontend | CAD formatting from exact decimal strings | Consistent formatting without rounding errors. |
| Frontend | Status banner plus per-field error messages, using backend `ProblemDetail` text | Backend messages are shown as returned. |
| Frontend | Refresh the cart after a 404 on remove | The page shows the actual current state. |
| Frontend | Basic HTML validation; backend validation still applies | Catches obvious mistakes early. |
| Frontend | No automatic polling; refresh on load, after changes, and on demand | Keeps the demonstration simple. |
| Frontend | Responsive layout without a CSS framework | No dependencies. |

## Debugging Findings

All of these were found and handled by Claude Code.

| Stage | Finding | Action |
|---|---|---|
| Data | Hibernate created a **native H2 `enum` column** for `event_type` (seen in the generated SQL during the first test run). | Added `@JdbcTypeCode(SqlTypes.VARCHAR)` so it is a `varchar(32)`. A remaining `CHECK` constraint is a reason to adopt Flyway later. |
| API | **Spring Boot 4 API changes** (moved `@AutoConfigureMockMvc`, `HttpStatus.UNPROCESSABLE_CONTENT`, Jackson 3, `@MockitoBean`). | Checked the actual Boot 4.2 jars before writing tests, so the code compiled on the first build. |
| API | `@Validated` on the controller would turn query parameter validation failures into 500 errors. | Relied on Spring's built-in method validation instead, so they return 400. |
| API | `findAll()` has no ordering guarantee. | Tests sort events by ID. |
| API | Does the concurrency test actually exercise the lock? | Temporarily removed the lock: the test **failed** with unique-constraint violations. The code was restored. |
| Frontend | **`form.name` bug:** in JavaScript, `form.name` returns the form's own `name` attribute, not the input called "name". | Found while reviewing the code before testing. Changed to read all inputs by ID. |
| Docs | The README's 409 example showed a `"type"` field that the API does not return. | Found by running every README curl example against the application. Corrected. |

---

## Verification

### Performed independently by me

| Check | Result |
|---|---|
| `./mvnw test`, approximately 11:13 AM on 2026-12-14 (after stage 3) | 44 tests passed, 0 failures, 0 errors |
| Postman: list an empty cart | Confirmed |
| Postman: add a new item | Confirmed, 201 Created |
| Postman: increase the quantity of an existing product | Confirmed |
| Postman: retrieve the corresponding `ITEM_ADDED` events | Confirmed |
| Postman: remove an item | Confirmed, 204 No Content |
| Postman: cart empty after removal | Confirmed |
| Browser: opened the dashboard and added products | Displayed quantities and cart totals confirmed correct |

I have not personally repeated the other checks below, such as the 409/422/404 responses, restart persistence, concurrency, and event pagination beyond 100.

### Performed by Claude Code

| Check | Result |
|---|---|
| Automated tests | 44 tests: 6 repository, 33 API integration, 3 transaction rollback, 1 concurrency, 1 context. See the README for coverage. |
| `./mvnw clean verify` (final review) | **44 tests run, 0 failures, 0 errors, 0 skipped. BUILD SUCCESS.** |
| Concurrency test validity | Fails without the lock, passes with it. |
| Persistence across restart | Packaged app run against a scratch database: data and events were still present after a restart. |
| Frontend served by Spring Boot | `/`, `/styles.css` and `/app.js` return 200 with correct content types. |
| Scripted frontend checks | Real `app.js` run in Node with a fake page, against the running API: **18/18 passed**. Covered empty states, add and increase, 400/404/409/422 messages, removal, and pagination across 108 events with no duplicates, displayed newest first. Layout and styling were not checked by Claude Code. |
| README examples | Every curl example run against the application, and the responses matched the README. |

---

## Reflection

Based on the decisions and findings recorded above:

- **What worked well:** Asking for a critical review before any code was written found a correctness issue my original proposal did not address: commit order versus event ID order in the polling feed. Building in small stages with precise specifications kept every change reviewable and stopped the AI from building beyond scope.
- **Where AI output needed correction or closer review:**
  - Some recommendations didn't fit the scope (UUIDs, JSON payloads, the "outbox" label, row-level locking), so I modified or rejected them.
  - Claude Code's own checks caught several issues before they reached me: the Hibernate enum mapping, the `form.name` bug, and an inaccurate README example.
  - Keeping verification honest also took deliberate effort. Earlier drafts of this document described checks only Claude Code had run as if I had run them, and I corrected that.
- **What I would do differently:**
  - Introduce Flyway from the start, since `ddl-auto` already caused a limitation (the enum `CHECK` constraint).
  - Agree on the documentation structure earlier, to avoid repeated revisions of this file.
