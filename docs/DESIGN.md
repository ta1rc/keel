# Design

```
React console ─► Keel (Java, Spring Boot) ─► PostgreSQL (ledger, outbox, audit chain)
                   │            │
                   │            └─ outbox relay ─► Kafka ─► activity consumer
                   ├─► Fraud service (Python): champion decides, challenger shadows
                   ├─► Partner bank (simulated): slow, lost replies, down
                   └◄─ Investigator (MCP server): reads and recommends only
```

Keel is one application with clear parts, not many microservices. The fraud service is separate because
it is another language; the partner bank stands for another company (it runs in the same process here).

The decisions, with what each costs, are in [adr/](adr). How requirements map to tests: [REQUIREMENTS.md](REQUIREMENTS.md).
