"""Payments per second against a running demo server: .venv/bin/python scripts/load_test.py"""

import os
import random
import statistics
import subprocess
import time
import uuid
from concurrent.futures import ThreadPoolExecutor

import httpx

URL, COUNT, THREADS = "http://127.0.0.1:8080", 2000, 16
keys = httpx.get(URL + "/api/demo/session").json()
admin = {"Authorization": "Bearer " + keys["admin"]}
customer = {"Authorization": "Bearer " + keys["customer"]}
web = httpx.Client(base_url=URL, timeout=30, limits=httpx.Limits(max_connections=THREADS))

accounts = []
for n in range(1000):
    a = web.post("/api/admin/accounts", json={"name": f"load {n}", "owner": "demo-customer"}, headers=admin).json()["id"]
    web.post(f"/api/admin/accounts/{a}/deposits", json={"amount": 100_000_000},
             headers=admin | {"Idempotency-Key": uuid.uuid4().hex}).raise_for_status()
    accounts.append(a)

# Age the accounts: brand-new ones sending to each other look exactly like fraud.
subprocess.run([os.environ.get("PG_BIN", "/opt/homebrew/opt/postgresql@16/bin") + "/psql", "-h", "127.0.0.1", "-p", "55432",
                "-U", "postgres", "-d", "keel", "-qc",
                "UPDATE accounts SET created_at = now() - interval '1 year' WHERE name LIKE 'load %'"], check=True)

times, states = [], []


def pay(_):
    a, b = random.sample(accounts, 2)
    start = time.perf_counter()
    reply = web.post("/api/payments", json={"fromAccount": a, "toAccount": b, "amount": random.randint(100, 5000)},
             headers=customer | {"Idempotency-Key": uuid.uuid4().hex})
    reply.raise_for_status()
    states.append(reply.json()["state"])
    times.append((time.perf_counter() - start) * 1000)


start = time.perf_counter()
with ThreadPoolExecutor(THREADS) as pool:
    list(pool.map(pay, range(COUNT)))
q = statistics.quantiles(times, n=100)
print(f"{COUNT} payments, {THREADS} clients: {COUNT / (time.perf_counter() - start):.0f}/s, "
      f"p50 {q[49]:.0f} ms, p99 {q[98]:.0f} ms (fraud scoring included), "
      f"{states.count('HELD') / COUNT:.1%} held")
