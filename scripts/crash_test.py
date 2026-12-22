"""Kill the server with SIGKILL, again and again, while clients pay. Then count the money.

Needs PostgreSQL running (./run.sh starts it) and the jar built. Uses its own empty database.
    .venv/bin/python scripts/crash_test.py [kills]
"""

import hashlib
import os
import random
import subprocess
import sys
import threading
import time
import uuid
from pathlib import Path

import httpx

ROOT = Path(__file__).resolve().parent.parent
PG = os.environ.get("PG_BIN", "/opt/homebrew/opt/postgresql@16/bin")
DB, PORT, KILLS = "keel_crash_" + uuid.uuid4().hex[:8], 8090, int(sys.argv[1]) if len(sys.argv) > 1 else 10
URL = f"http://127.0.0.1:{PORT}"


def psql(sql, db=DB):
    out = subprocess.run([f"{PG}/psql", "-h", "127.0.0.1", "-p", "55432", "-U", "postgres", "-d", db, "-tAc", sql],
                         check=True, capture_output=True, text=True)
    return out.stdout.strip()


def start():
    env = os.environ | {"KEEL_DB_URL": f"jdbc:postgresql://127.0.0.1:55432/{DB}", "KEEL_PORT": str(PORT),
                        "KEEL_DEMO": "false", "KEEL_KAFKA_ENABLED": "false"}
    server = subprocess.Popen(["java", "-jar", str(ROOT / "core/build/libs/core.jar")], env=env,
                              stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    for _ in range(300):
        try:
            httpx.get(URL + "/actuator/health", timeout=1)
            return server
        except httpx.HTTPError:
            time.sleep(0.1)
    raise SystemExit("server did not start")


psql(f"CREATE DATABASE {DB}", "postgres")
server = start()
key = "crash-" + uuid.uuid4().hex
psql(f"INSERT INTO clients VALUES ('crash', '{hashlib.sha256(key.encode()).hexdigest()}', 'CUSTOMER')")
accounts = [int(psql("INSERT INTO accounts (name, owner_client, balance) VALUES ('c', 'crash', 0) RETURNING id").split()[0])
            for _ in range(6)]
# fund through the ledger so that reconciliation stays meaningful
cash = psql("SELECT id FROM accounts WHERE kind = 'CASH'")
for a in accounts:
    pid = uuid.uuid4()
    psql(f"BEGIN; INSERT INTO payments (id, from_account, to_account, amount, state, created_by, created_at) VALUES "
         f"('{pid}', {cash}, {a}, 100000000, 'POSTED', 'setup', now()); INSERT INTO entries (payment_id, account_id, amount) "
         f"VALUES ('{pid}', {cash}, -100000000), ('{pid}', {a}, 100000000); UPDATE accounts SET balance = balance - 100000000 "
         f"WHERE id = {cash}; UPDATE accounts SET balance = balance + 100000000 WHERE id = {a}; COMMIT")

done, confirmed, unanswered, errors = threading.Event(), {}, [0], []


def customer(seed):
    rng = random.Random(seed)
    with httpx.Client(base_url=URL, timeout=10) as web:
        while not done.is_set():
            a, b = rng.sample(accounts, 2)
            headers = {"Authorization": "Bearer " + key, "Idempotency-Key": uuid.uuid4().hex}
            body = {"fromAccount": a, "toAccount": b, "amount": rng.randint(1, 500)}
            while True:  # no reply means "unknown": retry with the same key until there is one
                try:
                    reply = web.post("/api/payments", json=body, headers=headers)
                    break
                except httpx.HTTPError:
                    unanswered[0] += 1
                    time.sleep(0.05)
            if reply.status_code != 201:
                errors.append(reply.text)
                return
            confirmed[headers["Idempotency-Key"]] = reply.json()["id"]


threads = [threading.Thread(target=customer, args=(n,)) for n in range(8)]
[t.start() for t in threads]
try:
    for _ in range(KILLS):
        target, deadline = len(confirmed) + 60, time.time() + 30
        while len(confirmed) < target and time.time() < deadline:
            time.sleep(0.02)
        server.kill()
        server.wait()
        server = start()
finally:
    done.set()
    [t.join(60) for t in threads]
    server.kill()
    server.wait()

saved = dict(line.split("|") for line in psql("SELECT key, payment_id FROM idempotency_keys WHERE client = 'crash'").split())
total = psql("SELECT sum(balance) FROM accounts")
drift = psql("SELECT count(*) FROM (SELECT a.id FROM accounts a LEFT JOIN entries e ON e.account_id = a.id "
             "GROUP BY a.id HAVING a.balance <> coalesce(sum(e.amount), 0)) x")
psql(f"DROP DATABASE {DB} WITH (FORCE)", "postgres")
assert not errors, errors[:3]
assert saved == confirmed, "a confirmed payment was lost, or one happened that nobody was told about"
assert total == "0" and drift == "0", (total, drift)
assert unanswered[0] > 0, "the kills interrupted nobody, so this proved nothing"
print(f"PASS: {len(confirmed)} payments, {KILLS} kills, {unanswered[0]} unanswered requests retried, books balance")
