# Keel

**A payment system that keeps its books right and catches fraud, even while parts of it are failing.**

Java 25 · Spring Boot · PostgreSQL · Kafka · Python (scikit-learn, SHAP) · React · TypeScript · Three.js

![Keel walkthrough](docs/demo.gif)

[Watch the 75-second walkthrough in full quality](docs/demo.mp4)

## The problem

Moving a number between two accounts is easy. The hard part is the phone that retries, two payments racing for the
same money, a bank that never replies, and someone editing last month's records. Keel is built around those.

| Promise | How it is kept |
|---|---|
| A retried request pays once | The request key is claimed in the same transaction as the money |
| Money cannot be spent twice | Accounts are locked in a fixed order, and the database forbids overdrafts |
| Silence from another bank is not failure | The payment is UNKNOWN and the money stays reserved until there is a definite answer |
| History cannot be edited quietly | Records are append only and sealed in a hash chain |
| A fraud model cannot change unnoticed | A new one scores in shadow, and two people must agree to switch |

## A tour

### Sign in as a person
An analyst, an administrator or a customer. The server enforces what each one may see.

![Sign in](console/public/shots/login.png)

### Overview
Money moving between accounts in 3D. Held payments are red, and their light stops half way because the money has
not arrived. Click an account to isolate it, or a payment to see its history, ledger entries and risk.

![Overview](console/public/shots/overview.png)

### Under the hood
Send a real payment and follow it through the API, fraud scoring, database, event stream and audit chain, with the
time each step took.

![Under the hood](console/public/shots/hood.png)

### Stress lab
Take parts of the bank down, then attack it.

![Stress lab](console/public/shots/lab.png)

| Try | What happens |
|---|---|
| Send one payment 20 times at once | It is paid once |
| Race 40 payments for money that covers 10 | Exactly 10 succeed |
| Make the partner bank take money and lose its replies | Payments show UNKNOWN, then settle; nothing is sent twice |
| Stop the fraud service or the event stream | Rules take over; events wait and are delivered later |
| Launch a mule ring | The payments are held, with reasons |
| UPDATE the ledger | The database refuses |

### Review
Each held payment says why it was held, and a person releases or rejects it.

![Review](console/public/shots/review.png)

### Light and dark
![Dark theme](console/public/shots/dark.png)

## How it fits together

```mermaid
flowchart LR
    UI[React console] --> API[Payments API<br>Java, Spring Boot]
    AI[AI investigator<br>MCP server] -->|read and recommend only| API
    API --> FR[Fraud service<br>Python]
    API --> DB[(PostgreSQL<br>ledger and outbox)]
    DB --> K[Kafka]
    DB --> S[Audit hash chain]
    API --> B[Partner bank<br>simulated]
```

[Design](docs/DESIGN.md) · [Decisions and why](docs/adr) · [Requirements and tests](docs/REQUIREMENTS.md) ·
[Fraud models](docs/MODEL.md)

## Measured

On one Apple Silicon laptop running the load client, Keel, PostgreSQL, Kafka and the fraud service together:

- About **380 payments a second** with fraud scoring, p99 150 ms (16 clients, 1,000 accounts).
- **10 hard kills** during 627 payments: none lost, none repeated, books balanced.

macOS does not force PostgreSQL writes fully to disk by default, so treat speed as indicative. Fraud results are on
**synthetic** data: they compare the models with each other and say nothing about accuracy on real payments.

## Run it

Needs JDK 25, Node 24, Python 3.13, PostgreSQL 16 and Kafka (`brew install postgresql@16 kafka`).

```bash
./run.sh
```

The first run installs the Python and Node packages, trains the models and builds the console. Then open
http://localhost:8080.

```bash
./run.sh test                                   # Java and fraud-service tests
.venv/bin/python scripts/crash_test.py 10       # with ./run.sh running in another window
.venv/bin/python scripts/load_test.py           # likewise
node scripts/record_demo.mjs                    # re-record the walkthrough; needs Chrome and ffmpeg
```

Outside demo mode (`KEEL_DEMO=false`), set `KEEL_ADMIN_KEY` to create the first administrator, then
`POST /api/admin/clients` for other keys.

`investigator/server.py` is an MCP server. Point an assistant at it with `KEEL_INVESTIGATOR_KEY`; it can read held
payments, follow money and file a recommendation. The API refuses it everything else.

## Limits

A learning project, not a bank: one database, one currency, API keys and not single sign-on, a simulated partner
bank and a cut-down ISO 20022 message. Demo mode hands out its own staff keys, so never put real data in it.

`deploy/public/Dockerfile` packs everything into one container for a public demo (about 2 GB of memory). That image,
and the Compose, Kubernetes and Grafana files, have not been built or run yet.
