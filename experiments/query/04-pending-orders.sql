-- Q2. 처리 대기 주문. 전체의 1%만 담는 부분 인덱스를 복합 인덱스와 비교한다.
\set eq 'SELECT id, member_id, amount, ordered_at FROM orders WHERE status = ''PENDING'' ORDER BY ordered_at LIMIT 50;'
\set notin 'SELECT id, member_id, amount, ordered_at FROM orders WHERE status NOT IN (''PAID'', ''CANCELED'') ORDER BY ordered_at LIMIT 50;'
\set x 'EXPLAIN (ANALYZE, BUFFERS) '

BEGIN;
\echo '== (status, ordered_at)'
CREATE INDEX idx_full ON orders (status, ordered_at);
ANALYZE orders;
:x :eq
:x :eq
:x :notin
:x :notin
SELECT pg_size_pretty(pg_relation_size('idx_full')) AS index_size;
DROP INDEX idx_full;

\echo '== (ordered_at) WHERE status = PENDING'
CREATE INDEX idx_orders_pending_ordered_at ON orders (ordered_at) WHERE status = 'PENDING';
ANALYZE orders;
:x :eq
:x :eq
SELECT pg_size_pretty(pg_relation_size('idx_orders_pending_ordered_at')) AS index_size;

\echo '== 값을 모르는 계획(generic plan)에서는 부분 인덱스를 쓰지 못한다'
SET LOCAL plan_cache_mode = force_generic_plan;
PREPARE by_status(text) AS
SELECT id, member_id, amount, ordered_at FROM orders WHERE status = $1 ORDER BY ordered_at LIMIT 50;
:x EXECUTE by_status('PENDING');
:x EXECUTE by_status('PENDING');
ROLLBACK;
DEALLOCATE ALL;
