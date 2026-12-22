# Claim the idempotency key inside the payment's transaction
**Decision.** The key is inserted under a unique index in the same transaction as the money. A concurrent duplicate waits, then replays the result. A crash rolls the claim back, so a retry works.
**Instead of** a cache such as Redis, which can disagree with the database after a crash.
**Cost.** A waiting duplicate holds a database connection.
