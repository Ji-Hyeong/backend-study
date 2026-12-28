-- Q1. 회원의 최근 주문. 주문 10건인 회원과 5만 건인 회원으로 단일/복합 인덱스를 비교한다.
\set small 'SELECT id, status, amount, ordered_at FROM orders WHERE member_id = 4242 ORDER BY ordered_at DESC LIMIT 20;'
\set heavy 'SELECT id, status, amount, ordered_at FROM orders WHERE member_id = 999999 ORDER BY ordered_at DESC LIMIT 20;'
\set x 'EXPLAIN (ANALYZE, BUFFERS) '

BEGIN;
INSERT INTO orders
SELECT 2000000 + i, 999999, 'PAID', 1000, timestamptz '2025-01-01 00:00+09' + random() * interval '700 days'
FROM generate_series(1, 50000) i;

\echo '== (member_id)'
CREATE INDEX idx_single ON orders (member_id);
ANALYZE orders;
:x :small
:x :small
:x :heavy
:x :heavy
SELECT pg_size_pretty(pg_relation_size('idx_single')) AS index_size;
DROP INDEX idx_single;

\echo '== (ordered_at, member_id)'
CREATE INDEX idx_reversed ON orders (ordered_at, member_id);
ANALYZE orders;
:x :small
:x :small
DROP INDEX idx_reversed;

\echo '== (member_id, ordered_at)'
CREATE INDEX idx_orders_member_ordered_at ON orders (member_id, ordered_at);
ANALYZE orders;
:x :small
:x :small
:x :heavy
:x :heavy
SELECT pg_size_pretty(pg_relation_size('idx_orders_member_ordered_at')) AS index_size;
ROLLBACK;
