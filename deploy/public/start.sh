#!/usr/bin/env bash
set -euo pipefail
PG=/usr/lib/postgresql/16/bin
cd /app
"$PG/initdb" -D data/pg -U postgres --auth=trust >/dev/null
"$PG/pg_ctl" -D data/pg -w -o "-p 5432 -c listen_addresses=127.0.0.1 -c unix_socket_directories=''" -l data/pg.log start
"$PG/createdb" -h 127.0.0.1 -U postgres keel
cat > data/kafka.properties <<EOF
process.roles=broker,controller
node.id=1
controller.quorum.voters=1@127.0.0.1:9093
listeners=PLAINTEXT://127.0.0.1:9092,CONTROLLER://127.0.0.1:9093
advertised.listeners=PLAINTEXT://127.0.0.1:9092
controller.listener.names=CONTROLLER
log.dirs=/app/data/kafka
offsets.topic.replication.factor=1
transaction.state.log.replication.factor=1
transaction.state.log.min.isr=1
EOF
export KAFKA_HEAP_OPTS="-Xmx384m" LOG_DIR=/app/data/kafka-logs
/opt/kafka/bin/kafka-storage.sh format -t "$(/opt/kafka/bin/kafka-storage.sh random-uuid)" -c data/kafka.properties >/dev/null
/opt/kafka/bin/kafka-server-start.sh data/kafka.properties > data/kafka.log 2>&1 &
(cd fraud && OMP_NUM_THREADS=1 exec /app/venv/bin/uvicorn service:app --port 8001 --workers 2 --log-level warning) &
export KEEL_DB_URL=jdbc:postgresql://127.0.0.1:5432/keel KEEL_DEMO=true KEEL_PUBLIC=true KEEL_BIND=0.0.0.0 KEEL_PORT="${PORT:-7860}"
exec java -Xmx768m -jar app.jar
