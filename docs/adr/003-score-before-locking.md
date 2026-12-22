# Score fraud before opening the transaction
**Decision.** The fraud service is called before any lock is taken, with a short timeout, a circuit breaker and rule-based fallback.
**Cost.** Payments arriving at the same instant do not see each other in their features, so a very fast burst can slip past the burst signal. Funds are still checked under the lock.
