package com.wealthsearch.service

import com.wealthsearch.FakeChatConfiguration
import com.wealthsearch.FakeEmbeddingConfiguration
import com.wealthsearch.TestcontainersConfiguration
import com.wealthsearch.domain.NewClient
import com.wealthsearch.domain.NewDocument
import com.wealthsearch.domain.SummaryStatus
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * With both schedules on, as in the application: an uploaded document is indexed and then summarized without anyone
 * calling the workers. The chat model is the fake, which answers "A summary.".
 */
@SpringBootTest(
	properties = [
		"wealth-search.indexing.enabled=true", "wealth-search.indexing.poll-interval=100ms",
		"wealth-search.summary.enabled=true", "wealth-search.summary.poll-interval=100ms",
	],
)
@Import(TestcontainersConfiguration::class, FakeEmbeddingConfiguration::class, FakeChatConfiguration::class)
class SummaryScheduleTest {

	@Autowired lateinit var clients: ClientService
	@Autowired lateinit var documents: DocumentService

	@Test
	fun `an uploaded document gets a summary in the background`() {
		val clientId = clients.create(NewClient("John", "Doe", "john.${UUID.randomUUID()}@example.com", null, emptyList())).id
		val stored = documents.create(clientId, NewDocument("Electricity bill", "Account holder: John Doe. ${UUID.randomUUID()}"))

		val deadline = TimeSource.Monotonic.markNow() + 10.seconds
		var document = stored
		while (document.summaryStatus == SummaryStatus.PENDING && deadline.hasNotPassedNow()) {
			Thread.sleep(50)
			document = documents.find(clientId, stored.id)
		}

		assertEquals(SummaryStatus.DONE, document.summaryStatus)
		assertEquals("A summary.", document.summary)
	}
}
