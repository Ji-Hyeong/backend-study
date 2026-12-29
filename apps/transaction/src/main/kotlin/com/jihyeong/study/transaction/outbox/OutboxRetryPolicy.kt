package com.jihyeong.study.transaction.outbox

import java.time.Duration

/**
 * 실패 간격을 2초, 4초, 8초로 늘려 잠깐의 브로커 장애를 견디고, 한도를 넘긴 이벤트는 격리한다.
 * 간격 없이 횟수만 제한하면 짧은 장애에도 한도를 모두 써서 정상 이벤트까지 격리된다.
 */
object OutboxRetryPolicy {
	const val MAX_ATTEMPTS = 10
	private val MAX_DELAY: Duration = Duration.ofMinutes(5)

	/** 다시 시도할 간격. 한도에 도달했으면 null을 돌려준다. */
	fun delayAfter(attempts: Int): Duration? {
		require(attempts >= 1) { "시도 횟수는 1 이상이어야 합니다: $attempts" }
		if (attempts >= MAX_ATTEMPTS) return null
		return minOf(Duration.ofSeconds(1L shl attempts), MAX_DELAY)
	}
}

/** 격리된 이벤트를 운영자에게 알리는 포트다. Slack 같은 실제 알림 구현은 이 포트를 대체한다. */
interface OutboxDeadLetterNotifier {
	fun notify(event: ClaimedOutboxEvent, cause: Throwable)
}
