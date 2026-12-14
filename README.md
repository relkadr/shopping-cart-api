# Shopping Cart API

A Java / Spring Boot application that models a shopping cart and emits events for downstream services (for example payment processing and analytics). It was built for the Trackunit 90-minute technical assessment.

| Requirement | How it is addressed |
|---|---|
| List the items in the cart | `GET /api/cart/items` |
| Add an item to the cart | `POST /api/cart/items` (adding an existing product increases its quantity) |
| Remove an item from the cart | `DELETE /api/cart/items/{id}` |
| Persist the data | File-based H2 database in `./data`, which survives restarts |
| Emit events for downstream services | `ITEM_ADDED` / `ITEM_REMOVED` events, written in the same transaction as the cart change and exposed through a pull-based feed: `GET /api/events` |

**No Docker, Kafka, RabbitMQ or external database is required.** The only prerequisite is a JDK.

A small demonstration dashboard is included at `http://localhost:8080`.

How AI tools were used, and which suggestions were accepted, modified or rejected, is documented in [AI_USAGE.md](AI_USAGE.md).

---

## Technology stack

- Java 21, Spring Boot 4.2 (Spring MVC, Spring Data JPA / Hibernate, Bean Validation)
- H2 database (file-based for the application, in-memory for tests)
- Maven (via the included Maven Wrapper)
- JUnit 5, MockMvc, AssertJ, Mockito
- Frontend: plain HTML, CSS and vanilla JavaScript, served by Spring Boot (no build step, no libraries)

## Running locally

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

## Frontend

The dashboard (`src/main/resources/static/`) is an optional demonstration of the API. It has:

- **Summary cards:** number of unique products, total quantity, cart value (CAD) and number of events retrieved.
- **Add product form:** product ID, name, unit price and quantity, with basic HTML validation. Backend validation messages (`ProblemDetail`) are shown next to the fields.
- **Shopping cart table:** subtotals, cart total and a Remove button per line.
- **Event activity monitor:** the persisted events, newest first, with `ITEM_ADDED` marked in green and `ITEM_REMOVED` in red.

The backend is the source of truth. The page only displays API responses and reloads after every change. Values are rendered with `textContent`, never `innerHTML`.

## Running the tests

```bash
./mvnw test           # run the test suite
./mvnw clean verify   # clean build, tests and packaging
```

Tests use a separate in-memory H2 database and never touch `./data`.

---

## API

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

---

## Architecture

```mermaid
flowchart LR
    UI["Dashboard<br/>(static HTML/JS)"] -->|fetch| CC[CartController]
    UI -->|fetch| EC[EventController]
    Client["API clients /<br/>downstream consumers"] --> CC
    Client -->|"poll afterId"| EC

    CC --> CS["CartService<br/>(write lock + TransactionTemplate)"]
    CS --> CIR[CartItemRepository]
    CS --> EP["EventPublisher<br/>(propagation = MANDATORY)"]
    EP --> CER[CartEventRepository]
    EC --> CER

    subgraph TX["One database transaction"]
        CIR --> T1[(cart_item)]
        CER --> T2[(cart_event)]
    end
```

### Package-by-feature organization

```
com.rahmah.shoppingcart
├── cart     CartItem, CartItemRepository, CartService, CartController,
│            AddItemRequest, CartItemResponse, CartExceptions
├── event    CartEvent, EventType, CartEventRepository, EventPublisher,
│            EventController, CartEventResponse
└── common   ApiExceptionHandler (maps exceptions to ProblemDetail)
```

Code is grouped by feature rather than by layer, so everything for the cart or for events lives together. The `event` package does not depend on `cart`: `EventPublisher.publish(...)` takes plain values, and `CartService` supplies them.

JPA entities never leave the service layer. The API uses Java record DTOs.

## Assumptions and business rules

- **One default cart** (`cartId = 1`). There is no authentication or user-specific cart.
- **Products are identified by product ID, not by name.** Different products may share the same name.
- Adding a product ID already in the cart **with the same name and price** increases the existing line's quantity.
- Adding a product ID already in the cart **with a different name or price** is rejected with `409 Conflict`.
  - Names are compared case-sensitively.
  - Prices are compared numerically, so `12.5` equals `12.50`.
- Removing deletes the **entire cart line**, identified by its generated item ID.
- Name and price are supplied by the client. There is no product catalog (see Limitations).
- Prices are `BigDecimal` with 2 decimal places, shown in the frontend as CAD.

## Persistence

`src/main/resources/application.properties` configures a file-based H2 database at `./data/shopping-cart.mv.db`, so data survives restarts. The schema is generated from the JPA entities (`ddl-auto=update`).

- **Unique constraint:** `cart_item.product_id` has one, so each product appears on at most one cart line.
- **No foreign key from events to items:** `cart_event.item_id` is a plain column, so the event history remains after a cart item is deleted.
- **Tests use their own database:** `src/test/resources/application.properties` replaces the main configuration on the test classpath with an in-memory database.

`./data` is excluded from Git.

## Events: a durable transactional event feed

1. **Written in the same transaction.** Each add or remove changes `cart_item` and inserts a row into `cart_event` in **one database transaction**. If either write fails, both are rolled back. A committed change therefore always has its event, and a failed change never produces one. Reads produce no events.
2. **`EventPublisher` requires an existing transaction.** It uses `Propagation.MANDATORY`, so code cannot accidentally write an event outside the cart's transaction.
3. **Consumers poll; nothing is pushed.** Downstream consumers read `GET /api/events?afterId=<cursor>&limit=<n>`. Reading never deletes or marks events, so any number of independent consumers can read the same history, and a new consumer can start from `afterId=0`.

This is a **durable transactional event feed, not a complete broker-based transactional outbox**. Events are stored reliably with the change they describe, but there is no relay that pushes them to a message broker. Consumers pull them.

### Consumer cursor management and duplicates

- Each consumer stores the **ID of the last event it processed** (its cursor) and requests `afterId=<cursor>`.
- Pages are returned in ascending ID order. The default `limit` is 100 and the maximum is 1000.
- To catch up, a consumer requests pages until it receives a page with fewer than `limit` events. The dashboard reads the feed this way.
- IDs only increase but **may have gaps**, because a rolled-back insert still uses up an ID. Consumers must not expect consecutive IDs.
- Delivery is **at-least-once from the consumer's point of view**: a consumer that processes an event and crashes before saving its cursor will receive that event again. Consumers should be **idempotent**, using the event `id` as the deduplication key (for example, ignore any event with `id <= cursor`).

## Concurrency control

All cart changes in `CartService` run like this:

```java
writeLock.lock();
try {
    return transactionTemplate.execute(status -> work.get());   // begin … commit / rollback
} finally {
    writeLock.unlock();
}
```

**Why the lock covers the whole transaction, including commit:**

- **Lost updates.** Two concurrent "add 1" requests for the same product could both read quantity 5 and both write 6. Writes are serialized so each one sees the previous result.
- **Duplicate inserts.** Two concurrent first adds of a product would otherwise both try to insert, and one would hit the unique constraint.
- **Events skipped by the feed.** Event IDs are assigned when the row is inserted, but become visible only at commit. If transaction A got ID 11 and transaction B got ID 12, B could commit first. A consumer that has already read up to 12 would never see 11. If the lock were released before commit, this could still happen. Holding it until after commit means events become visible strictly in ID order, so `afterId` never skips one.

Reads do not take the lock.

**Limitation:** this is an in-process lock, so it is only correct for a **single application instance**. See Future improvements.

---

## Testing strategy and results

| Test class | Type | What it covers |
|---|---|---|
| `RepositoryTests` (6) | `@DataJpaTest` | Lookup by product ID, price scale, unique constraint, overflow detection, `afterId` paging, enum stored as string, events surviving item deletion |
| `CartApiIntegrationTests` (33) | `@SpringBootTest` + MockMvc | Every endpoint and status code (200/201/204/400/404/409/422), 12 invalid request bodies, length limits, event contents for add and remove, feed paging, default and maximum limits, invalid feed parameters |
| `CartTransactionTests` (3) | `@SpringBootTest` with a failing `EventPublisher` | When the event write fails, the new item, the quantity increase and the removal are each **rolled back** |
| `CartConcurrencyTests` (1) | `@SpringBootTest`, 8 threads × 25 adds | Final quantity is exactly 200 with one cart line, and the 200 events have `newQuantity` 1…200 in ID order, with no lost updates or out-of-order events. This test fails if the lock is removed (checked during development). |
| `ShoppingCartApiApplicationTests` (1) | `@SpringBootTest` | Application context loads |

**Latest result** (`./mvnw clean verify`): **44 tests run, 0 failures, 0 errors, 0 skipped. BUILD SUCCESS.**

The REST API was also checked manually with Postman, and the dashboard in a browser (see [AI_USAGE.md](AI_USAGE.md#verification)).

## Design decisions and trade-offs

| Decision | Trade-off |
|---|---|
| File-based H2, no external database | Runs with one command and nothing to install. Not suitable for multiple instances or production load. |
| Events stored in the database and read by polling, with no broker | No dual-write problem, events can be replayed, and adding a consumer needs no producer changes. Consumers poll, so delivery has some delay and adds read load. |
| Typed event columns instead of a JSON payload | Easier to query and validate with database constraints. Adding a field needs a schema change; `schemaVersion` is included for that. |
| Numeric event ID as both cursor and deduplication key | Simple and ordered. It is unique only within this database, and a globally unique ID would be needed once events leave the system. |
| In-process lock around the whole transaction | Simple and provably correct (see the concurrency test). All writes are serialized, and it only works for a single instance. |
| 404 for deleting a missing item (not an idempotent 204) | The client learns the item did not exist. Retried deletes get a 404. |
| 409 for conflicting product details | Mismatches are rejected rather than silently overwritten or ignored. |
| 422 for quantity overflow | Separate from 400 (invalid input) and 409 (conflicting details). |
| `ddl-auto=update` instead of migrations | No migration scripts to write, but schema changes are not versioned. For example, Hibernate's `CHECK` constraint on `event_type` is not updated when a new event type is added. |

## Known limitations

- **Single instance only:** the write lock is in-process.
- **One default cart:** there is no authentication.
- **The client supplies the price.** There is no authoritative product catalog.
- **Polling consumers:** no push delivery, retries or dead-letter handling.
- **Events kept forever:** no retention or archiving policy.
- **No migrations:** the schema is managed by Hibernate (`ddl-auto=update`), and there is no Flyway or Liquibase.
- **H2 console is enabled** with the default `sa` user and an empty password. This is acceptable for local development only.
- **Very large prices:** the dashboard does its arithmetic in JavaScript numbers, so displayed totals are exact only for prices below about 90 trillion. The backend is unaffected.

## Future improvements

- **PostgreSQL:** replace H2, and manage the schema with Flyway or Liquibase migrations.
- **Horizontal scaling:** replace the in-process lock with database concurrency control. Options are `SELECT … FOR UPDATE` on a cart row, or optimistic locking (`@Version`) with retry. For the event cursor, either commit-ordered publishing through an outbox relay or a consumer-side "safe window" that ignores the newest few seconds.
- **Multiple carts and authentication:** a `Cart` entity owned by an authenticated user, a unique constraint on `(cart_id, product_id)`, and a per-cart lock instead of one global lock.
- **Authoritative product pricing:** clients send only a product ID and quantity, and name and price come from a product catalog or pricing service.
- **Outbox relay and message broker:** a relay process (or CDC such as Debezium) publishes `cart_event` rows to Kafka or RabbitMQ, partitioned by cart ID to keep per-cart ordering. Consumers then get push delivery, consumer groups and replay.
- **Retries and failure handling:** relay retries with backoff, dead-letter queues, and monitoring of consumer lag.
- **Idempotent consumers:** a globally unique event ID (for example, a UUID), with consumers recording processed IDs or storing cursors transactionally alongside their own state.
- **Checkout events:** a `CART_CHECKED_OUT` event carrying the cart contents and total, which payment processing would react to. Payment does not need individual item changes.
- **Other:** event retention and archiving, versioned event schemas (schema registry), a per-item `GET` endpoint with a `Location` header on `201`, and API documentation (OpenAPI).
