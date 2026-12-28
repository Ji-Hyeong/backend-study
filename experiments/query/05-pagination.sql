-- Q3. 깊은 페이지. OFFSET과 커서, 커서 조건을 쓰는 세 가지 형태를 비교한다.
\set cols 'SELECT id, member_id, status, amount, ordered_at FROM orders '
\set tail ' ORDER BY ordered_at DESC, id DESC LIMIT 50'
\set x 'EXPLAIN (ANALYZE, BUFFERS) '

BEGIN;
CREATE INDEX idx_orders_ordered_at_id ON orders (ordered_at, id);
ANALYZE orders;

SELECT ordered_at AS cur_at, id AS cur_id
FROM orders ORDER BY ordered_at DESC, id DESC OFFSET 499999 LIMIT 1 \gset

\echo '== OFFSET 500000'
:x :cols :tail OFFSET 500000;
:x :cols :tail OFFSET 500000;

\echo '== 커서: 행 비교'
:x :cols WHERE (ordered_at, id) < (:'cur_at', :cur_id) :tail;
:x :cols WHERE (ordered_at, id) < (:'cur_at', :cur_id) :tail;

\echo '== 커서: OR'
:x :cols WHERE ordered_at < :'cur_at' OR (ordered_at = :'cur_at' AND id < :cur_id) :tail;
:x :cols WHERE ordered_at < :'cur_at' OR (ordered_at = :'cur_at' AND id < :cur_id) :tail;

\echo '== 커서: 범위 조건을 앞에 둔 OR'
:x :cols WHERE ordered_at <= :'cur_at' AND (ordered_at < :'cur_at' OR id < :cur_id) :tail;
:x :cols WHERE ordered_at <= :'cur_at' AND (ordered_at < :'cur_at' OR id < :cur_id) :tail;
ROLLBACK;
