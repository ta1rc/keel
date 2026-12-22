#!/usr/bin/env bash
# Starts everything on this machine: PostgreSQL, Kafka, the fraud service and Keel.
#   ./run.sh         start (Ctrl-C stops all)
#   ./run.sh test    run every test
set -euo pipefail
cd "$(dirname "$0")"
export LC_ALL=en_US.UTF-8
PG=${PG_BIN:-/opt/homebrew/opt/postgresql@16/bin}
KAFKA=${KAFKA_BIN:-/opt/homebrew/opt/kafka/bin}
mkdir -p .data
PIDS=()

stop() {
  for pid in ${PIDS[@]+"${PIDS[@]}"}; do kill "$pid" 2>/dev/null || true; done
  wait 2>/dev/null || true
  "$PG/pg_ctl" -D .data/pg -m fast stop >/dev/null 2>&1 || true
}
trap stop EXIT

[ -d .data/pg ] || "$PG/initdb" -D .data/pg -U postgres --auth=trust -E UTF8 >/dev/null
"$PG/pg_ctl" -D .data/pg -l .data/pg.log -w start \
  -o "-p 55432 -c listen_addresses=127.0.0.1 -c unix_socket_directories='' -c max_connections=200" >/dev/null
"$PG/psql" -h 127.0.0.1 -p 55432 -U postgres -tAc "SELECT 1 FROM pg_database WHERE datname='keel'" | grep -q 1 ||
  "$PG/createdb" -h 127.0.0.1 -p 55432 -U postgres keel

[ -d .venv ] || { python3 -m venv .venv; .venv/bin/pip install -q -r fraud/requirements.txt -r investigator/requirements.txt; }
[ -f fraud/models.joblib ] || { ./gradle-run :core:dataset; .venv/bin/python fraud/train.py; }
[ -f core/src/main/resources/static/index.html ] || (cd console && npm install && npm run build)

if [ "${1:-}" = test ]; then
  ./gradle-run :core:test
  (cd fraud && ../.venv/bin/pytest -q)
  exit
fi

cat > .data/kafka.properties <<EOF
process.roles=broker,controller
node.id=1
controller.quorum.voters=1@127.0.0.1:9093
listeners=PLAINTEXT://127.0.0.1:9092,CONTROLLER://127.0.0.1:9093
advertised.listeners=PLAINTEXT://127.0.0.1:9092
controller.listener.names=CONTROLLER
log.dirs=$PWD/.data/kafka
num.partitions=3
offsets.topic.replication.factor=1
transaction.state.log.replication.factor=1
transaction.state.log.min.isr=1
EOF
[ -f .data/kafka/meta.properties ] ||
  "$KAFKA/kafka-storage" format -t "$("$KAFKA/kafka-storage" random-uuid)" -c .data/kafka.properties >/dev/null
"$KAFKA/kafka-server-start" .data/kafka.properties >.data/kafka.log 2>&1 &
PIDS+=($!)

(cd fraud && OMP_NUM_THREADS=1 exec ../.venv/bin/uvicorn service:app --port 8001 --workers 4 --log-level warning) &
PIDS+=($!)

./gradle-run :core:bootJar
KEEL_DEMO=${KEEL_DEMO:-true} java -jar core/build/libs/core.jar &
PIDS+=($!)
echo "Keel is starting at http://localhost:${KEEL_PORT:-8080}"
wait "${PIDS[2]}"
