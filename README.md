# Shopping Cart API

| | |
|---|---|
| **Overview** | [1. Project Overview](#1-project-overview) · [2. Requirements](#2-requirements) · [3. Approach and Assumptions](#3-approach-and-assumptions) |
| **Design** | [4. Solution Architecture](#4-solution-architecture) · [5. Data Model](#5-data-model) · [6. Event Design and Reliability](#6-event-design-and-reliability) · [7. Concurrency Control](#7-concurrency-control) |
| **Evidence** | [8. Application Demonstration](#8-application-demonstration) · [9. Testing and Verification](#9-testing-and-verification) · [10. AI-Assisted Development](#10-ai-assisted-development) |
| **Next steps** | [11. Trade-offs and Future Improvements](#11-trade-offs-and-future-improvements) |
| **Reference** | [12. Running Locally](#12-running-locally) · [13. API Reference](#13-api-reference) |

---

## 1. Project Overview

A Java / Spring Boot application that models a shopping cart and emits events for downstream services, such as payment processing and analytics.

- A REST API to **list, add and remove** cart items.
- Cart data is **persisted** in a file-based H2 database and survives restarts.
- Every change is saved **in the same database transaction** as an event describing it (`ITEM_ADDED` / `ITEM_REMOVED`).
- Downstream services read those events independently through a **polling API** (`GET /api/events`).
- A small **demonstration dashboard** is served at `http://localhost:8080`.

**No Docker, Kafka, RabbitMQ or external database is required.** The only prerequisite is a JDK.

---

## 2. Requirements

| Requirement | Implementation |
|---|---|
| List the items in the cart | `GET /api/cart/items` |
| Add an item to the cart | `POST /api/cart/items`. Adding a product already in the cart increases its quantity. |
| Remove an item from the cart | `DELETE /api/cart/items/{id}` removes the whole cart line. |
| Persist the data | File-based H2 database in `./data`, which survives restarts |
| Emit events for downstream services | `ITEM_ADDED` / `ITEM_REMOVED` events are written in the same transaction as the cart change and exposed through a pull-based feed: `GET /api/events?afterId=&limit=` |

---

## 3. Approach and Assumptions

### Technology choices

| Choice | Reason |
|---|---|
| Java 21, Spring Boot 4.2 (Spring MVC, Spring Data JPA / Hibernate, Bean Validation) | Standard, well-supported stack for REST services |
| H2 database: file-based for the app, in-memory for tests | Real persistence with nothing to install. Tests start clean every run. |
| Events stored in the database, no message broker | Avoids extra infrastructure and the dual-write problem (see [section 6](#6-event-design-and-reliability)) |
| Maven Wrapper | Builds without a local Maven installation |
| JUnit 5, MockMvc, AssertJ, Mockito | Integration tests against the real Spring context |
| Plain HTML, CSS and vanilla JavaScript frontend | No build step or libraries. Served directly by Spring Boot. |

### Assumptions

- **Single cart:** one default cart (`cartId = 1`). There is no authentication or per-user cart.
- **Single application instance:** write serialization uses an in-process lock (see [section 7](#7-concurrency-control)).
- **Product identity is the product ID, not the name.** Different products may share a name.
- **The client supplies name and price.** There is no product catalog in this version.

### Business rules

| Situation | Result |
|---|---|
| New product ID | New cart line is created → `201 Created` |
| Product ID already in the cart, **same name and price** | Quantity is increased → `200 OK` |
| Product ID already in the cart, **different name or price** | Rejected → `409 Conflict` (names are compared case-sensitively; prices numerically, so `12.5` = `12.50`) |
| Quantity would exceed the maximum integer | Rejected → `422 Unprocessable Content` (no silent overflow) |
| Invalid request (blank fields, quantity < 1, negative price, > 2 decimals…) | Rejected → `400 Bad Request` with field-level messages |
| Remove | Deletes the **entire cart line** by its generated item ID → `204`, or `404` if it does not exist |

Money is stored as `BigDecimal` with 2 decimal places and shown in the frontend as CAD. All errors use the standard [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) `ProblemDetail` format.

---

## 4. Solution Architecture

```mermaid
flowchart LR
    subgraph Clients["Clients"]
        UI["Dashboard<br/>HTML / CSS / JS"]
        API["API clients<br/>curl, Postman"]
    end

    subgraph Consumers["Independent downstream consumers"]
        PAY["Payment<br/>own cursor"]
        ANA["Analytics<br/>own cursor"]
    end

    UI --> CC[CartController]
    API --> CC
    UI -->|"poll afterId"| EC[EventController]
    PAY -->|"poll afterId"| EC
    ANA -->|"poll afterId"| EC

    CC --> CS["CartService<br/>write lock + TransactionTemplate"]

    subgraph TX["One database transaction per cart change"]
        CS --> CIR[CartItemRepository]
        CS --> EP["EventPublisher<br/>Propagation.MANDATORY"]
        EP --> CER[CartEventRepository]
    end

    EC -->|"read-only query"| CER

    subgraph DB["H2 file database (./data)"]
        T1[("cart_item<br/>current state")]
        T2[("cart_event<br/>append-only history")]
    end

    CIR --> T1
    CER --> T2
```

- **Write path:** controller → service → (lock + transaction) → cart row and event row, committed together.
- **Read path for events:** consumers call `EventController`, which runs a read-only query. Reads take no lock and produce no events.
- The payment and analytics consumers illustrate how independent services would use the feed. They are not part of this repository.

### Package-by-feature structure

```
com.rahmah.shoppingcart
├── cart     CartController, CartService, CartItem, CartItemRepository,
│            AddItemRequest, CartItemResponse, CartExceptions
├── event    EventController, EventPublisher, CartEvent, CartEventRepository,
│            CartEventResponse, EventType
└── common   ApiExceptionHandler (maps exceptions to ProblemDetail responses)

src/main/resources
├── application.properties   file-based H2 configuration
└── static/                  dashboard: index.html, styles.css, app.js
```

- **Grouped by feature, not by layer:** everything for the cart, or for events, lives together.
- **No package cycle:** the `event` package does not depend on `cart`. `EventPublisher.publish(...)` takes plain values, which `CartService` supplies.
- **DTOs at the API boundary:** JPA entities never leave the service layer. The API uses Java record DTOs.

---

## 5. Data Model

```mermaid
erDiagram
    CART_ITEM ||..o{ CART_EVENT : "described by (logical link, no foreign key)"

    CART_ITEM {
        bigint id PK "generated by the database"
        varchar product_id UK "business identifier, max 100"
        varchar name "max 255"
        int quantity
        decimal price "numeric(19,2)"
    }

    CART_EVENT {
        bigint id PK "generated, increasing: the consumer cursor"
        varchar event_type "ITEM_ADDED or ITEM_REMOVED"
        bigint cart_id "always 1"
        bigint item_id "plain column, not a foreign key"
        varchar product_id
        int quantity_change "signed: +added or -removed"
        int new_quantity "line quantity after the event"
        decimal unit_price "numeric(19,2)"
        timestamp occurred_at
        int schema_version "currently 1"
    }
```

### Current state vs. history

| | `cart_item` | `cart_event` |
|---|---|---|
| Represents | **What is in the cart now** | **What has happened** |
| Changes | Rows are inserted, updated (quantity) and deleted | Rows are only inserted (append-only) and never changed |
| After a removal | The row is gone | The `ITEM_ADDED` history and a new `ITEM_REMOVED` row remain |

### Item ID vs. product ID

- **`id` (item ID):** a surrogate key generated by the database. It identifies a cart line and is used in `DELETE /api/cart/items/{id}`. If a product is removed and added again, it gets a **new** item ID.
- **`product_id`:** the business identifier supplied by the client, with a unique constraint, so each product appears on at most one cart line. It decides whether an add creates a new line or increases an existing one.

### Why events survive item deletion

`cart_event.item_id` is deliberately **not a foreign key**. A foreign key would either block deleting the item or force its events to be deleted too. Consumers that have not yet caught up still need to see what happened, so the history must stay.

### Persistence configuration

- **Application:** `src/main/resources/application.properties` → `jdbc:h2:file:./data/shopping-cart`. The schema is generated from the entities (`ddl-auto=update`). `./data` is excluded from Git.
- **Tests:** `src/test/resources/application.properties` replaces it on the test classpath with an in-memory database, so tests never touch `./data`.

---

## 6. Event Design and Reliability

### Atomic change and event

Each add or remove writes the cart row **and** the event row inside **one database transaction**:

- **Commit:** both are saved. A committed cart change always has its event.
- **Rollback:** if anything fails (a validation rule, the event insert, the database), **both** are undone, so a failed change never produces an event. Reads produce no events.
- **`Propagation.MANDATORY`:** `EventPublisher.publish` refuses to run unless a transaction is already active. An event cannot accidentally be written outside the cart's transaction.

### Add-item sequence

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant CC as CartController
    participant CS as CartService
    participant CIR as CartItemRepository
    participant EP as EventPublisher
    participant DB as H2 database
    participant D as Downstream consumer

    C->>CC: POST /api/cart/items
    CC->>CC: Validate request (400 if invalid)
    CC->>CS: addItem(request)
    CS->>CS: Acquire write lock
    rect rgba(47, 91, 234, 0.08)
        Note over CS,DB: One database transaction
        CS->>CIR: findByProductId, then insert or increase quantity
        CIR->>DB: INSERT or UPDATE cart_item
        CS->>EP: publish(ITEM_ADDED, ...)
        EP->>DB: INSERT cart_event
        CS->>DB: COMMIT (or ROLLBACK on any error)
    end
    CS->>CS: Release write lock
    CS-->>CC: item + created flag
    CC-->>C: 201 Created or 200 OK

    D->>DB: GET /api/events?afterId=cursor (via EventController)
    DB-->>D: New events in ascending ID order
    D->>D: Process events, then save the new cursor
```

### Polling with a cursor

- **Each consumer keeps its own cursor:** the ID of the last event it processed. It requests `GET /api/events?afterId=<cursor>&limit=<n>`.
- **Paging:** events are returned in **ascending ID order**. The default `limit` is 100 and the maximum is 1000. To catch up, a consumer requests pages until it receives fewer than `limit` events. The dashboard reads the feed this way.
- **Reading is non-destructive:** nothing is deleted or marked as read. Any number of **independent consumers** can read the same history, and a new consumer can start at `afterId=0` without any change to the producer.
- **IDs may have gaps:** a rolled-back insert still uses up an ID. Consumers must rely only on IDs increasing.

### Processing guarantees depend on the consumer

The feed keeps every committed event and returns it in order. How reliably a consumer processes events depends on **when it saves its cursor**:

| Consumer behaviour | Result after a crash |
|---|---|
| Saves the cursor **after** processing | Processes events **at least once**: the last event may be processed again |
| Saves the cursor **before** processing | Processes events **at most once**: the event being processed may be skipped |
| Saves the cursor after processing **and** processes idempotently, deduplicating by event `id` | Duplicates have no additional effect |
| Saves the cursor **in the same transaction** as its own state change | Each event's effect is applied once (requires the consumer's state and cursor in one store) |

The application does **not** guarantee exactly-once processing. That outcome depends on consumer design.

### Durable transactional event feed vs. transactional outbox

| | This implementation | Complete broker-based transactional outbox |
|---|---|---|
| Event saved with the change, in the same transaction | ✅ | ✅ |
| Relay process forwards events to a message broker | ❌ | ✅ |
| Consumers read from | This application's HTTP API (polling) | The broker (Kafka, RabbitMQ…) |
| Retries, dead-letter queues, consumer-group management | ❌ | Provided by the relay and broker |

The current design is a **durable transactional event feed**. Adding a relay (or change data capture) that forwards `cart_event` rows to a broker would turn it into a complete outbox (see [section 11](#11-trade-offs-and-future-improvements)).

---

## 7. Concurrency Control

Every cart change in `CartService` runs inside this method:

```java
writeLock.lock();
try {
    return transactionTemplate.execute(status -> work.get());   // begin … commit / rollback
} finally {
    writeLock.unlock();
}
```

### The problems it prevents

**Lost update:** two concurrent "add 1" requests for a product with quantity 5:
```
Request A reads 5          Request B reads 5
Request A writes 6         Request B writes 6      → expected 7, one update lost
```

**Duplicate insert:** two concurrent first adds of the same product would both try to insert, and one would fail on the unique constraint.

**Out-of-order event visibility:** event IDs are assigned at insert, but rows become visible only at commit:
```
Transaction A inserts event 11 … still running
Transaction B inserts event 12 and commits
Consumer polls afterId=10 → receives 12, saves cursor 12
Transaction A commits event 11
Consumer polls afterId=12 → event 11 is never seen
```

### Why the lock covers the commit

With Spring's `@Transactional`, the commit happens after the method returns, so a lock released inside the method would be free **before** the commit, and the out-of-order case above could still happen. `TransactionTemplate` lets the lock wrap the **entire** transaction, so the next change cannot start until the previous one has committed or rolled back. Within one application instance, events therefore become visible in ID order, and `afterId` does not skip committed events.

Reads do not take the lock.

### Single-instance limitation

`writeLock` is a Java object in one process's memory. With two or more instances, each would have its own lock, and none of the guarantees above would hold across instances. Supporting horizontal scaling requires database-level concurrency control and a different event-ordering strategy (see [section 11](#11-trade-offs-and-future-improvements)).

---

## 8. Application Demonstration

Start the application (`./mvnw spring-boot:run`) and open **http://localhost:8080**.

The dashboard (`src/main/resources/static/`) is an optional demonstration interface:

- **Summary cards:** unique products, total quantity, cart value (CAD) and events retrieved.
- **Add product form:** product ID, name, unit price and quantity. Backend validation messages (`ProblemDetail`) are shown next to the fields.
- **Shopping cart table:** subtotals, cart total and a Remove button per line.
- **Event activity monitor:** persisted events, newest first. `ITEM_ADDED` is marked green, `ITEM_REMOVED` red.

The backend is the source of truth: the page only displays API responses and reloads after every change. It reads events like a downstream consumer, by cursor and page by page. Values are rendered with `textContent`, never `innerHTML`.

### Example workflow

| Step | Action | Expected result |
|---|---|---|
| 1 | Add `SKU-1001`, "Coffee mug", 12.50, quantity 2 | `201`: new line with quantity 2. Event `ITEM_ADDED +2`, new quantity 2. |
| 2 | Add `SKU-1001`, "Coffee mug", 12.50, quantity 3 | `200`: same line, quantity 5. Event `ITEM_ADDED +3`, new quantity 5. |
| 3 | Add `SKU-1001`, "Coffee mug", **9.99**, quantity 1 | `409 Conflict`: the error message is shown, the cart is unchanged and no event is created. |
| 4 | Remove the `SKU-1001` line | `204`: the cart is empty. Event `ITEM_REMOVED −5`, new quantity 0. |
| 5 | View the event monitor, or `GET /api/events?afterId=0` | Three events: two `ITEM_ADDED` and one `ITEM_REMOVED`. The history remains after the item is deleted. |

The same steps as curl commands are in [section 13](#examples).

---

## 9. Testing and Verification

### Automated tests

```bash
./mvnw test           # run the test suite
./mvnw clean verify   # clean build, tests and packaging
```

| Test class | Type | What it checks |
|---|---|---|
| `RepositoryTests` (6) | `@DataJpaTest` | Lookup by product ID, price scale, unique constraint, overflow detection, `afterId` paging, enum stored as string, events surviving item deletion |
| `CartApiIntegrationTests` (33) | `@SpringBootTest` + MockMvc | Every endpoint and status code (200/201/204/400/404/409/422), 12 invalid request bodies, length limits, event contents for add and remove, feed paging, default and maximum limits, invalid feed parameters |
| **`CartTransactionTests` (3)** | `@SpringBootTest` with a failing `EventPublisher` | **Rollback:** when the event write fails, the new item, the quantity increase and the removal are each rolled back |
| **`CartConcurrencyTests` (1)** | `@SpringBootTest`, 8 threads × 25 adds | **Concurrency:** final quantity is exactly 200 on one cart line, and the 200 events have `newQuantity` 1…200 in ID order |
| `ShoppingCartApiApplicationTests` (1) | `@SpringBootTest` | Application context loads |

**Result:** 44 tests run, 0 failures, 0 errors, 0 skipped.

Tests provide evidence for the behaviour described above, **not a proof of correctness**. For example, the concurrency test exercises one workload and cannot cover every possible interleaving. During development the lock was temporarily removed, and the concurrency test then failed. This indicates the test is sensitive to the lock.

### Verification

| Performed independently by me | Performed by Claude Code (AI assistant) |
|---|---|
| `./mvnw test`: 44 passed, 0 failures, 0 errors | `./mvnw clean verify`: 44 passed, BUILD SUCCESS |
| Postman: empty cart, add (`201`), increase quantity, `ITEM_ADDED` events, remove (`204`), cart empty afterwards | Temporarily removed the lock to check that the concurrency test fails without it |
| Browser: added products in the dashboard and confirmed displayed quantities and cart totals | Restarted the app against a scratch database to check persistence |
| | Scripted frontend checks: real `app.js` against the running API (18/18 passed) |
| | Ran every curl example in this README against the application |

Details are in [AI_USAGE.md](AI_USAGE.md#verification).

---

## 10. AI-Assisted Development

AI tools (ChatGPT and Claude Code) were used throughout:

1. I wrote the initial architecture and business rules.
2. I asked Claude Code to **critique** them rather than agree.
3. I decided on each recommendation (accept, modify, reject or defer).
4. Claude Code implemented the code in small stages to my specifications, and I reviewed each stage before the next.
5. I verified the result independently (see [section 9](#9-testing-and-verification)).

| Recommendation | Decision | Outcome |
|---|---|---|
| Serialize writes: the commit-order vs. ID-order problem in the event feed | **Accepted** (the problem) | Fixed, see [section 7](#7-concurrency-control) |
| Include `newQuantity`, `unitPrice`, `schemaVersion` in events; `ProblemDetail` errors | **Accepted** | Implemented |
| Row-level locking or `@Version` with retry | **Modified** | A simpler single-instance lock around `TransactionTemplate` |
| UUID per event for deduplication | **Modified** | The numeric event ID serves as cursor and deduplication key |
| Call the design a "transactional outbox" | **Modified** | Described as a durable transactional event feed (no relay or broker) |
| Event payload as a JSON column | **Rejected** | Typed columns |
| Delete by product ID | **Rejected** | Delete by generated item ID |
| Stub payment and analytics consumers; Flyway migrations | **Deferred** | Listed as future improvements |

The full decision log, debugging findings and verification record are in **[AI_USAGE.md](AI_USAGE.md)**.

---

## 11. Trade-offs and Future Improvements

### Key design decisions

| Decision | Trade-off |
|---|---|
| File-based H2, no external database | Runs with one command and nothing to install. Not suitable for multiple instances or production load. |
| Events in the database, read by polling | No dual-write problem, events can be replayed, and new consumers need no producer changes. Polling adds latency and read load. |
| Typed event columns, not a JSON payload | Easy to query and validate. New fields need a schema change; `schemaVersion` supports evolution. |
| Numeric event ID as cursor and deduplication key | Simple and ordered. Unique only within this database. |
| In-process lock around the whole transaction | Simple, and backed by the concurrency test. All writes are serialized, single instance only. |
| `404` for deleting a missing item | The client learns the item was not there. `DELETE` is still **idempotent in effect**: repeating it leaves the server in the same state, and only the response differs (`204`, then `404`). |
| `409` for conflicting product details; `422` for overflow | Mismatches are rejected instead of silently overwritten. Each error category has a distinct status. |

### Limitations and proposed improvements

| Area | Current implementation | Limitation | Proposed improvement |
|---|---|---|---|
| Database | File-based H2, schema from `ddl-auto=update` | Not for production. Schema changes are unversioned; for example, Hibernate's `CHECK` constraint on `event_type` is not updated for new event types. | **PostgreSQL** with **Flyway** migrations |
| Write concurrency | In-process `ReentrantLock` | Single instance only; all writes are serialized | **Database-level locking**: `SELECT … FOR UPDATE` on a cart row, or optimistic locking (`@Version`) with retry. Per-cart rather than global. |
| Event ordering across instances | The lock ensures commit order matches ID order | With several instances, a lower ID can commit after a higher one | An **outbox relay** or **change data capture** (e.g. Debezium) that publishes in commit order. A time-based "safe window" (ignoring the newest few seconds) only **reduces** the risk: a transaction slower than the window could still be skipped. |
| Event delivery | Consumers poll the HTTP API; no broker | Polling latency and load; no retries or dead-letter handling | **Outbox relay to Kafka or RabbitMQ.** Kafka consumers still pull, but gain consumer groups, managed offsets, partitioning (by cart ID for per-cart order) and replay. RabbitMQ pushes to consumers. Add **retries with backoff**, **dead-letter queues** and consumer-lag monitoring. |
| Consumer idempotency | Event `id` is unique within this database | Duplicates after a consumer crash must be handled by the consumer | **Idempotent consumers:** record processed IDs, or store the cursor in the same transaction as the consumer's state. Use a globally unique event ID once events leave this system. |
| Carts and users | One default cart, no authentication | Not multi-user | **Multiple carts** owned by **authenticated** users, with a unique constraint on `(cart_id, product_id)` |
| Pricing | The client supplies name and price | Customers control the price | **Authoritative product pricing** from a product catalog or pricing service. Clients send only product ID and quantity, and customers cannot edit prices. |
| Quantity changes | Add (increase) or remove the whole line | No way to set or decrease a quantity | **`PATCH /api/cart/items/{id}`** to set a new quantity, including decreases, emitting a new **`ITEM_QUANTITY_UPDATED`** event |
| Checkout | Not implemented | Payment has no natural trigger | A **`CART_CHECKED_OUT`** event with the cart contents and total, which payment processing would react to |
| Event retention | Events kept forever | The table grows without limit | A **retention / archiving** policy, once all consumers have passed an event |
| Event schema | `schemaVersion` field | No formal contract management | Versioned schemas or a schema registry |
| API surface | No per-item `GET`, no `Location` header on `201`, no OpenAPI | Less discoverable | Per-item `GET` with `Location` header; OpenAPI documentation |
| H2 console | Enabled with user `sa` and an empty password | Acceptable for local development only | Disable outside local development |
| Dashboard arithmetic | JavaScript numbers for prices | Totals exact only for prices below about 90 trillion (backend unaffected) | Decimal strings in the API, or a decimal library |

All items in the "Proposed improvement" column are **future work, not implemented features**.

---

## 12. Running Locally

**Prerequisite:** JDK 21 or later on the `PATH` (`java -version`). Maven does not need to be installed; the wrapper downloads it.

```bash
./mvnw spring-boot:run
```

On Windows, use `mvnw.cmd spring-boot:run`.

The application starts on port 8080:

| URL | What it is |
|---|---|
| http://localhost:8080 | Demonstration dashboard |
| http://localhost:8080/api/cart/items | Cart API |
| http://localhost:8080/api/events | Event feed |
| http://localhost:8080/h2-console | H2 console (JDBC URL `jdbc:h2:file:./data/shopping-cart`, user `sa`, empty password) |

To build and run the JAR instead:

```bash
./mvnw clean package
java -jar target/shopping-cart-api-0.0.1-SNAPSHOT.jar
```

To start with an empty database, stop the application and delete the `./data` directory.

To run the tests: `./mvnw test`, or `./mvnw clean verify` for a full build. Tests use a separate in-memory H2 database and never touch `./data`.

---

## 13. API Reference

All error responses use [RFC 9457](https://www.rfc-editor.org/rfc/rfc9457) `ProblemDetail` JSON (`application/problem+json`).

| Method & path | Success | Errors |
|---|---|---|
| `GET /api/cart/items` | `200` with an array of items (`[]` when empty) | — |
| `POST /api/cart/items` | `201` new cart line · `200` quantity of an existing line increased | `400` invalid request · `409` same product ID with a different name or price · `422` quantity would exceed the maximum |
| `DELETE /api/cart/items/{id}` | `204` | `404` no cart line with that ID |
| `GET /api/events?afterId=0&limit=100` | `200` with events in ascending ID order | `400` negative `afterId`, or `limit` outside 1–1000 |

**Add item: request body and validation**

| Field | Rules |
|---|---|
| `productId` | required, not blank, max 100 characters |
| `name` | required, not blank, max 255 characters |
| `quantity` | required, integer ≥ 1 |
| `price` | required, ≥ 0, at most 2 decimal places and 17 integer digits (matches `numeric(19,2)`) |

**Event feed parameters:** `afterId` (default `0`, must be ≥ 0) and `limit` (default `100`, 1–1000).

### Examples

```bash
# List the cart
curl http://localhost:8080/api/cart/items

# Add a product (201 Created)
curl -i -X POST http://localhost:8080/api/cart/items \
  -H "Content-Type: application/json" \
  -d '{"productId":"SKU-1001","name":"Coffee mug","quantity":2,"price":12.50}'
# {"id":1,"productId":"SKU-1001","name":"Coffee mug","quantity":2,"price":12.50}

# Add the same product again (200 OK, quantity becomes 5)
curl -i -X POST http://localhost:8080/api/cart/items \
  -H "Content-Type: application/json" \
  -d '{"productId":"SKU-1001","name":"Coffee mug","quantity":3,"price":12.50}'

# Same product ID, different price (409 Conflict)
curl -i -X POST http://localhost:8080/api/cart/items \
  -H "Content-Type: application/json" \
  -d '{"productId":"SKU-1001","name":"Coffee mug","quantity":1,"price":9.99}'
# {"detail":"Product SKU-1001 is already in the cart with a different name or price",
#  "status":409,"title":"Conflicting product details"}

# Invalid request (400), with field-level messages
curl -i -X POST http://localhost:8080/api/cart/items \
  -H "Content-Type: application/json" \
  -d '{"productId":"","name":"Coffee mug","quantity":0,"price":1.00}'
# {"detail":"Request validation failed","status":400,"title":"Invalid request",
#  "errors":{"productId":"must not be blank","quantity":"must be greater than 0"}}

# Remove a cart line by its generated ID (204 No Content)
curl -i -X DELETE http://localhost:8080/api/cart/items/1

# Read the event feed
curl "http://localhost:8080/api/events?afterId=0&limit=100"
```

Example event:

```json
{
  "id": 3,
  "eventType": "ITEM_REMOVED",
  "cartId": 1,
  "itemId": 1,
  "productId": "SKU-1001",
  "quantityChange": -5,
  "newQuantity": 0,
  "unitPrice": 12.50,
  "occurredAt": "2026-12-14T16:05:23.442134Z",
  "schemaVersion": 1
}
```

`quantityChange` is signed: the quantity added for `ITEM_ADDED`, and minus the removed quantity for `ITEM_REMOVED`. `newQuantity` is the line's quantity after the event (0 after removal).
