# Hash chain sealed behind the payment path
**Decision.** Ledger entries and a snapshot of every payment change are append only and sealed in batches. An edited payment no longer matches its last snapshot.
**Cost.** The newest rows are unprotected until sealed (about a second). Someone with full database access could rebuild the chain unless its head is saved elsewhere. Verification reads the whole history, which would need checkpoints at real volume.
