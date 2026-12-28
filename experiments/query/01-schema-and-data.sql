-- 회원 10만 명, 주문 100만 건. PK 외에는 인덱스를 만들지 않는다.
DROP TABLE IF EXISTS orders, member;

CREATE TABLE member (
    id         bigint PRIMARY KEY,
    name       text        NOT NULL,
    created_at timestamptz NOT NULL
);

CREATE TABLE orders (
    id         bigint PRIMARY KEY,
    member_id  bigint      NOT NULL,
    status     text        NOT NULL,
    amount     integer     NOT NULL,
    ordered_at timestamptz NOT NULL
);

SELECT setseed(0.42);

INSERT INTO member
SELECT i, 'member-' || i, timestamptz '2025-01-01 00:00+09' + random() * interval '700 days'
FROM generate_series(1, 100000) i;

-- 상태는 한쪽으로 치우치게 만든다: PAID 95%, CANCELED 4%, PENDING 1%
INSERT INTO orders
SELECT i,
       1 + floor(random() * 100000)::bigint,
       CASE WHEN s < 0.95 THEN 'PAID' WHEN s < 0.99 THEN 'CANCELED' ELSE 'PENDING' END,
       1000 + floor(random() * 99000)::int,
       timestamptz '2025-01-01 00:00+09' + random() * interval '700 days'
FROM (SELECT i, random() AS s FROM generate_series(1, 1000000) i) t;

VACUUM ANALYZE member;
VACUUM ANALYZE orders;
