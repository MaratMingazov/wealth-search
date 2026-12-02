package com.wealthsearch.service

import com.wealthsearch.domain.Client
import com.wealthsearch.domain.ClientHit
import com.wealthsearch.domain.ClientMatch
import com.wealthsearch.domain.ClientSummary
import com.wealthsearch.domain.Document
import com.wealthsearch.domain.DocumentHit
import com.wealthsearch.domain.DocumentStatus
import com.wealthsearch.service.SearchService.Companion.CLIENT_LIMIT
import com.wealthsearch.service.SearchService.Companion.DOCUMENT_LIMIT
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.test.assertEquals

class SearchServiceTest {

	private fun clientHit(lastName: String, match: ClientMatch) =
		ClientHit(Client(UUID.randomUUID(), "John", lastName, "$lastName@example.com", null, emptyList()), match)

	private fun documentHit(title: String, score: Double): DocumentHit {
		val clientId = UUID.randomUUID()
		return DocumentHit(
			Document(UUID.randomUUID(), clientId, title, "Text", OffsetDateTime.now(), DocumentStatus.INDEXED),
			ClientSummary(clientId, "John", "Doe"),
			score,
			"Text",
		)
	}

	@Test
	fun `clients first, then documents, each in its own order, with the raw query and own limits`() {
		val clientHits = listOf(clientHit("Doe", ClientMatch.NAME_EXACT), clientHit("Brown", ClientMatch.NAME_PREFIX))
		val documentHits = listOf(documentHit("Electricity bill", 0.7), documentHit("Bank statement", 0.5))
		val clients = mock<ClientService> { on { search(" John  Do ", CLIENT_LIMIT) } doReturn clientHits }
		val documents = mock<DocumentService> { on { search(" John  Do ", DOCUMENT_LIMIT) } doReturn documentHits }

		assertEquals(clientHits + documentHits, SearchService(clients, documents).search(" John  Do "))
	}
}
