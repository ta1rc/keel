# Silence from the partner bank is UNKNOWN, not failure
**Decision.** Funds stay reserved. Keel asks for the status and resends only if the partner has no record; the payment id makes resending safe.
**Instead of** refunding or resending on a timeout, either of which can move money twice.
**Cost.** Money can stay reserved for as long as the partner is down. There is no operator screen for cases stuck a long time.
