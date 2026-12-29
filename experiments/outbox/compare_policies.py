# 실행: pip install psycopg2-binary 후 빈 PostgreSQL 데이터베이스 outboxlab을 만들고 접속 정보를 맞춰 실행한다. outbox 테이블을 지우고 다시 만든다.
# 정책별 비교. 시간은 가상 시각(초). 장애 A: 1~120초 동안 브로커 전체 실패. 장애 B: 1번 메시지는 항상 실패.
import psycopg2
c=psycopg2.connect(host='127.0.0.1',dbname='outboxlab',user='lab',password='lab'); c.autocommit=True; q=c.cursor()
def run(name,outage,poison,order="id",stop=True,cap=None,backoff=None,end=3600):
    q.execute("""drop table if exists outbox; create table outbox(id int primary key,status text not null default 'PENDING',
    lease_until int,next_at int not null default 0,attempts int not null default 0); insert into outbox(id) select generate_series(1,100)""")
    calls=0; healthy_done=None
    for now in range(1,end+1):
        q.execute(f"select id from outbox where (status='PENDING' and next_at<=%s) or (status='PUBLISHING' and lease_until<%s) order by {order} limit 100",(now,now))
        ids=[r[0] for r in q.fetchall()]
        if ids: q.execute("update outbox set status='PUBLISHING',lease_until=%s,attempts=attempts+1 where id=any(%s)",(now+30,ids))
        for i in ids:
            calls+=1
            if (outage and now<=120) or (poison and i==1):
                q.execute("select attempts from outbox where id=%s",(i,)); a=q.fetchone()[0]
                if cap and a>=cap: q.execute("update outbox set status='DEAD' where id=%s",(i,))
                else: q.execute("update outbox set status='PENDING',lease_until=null,next_at=%s where id=%s",(now+(backoff(a) if backoff else 0),i))
                if stop: break
            else: q.execute("update outbox set status='PUBLISHED',lease_until=null where id=%s",(i,))
        if healthy_done is None:
            q.execute("select count(*) from outbox where id>1 and status='PUBLISHED'")
            if q.fetchone()[0]==99: healthy_done=now
    q.execute("select status,count(*) from outbox group by 1 order by 1"); s=dict(q.fetchall())
    q.execute("select attempts from outbox where id=1")
    print(f"{name:<34} 멀쩡한 99건 완료={healthy_done}초  1번 시도={q.fetchone()[0]}  발행 호출={calls}  최종={s}")
exp=lambda a:min(2**a,300)
print("[B] 1번만 영영 실패")
run("현재",0,1)
run("시도 적은 순 (throw 유지)",0,1,order="attempts,id")
run("시도 적은 순 + 다음으로 넘어감",0,1,order="attempts,id",stop=False)
run("넘어감 + 백오프 + 10회 한도",0,1,stop=False,cap=10,backoff=exp)
print("[A] 120초 동안 전체 실패")
run("시도 적은 순 + 다음으로 넘어감",1,0,order="attempts,id",stop=False)
run("넘어감 + 10회 한도, 백오프 없음",1,0,stop=False,cap=10)
run("넘어감 + 백오프 + 10회 한도",1,0,stop=False,cap=10,backoff=exp)
