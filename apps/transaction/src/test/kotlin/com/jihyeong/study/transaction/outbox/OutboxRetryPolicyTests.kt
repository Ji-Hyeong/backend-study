package com.jihyeong.study.transaction.outbox

import java.time.Duration
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class OutboxRetryPolicyTests {

	@Test
	fun `재시도 간격은 두 배씩 늘고 5분을 넘지 않는다`() {
		assertThat(OutboxRetryPolicy.delayAfter(1)).isEqualTo(Duration.ofSeconds(2))
		assertThat(OutboxRetryPolicy.delayAfter(2)).isEqualTo(Duration.ofSeconds(4))
		assertThat(OutboxRetryPolicy.delayAfter(3)).isEqualTo(Duration.ofSeconds(8))
		assertThat(OutboxRetryPolicy.delayAfter(9)).isEqualTo(Duration.ofMinutes(5))
	}

	@Test
	fun `한도에 도달하면 더 재시도하지 않는다`() {
		assertThat(OutboxRetryPolicy.delayAfter(OutboxRetryPolicy.MAX_ATTEMPTS)).isNull()
	}
}
