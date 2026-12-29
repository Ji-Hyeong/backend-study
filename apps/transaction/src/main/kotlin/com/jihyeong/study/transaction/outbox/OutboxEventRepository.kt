package com.jihyeong.study.transaction.outbox

import java.time.Instant
import org.springframework.data.domain.Pageable
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.repository.query.Param

interface OutboxEventRepository : JpaRepository<OutboxEvent, Long> {

	fun findAllByStatusOrderByIdAsc(status: OutboxEventStatus): List<OutboxEvent>

	fun findByEventId(eventId: String): OutboxEvent?

	@Query("select event.id from OutboxEvent event where (event.status = :pending and (event.nextAttemptAt is null or event.nextAttemptAt <= :now)) or (event.status = :publishing and event.leaseExpiresAt < :now) order by event.id")
	fun findClaimableIds(@Param("now") now: Instant, @Param("pending") pending: OutboxEventStatus, @Param("publishing") publishing: OutboxEventStatus, pageable: Pageable): List<Long>

	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("update OutboxEvent event set event.status = :publishing, event.leaseOwner = :workerId, event.leaseExpiresAt = :leaseExpiresAt, event.publishAttempts = event.publishAttempts + 1 where event.id = :eventId and ((event.status = :pending and (event.nextAttemptAt is null or event.nextAttemptAt <= :now)) or (event.status = :publishing and event.leaseExpiresAt < :now))")
	fun claim(@Param("eventId") eventId: Long, @Param("workerId") workerId: String, @Param("now") now: Instant, @Param("leaseExpiresAt") leaseExpiresAt: Instant, @Param("pending") pending: OutboxEventStatus, @Param("publishing") publishing: OutboxEventStatus): Int

	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("update OutboxEvent event set event.status = :nextStatus, event.nextAttemptAt = :nextAttemptAt, event.lastError = :lastError, event.leaseOwner = null, event.leaseExpiresAt = null where event.eventId = :eventId and event.status = :publishing and event.leaseOwner = :workerId")
	fun recordFailure(@Param("eventId") eventId: String, @Param("workerId") workerId: String, @Param("nextStatus") nextStatus: OutboxEventStatus, @Param("nextAttemptAt") nextAttemptAt: Instant?, @Param("lastError") lastError: String?, @Param("publishing") publishing: OutboxEventStatus): Int

	@Modifying(clearAutomatically = true, flushAutomatically = true)
	@Query("update OutboxEvent event set event.status = :pending, event.publishAttempts = 0, event.nextAttemptAt = null where event.eventId = :eventId and event.status = :dead")
	fun requeueDead(@Param("eventId") eventId: String, @Param("pending") pending: OutboxEventStatus, @Param("dead") dead: OutboxEventStatus): Int
}
