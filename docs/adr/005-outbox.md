# Transactional outbox in front of Kafka
**Decision.** The event is written with the payment and published afterwards. The consumer ignores event ids it has stored.
**Cost.** Delivery is at least once and order is not guaranteed across payments.
