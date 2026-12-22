# Requirements and how each is checked

| Requirement | Checked by |
|---|---|
| A retried request pays once | `twentyRetriesPayOnce` |
| Money cannot be spent twice | `aRaceCannotOverspend` |
| Opposite payments do not deadlock | `oppositePaymentsDoNotDeadlock` |
| No customer can spend bank or other people's money | `nobodyCanSpendFromTheBankOrFromSomeoneElse` |
| No customer can see other people's accounts | `theApiHidesOtherPeoplesAccounts` |
| A rejected fraud attempt stays suspicious | `aRejectedAttemptDoesNotMakeThePayeeFamiliar` |
| Held money is reserved and decided once | `heldMoneyIsReservedAndDecidedOnce` |
| Partner outage and lost replies are safe | `anOutageLeaves…`, `lostRepliesNeverSendMoneyTwice` |
| History cannot be edited unnoticed | `theDatabaseRefusesToEditHistory`, `anEditedPaymentRecordIsDetected` |
| A hard-killed server loses and repeats nothing | `scripts/crash_test.py` |
