# Row locks in account id order
**Decision.** Lock both accounts, lowest id first, so opposite payments queue instead of deadlocking. A database constraint also forbids customer overdrafts.
**Instead of** SERIALIZABLE isolation, which turns contention into retries.
**Cost.** Payments on one busy account run one at a time.
