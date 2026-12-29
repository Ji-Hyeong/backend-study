package com.jihyeong.study.transaction.outbox

import com.jihyeong.study.transaction.support.StudyStepLogger.scenario
import com.jihyeong.study.transaction.support.StudyStepLogger.state
import com.jihyeong.study.transaction.support.StudyStepLogger.step
import java.time.Instant
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import

@SpringBootTest
@Import(OutboxTestConfiguration::class)
class OutboxRelayFailureTests @Autowired constructor(
	private val orderOutboxService: OrderOutboxService,
	private val outboxRelay: OutboxRelay,
	private val outboxClaimService: OutboxClaimService,
	private val outboxEventRepository: OutboxEventRepository,
	private val eventPublisher: CapturingStudyEventPublisher,
	private val deadLetterNotifier: CapturingDeadLetterNotifier,
	private val publicationStore: ControllableOutboxPublicationStore,
) {

	@BeforeEach
	fun setUp() {
		outboxEventRepository.deleteAll()
		eventPublisher.clear()
		deadLetterNotifier.notifiedEventIds.clear()
		publicationStore.failNextMark = false
	}

	@Test
	fun `맨 앞 이벤트가 계속 실패해도 뒤의 이벤트는 발행된다`() {
		scenario("Poison Message: 한 이벤트의 실패가 나머지를 막지 않는다")
		val poison = createRejectedOrder()
		val healthy = List(3) { orderOutboxService.createOrder("ticket-$it") }

		step(1, "가장 먼저 저장된 이벤트를 브로커가 거절한다.")
		val published = outboxRelay.relayPending()

		state("published={}, poisonStatus={}", published, find(poison).status)
		assertThat(published).isEqualTo(3)
		assertThat(eventPublisher.publishedMessages.map { it.eventId }).containsExactlyElementsOf(healthy.map { it.eventId })
		assertThat(find(poison).status).isEqualTo(OutboxEventStatus.PENDING)
		assertThat(find(poison).lastError).isEqualTo("브로커가 메시지를 거절했습니다")
	}

	@Test
	fun `실패한 이벤트는 백오프 시각이 지나야 다시 시도한다`() {
		scenario("Backoff: 실패 직후에는 다시 시도하지 않는다")
		val poison = createRejectedOrder()
		val start = Instant.now()

		outboxRelay.relayPending(now = start)
		step(1, "첫 실패 뒤 간격은 2초다. 1초 뒤에는 claim하지 않는다.")
		outboxRelay.relayPending(now = start.plusSeconds(1))
		assertThat(find(poison).publishAttempts).isEqualTo(1)

		step(2, "간격이 지나면 다시 시도하고, 브로커가 회복됐으면 발행한다.")
		eventPublisher.rejectedAggregateIds.clear()
		assertThat(outboxRelay.relayPending(now = start.plusSeconds(3))).isEqualTo(1)
		assertThat(find(poison).status).isEqualTo(OutboxEventStatus.PUBLISHED)
	}

	@Test
	fun `한도를 넘긴 이벤트는 격리하고 한 번 알린 뒤 다시 넣을 수 있다`() {
		scenario("Dead Letter: 격리, 알림, 재처리")
		val poison = createRejectedOrder()
		var now = Instant.now()

		step(1, "한도까지 실패하면 DEAD로 바꾸고 운영자에게 알린다.")
		repeat(OutboxRetryPolicy.MAX_ATTEMPTS + 2) {
			outboxRelay.relayPending(now = now)
			now = now.plusSeconds(301)
		}
		state("status={}, attempts={}, notified={}", find(poison).status, find(poison).publishAttempts, deadLetterNotifier.notifiedEventIds.size)
		assertThat(find(poison).status).isEqualTo(OutboxEventStatus.DEAD)
		assertThat(find(poison).publishAttempts).isEqualTo(OutboxRetryPolicy.MAX_ATTEMPTS)
		assertThat(deadLetterNotifier.notifiedEventIds).containsExactly(poison)

		step(2, "원인을 고친 뒤 다시 넣으면 같은 eventId로 발행한다.")
		eventPublisher.rejectedAggregateIds.clear()
		assertThat(outboxClaimService.requeueDead(poison)).isTrue()
		assertThat(outboxRelay.relayPending(now = now)).isEqualTo(1)
		assertThat(eventPublisher.publishedMessages.map { it.eventId }).containsExactly(poison)
		assertThat(outboxClaimService.requeueDead(poison)).isFalse()
	}

	private fun createRejectedOrder(): String {
		val created = orderOutboxService.createOrder("rejected")
		eventPublisher.rejectedAggregateIds += created.orderId.toString()
		return created.eventId
	}

	private fun find(eventId: String): OutboxEvent = requireNotNull(outboxEventRepository.findByEventId(eventId))
}
