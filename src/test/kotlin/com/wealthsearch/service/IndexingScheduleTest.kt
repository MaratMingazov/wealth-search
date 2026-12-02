package com.wealthsearch.service

import com.wealthsearch.FakeEmbeddingConfiguration
import com.wealthsearch.TestcontainersConfiguration
import com.wealthsearch.domain.DocumentStatus
import com.wealthsearch.domain.NewClient
import com.wealthsearch.domain.NewDocument
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/** With the schedule on, as in the application: an uploaded document becomes indexed without anyone calling the indexer. */
@SpringBootTest(properties = ["wealth-search.indexing.enabled=true", "wealth-search.indexing.poll-interval=100ms"])
@Import(TestcontainersConfiguration::class, FakeEmbeddingConfiguration::class)
class IndexingScheduleTest {

	@Autowired lateinit var clients: ClientService
	@Autowired lateinit var documents: DocumentService

	@Test
	fun `an uploaded document gets indexed in the background`() {
		val clientId = clients.create(NewClient("John", "Doe", "john.${UUID.randomUUID()}@example.com", null, emptyList())).id
		val stored = documents.create(clientId, NewDocument("Electricity bill", "Account holder: John Doe."))

		val deadline = TimeSource.Monotonic.markNow() + 10.seconds
		var status = stored.status
		while (status == DocumentStatus.PENDING && deadline.hasNotPassedNow()) {
			Thread.sleep(50)
			status = documents.find(clientId, stored.id).status
		}

		assertEquals(DocumentStatus.INDEXED, status)
	}
}
