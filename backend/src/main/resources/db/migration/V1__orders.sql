-- Write model: текущий агрегат + события в одной транзакции (Transactional Outbox).
CREATE TABLE orders (
 id uuid PRIMARY KEY, idempotency_key varchar(100) NOT NULL UNIQUE,
 request_hash varchar(64) NOT NULL, status varchar(32) NOT NULL, version bigint NOT NULL,
 total_cents integer NOT NULL CHECK(total_cents > 0), items jsonb NOT NULL,
 address varchar(300) NOT NULL, created_at timestamptz NOT NULL DEFAULT now(),
 updated_at timestamptz NOT NULL DEFAULT now(), due_at timestamptz,
 progress integer NOT NULL DEFAULT 0, trace_id varchar(64) NOT NULL
);
CREATE INDEX orders_due ON orders(due_at) WHERE status IN ('COOKING','IN_TRANSIT');
CREATE TABLE outbox (
 id bigserial PRIMARY KEY, order_id uuid NOT NULL REFERENCES orders(id),
 payload jsonb NOT NULL, routing_key varchar(30), kafka_sent boolean NOT NULL DEFAULT false,
 rabbit_sent boolean NOT NULL DEFAULT false, created_at timestamptz NOT NULL DEFAULT now()
);
CREATE INDEX outbox_pending ON outbox(id) WHERE NOT kafka_sent OR NOT rabbit_sent;
-- Read model: отдельная схема и денормализованный JSON. API не читает orders при GET.
CREATE SCHEMA projection;
CREATE TABLE projection.order_view (
 id uuid PRIMARY KEY, version bigint NOT NULL, payload jsonb NOT NULL,
 updated_at timestamptz NOT NULL DEFAULT now()
);
CREATE TABLE projection.events (
 order_id uuid NOT NULL, version bigint NOT NULL, payload jsonb NOT NULL,
 created_at timestamptz NOT NULL DEFAULT now(), PRIMARY KEY(order_id, version)
);
CREATE INDEX projection_events_time ON projection.events(created_at DESC);
