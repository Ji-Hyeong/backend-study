-- Q1. 내 최근 주문 20건
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, status, amount, ordered_at FROM orders
WHERE member_id = 4242 ORDER BY ordered_at DESC LIMIT 20;

-- Q2. 어드민: 처리 대기 주문을 오래된 순으로 50건
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, member_id, amount, ordered_at FROM orders
WHERE status = 'PENDING' ORDER BY ordered_at LIMIT 50;

-- Q3. 어드민: 전체 주문 목록의 깊은 페이지
EXPLAIN (ANALYZE, BUFFERS)
SELECT id, member_id, status, amount, ordered_at FROM orders
ORDER BY ordered_at DESC, id DESC OFFSET 500000 LIMIT 50;
