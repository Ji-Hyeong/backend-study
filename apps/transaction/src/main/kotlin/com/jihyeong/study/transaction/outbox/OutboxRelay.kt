package com.jihyeong.study.transaction.outbox

import java.time.Instant
import java.time.Duration
import java.util.UUID
import java.util.concurrent.ExecutionException
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.beans.factory.annotation.Value
import org.springframework.kafka.core.KafkaTemplate
import org.springframework.stereotype.Component
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

/** 실제 브로커 어댑터의 포트다. Outbox relay는 전송 구현과 결합하지 않는다. */
interface StudyEventPublisher {
	fun publish(message: StudyEventMessage)
}

/**
 * 로컬 실행용 발행 어댑터다. 실제 Kafka, SQS, Service Bus 구현은 이 포트를 대체한다.
 * 발행 완료 표시는 브로커 호출 이후에 별도 트랜잭션으로 수행한다.
 */
@Component
@ConditionalOnProperty(name = ["study.outbox.kafka.enabled"], havingValue = "false", matchIfMissing = true)
class LoggingStudyEventPublisher : StudyEventPublisher {

	override fun publish(message: StudyEventMessage) {
		log.info("로컬 브로커 발행: eventId={}, type={}, aggregateId={}, version={}", message.eventId, message.eventType, message.aggregateId, message.aggregateVersion)
	}

	private companion object {
		val log = LoggerFactory.getLogger(LoggingStudyEventPublisher::class.java)
	}
}

/**
 * Kafka 발행 어댑터다. aggregateId를 record key로 사용해 같은 aggregate의 이벤트가 같은
 * 파티션에 기록되도록 한다. relay는 브로커 ACK 이후에만 Outbox를 PUBLISHED로 전이한다.
 */
@Component
@ConditionalOnProperty(name = ["study.outbox.kafka.enabled"], havingValue = "true")
class KafkaStudyEventPublisher(
	private val kafkaTemplate: KafkaTemplate<String, StudyEventMessage>,
	@Value("\${study.outbox.kafka.topic}") private val topic: String,
) : StudyEventPublisher {

	override fun publish(message: StudyEventMessage) {
		try {
			kafkaTemplate.send(topic, message.aggregateId, message).get()
			log.info("Kafka 브로커 ACK 수신: topic={}, eventId={}, aggregateId={}, version={}", topic, message.eventId, message.aggregateId, message.aggregateVersion)
		} catch (exception: InterruptedException) {
			Thread.currentThread().interrupt()
			throw IllegalStateException("Kafka 발행 대기 중 인터럽트가 발생했습니다: eventId=${message.eventId}", exception)
		} catch (exception: ExecutionException) {
			throw IllegalStateException("Kafka 브로커 발행에 실패했습니다: eventId=${message.eventId}", exception.cause)
		}
	}

	private companion object {
		val log = LoggerFactory.getLogger(KafkaStudyEventPublisher::class.java)
	}
}

/** 브로커 전송과 완료 상태 저장 사이의 장애 창을 명시적으로 분리한 포트다. */
interface OutboxPublicationStore {
	fun markPublished(eventId: String, workerId: String)
}

@Component
class JpaOutboxPublicationStore(
	private val outboxEventRepository: OutboxEventRepository,
) : OutboxPublicationStore {

	@Transactional
	override fun markPublished(eventId: String, workerId: String) {
		val event = outboxEventRepository.findByEventId(eventId) ?: error("Outbox 이벤트를 찾을 수 없습니다: $eventId")
		if (event.status == OutboxEventStatus.PUBLISHED) return
		event.markPublished(workerId, Instant.now())
		log.info("Outbox 발행 완료 기록 커밋 예정: eventId={}", eventId)
	}

	private companion object {
		val log = LoggerFactory.getLogger(JpaOutboxPublicationStore::class.java)
	}
}

@Component
class LoggingOutboxDeadLetterNotifier : OutboxDeadLetterNotifier {

	override fun notify(event: ClaimedOutboxEvent, cause: Throwable) {
		log.error("Outbox 이벤트 격리: eventId={}, type={}, aggregateId={}, attempts={}", event.eventId, event.message.eventType, event.message.aggregateId, event.attempts, cause)
	}

	private companion object {
		val log = LoggerFactory.getLogger(LoggingOutboxDeadLetterNotifier::class.java)
	}
}

data class ClaimedOutboxEvent(val eventId: String, val message: StudyEventMessage, val attempts: Int)

@Service
class OutboxClaimService(
	private val outboxEventRepository: OutboxEventRepository,
) {
	@Transactional
	fun claim(workerId: String, now: Instant, limit: Int = 100): List<ClaimedOutboxEvent> {
		val leaseExpiresAt = now.plus(LEASE_DURATION)
		return outboxEventRepository.findClaimableIds(now, OutboxEventStatus.PENDING, OutboxEventStatus.PUBLISHING, org.springframework.data.domain.PageRequest.of(0, limit)).mapNotNull { id ->
			if (outboxEventRepository.claim(id, workerId, now, leaseExpiresAt, OutboxEventStatus.PENDING, OutboxEventStatus.PUBLISHING) == 0) null
			else outboxEventRepository.findById(id).orElseThrow().let { ClaimedOutboxEvent(it.eventId, it.toMessage(), it.publishAttempts) }
		}
	}

	/** 현재 worker가 점유한 이벤트만 갱신한다. 이번 실패로 격리했으면 true를 돌려준다. */
	@Transactional
	fun recordFailure(event: ClaimedOutboxEvent, workerId: String, cause: Throwable, now: Instant): Boolean {
		val delay = OutboxRetryPolicy.delayAfter(event.attempts)
		val nextStatus = if (delay == null) OutboxEventStatus.DEAD else OutboxEventStatus.PENDING
		val lastError = (cause.message ?: cause.javaClass.name).take(LAST_ERROR_LENGTH)
		val updated = outboxEventRepository.recordFailure(event.eventId, workerId, nextStatus, delay?.let(now::plus), lastError, OutboxEventStatus.PUBLISHING)
		return updated == 1 && nextStatus == OutboxEventStatus.DEAD
	}

	/** 원인을 고친 뒤 운영자가 호출한다. eventId가 같으므로 이미 전달됐더라도 소비자 Inbox가 중복을 막는다. */
	@Transactional
	fun requeueDead(eventId: String): Boolean =
		outboxEventRepository.requeueDead(eventId, OutboxEventStatus.PENDING, OutboxEventStatus.DEAD) == 1

	private companion object {
		val LEASE_DURATION: Duration = Duration.ofSeconds(30)
		const val LAST_ERROR_LENGTH = 500
	}
}

@Service
class OutboxRelay(
	private val outboxClaimService: OutboxClaimService,
	private val eventPublisher: StudyEventPublisher,
	private val publicationStore: OutboxPublicationStore,
	private val deadLetterNotifier: OutboxDeadLetterNotifier,
) {

	/**
	 * 전송 성공 뒤 완료 기록 전에 중단되면 이벤트는 다시 발행된다. 이 메서드는 중복을 제거하지 않고
	 * at-least-once 발행을 보장하며, 중복 방어는 소비자 Inbox가 담당한다.
	 *
	 * 한 이벤트의 실패가 뒤의 이벤트를 막지 않도록 실패를 기록하고 다음 이벤트로 넘어간다.
	 * 발행까지 끝난 이벤트 수를 돌려준다.
	 */
	fun relayPending(workerId: String = instanceWorkerId, now: Instant = Instant.now()): Int {
		var published = 0
		for (event in outboxClaimService.claim(workerId, now)) {
			try {
				log.info("Outbox 브로커 전송 시작: eventId={}, workerId={}, attempts={}", event.eventId, workerId, event.attempts)
				eventPublisher.publish(event.message)
				publicationStore.markPublished(event.eventId, workerId)
				published++
			} catch (exception: RuntimeException) {
				handleFailure(event, workerId, exception, now)
				// 종료 신호를 받았으면 남은 이벤트를 실패로 세지 않는다. lease가 만료되면 다른 worker가 이어받는다.
				if (Thread.currentThread().isInterrupted) return published
			}
		}
		return published
	}

	private fun handleFailure(event: ClaimedOutboxEvent, workerId: String, cause: RuntimeException, now: Instant) {
		log.warn("Outbox 발행 실패: eventId={}, attempts={}, cause={}", event.eventId, event.attempts, cause.message)
		if (!outboxClaimService.recordFailure(event, workerId, cause, now)) return
		try {
			deadLetterNotifier.notify(event, cause)
		} catch (exception: RuntimeException) {
			// 알림 실패가 나머지 이벤트 발행을 막지 않게 한다. 격리 상태는 DB에 남아 있다.
			log.error("Outbox 격리 알림 실패: eventId={}", event.eventId, exception)
		}
	}

	private companion object {
		val log = LoggerFactory.getLogger(OutboxRelay::class.java)
	}

	private val instanceWorkerId = "relay-${UUID.randomUUID()}"
}
