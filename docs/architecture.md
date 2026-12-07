# Order processing architecture

The application is an event-driven order flow built from six Spring Boot services.
The [README](../README.md#architecture) contains the system diagram, runtime ports,
and service responsibilities.

## Service boundaries

- **API gateway:** the client entry point; routes requests, validates JWTs, applies
  Redis rate limits, and propagates correlation IDs.
- **Auth:** owns accounts, issues RS256 JWTs, and publishes JWKS.
- **Order:** owns orders, coordinates the Saga, and tracks refund recovery.
- **Inventory:** owns products, stock, reservations, and durable release intents.
- **Payment:** authorizes and refunds payments through Stripe or the explicit
  simulated provider.
- **Notification:** records and sends order-status emails.

Each stateful service owns a separate PostgreSQL database and database user.
Services do not query one another's tables. Kafka carries the order workflow;
synchronous calls handle lookups such as product pricing and reconciliation.

## Order lifecycle and compensation

1. An order starts as `PENDING`; `OrderCreated` asks inventory to reserve stock.
2. `StockRejected` rejects the order. `StockReserved` requests payment.
3. `PaymentCompleted` confirms the order and commits stock. `PaymentFailed`
   cancels it and releases stock.
4. Cancelling a confirmed order requests a refund and releases stock; the order
   remains `CANCELLATION_PENDING` until `PaymentRefunded` completes cancellation.
5. A payment that arrives after cancellation still triggers a refund. Refund
   status and retry timing are persisted independently of the final order state.

See the [Saga flow](../README.md#the-order-saga) for late events, timeouts, and
refund recovery.

## Consistency and failure handling

- The transactional outbox commits each state change and its outgoing event in
  one local transaction. A relay publishes committed events to Kafka.
- Idempotent consumers record processed event IDs in the same transaction as
  their domain changes.
- Retries and dead letter topics isolate messages that cannot be processed.
- Stock locking and optimistic version checks prevent overselling. Per-order
  PostgreSQL advisory locks serialize reservation, release, and commit operations.
- Durable release intents prevent a delayed order event from recreating a
  reservation after cancellation.
- Correlation IDs and tracing headers connect HTTP requests, Kafka messages, and
  outbox publication.

The [reliability documentation](../README.md#reliability-patterns) explains the
implementation and the [test suite](../README.md#tests) exercises these guarantees.
