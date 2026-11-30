package com.wealthsearch.service

import com.wealthsearch.domain.Client
import com.wealthsearch.domain.ClientHit
import com.wealthsearch.domain.ClientMatch
import com.wealthsearch.service.SearchService.Companion.CLIENT_LIMIT
import org.junit.jupiter.api.Test
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.mock
import java.util.UUID
import kotlin.test.assertEquals

class SearchServiceTest {

	private fun hit(lastName: String, match: ClientMatch) =
		ClientHit(Client(UUID.randomUUID(), "John", lastName, "$lastName@example.com", null, emptyList()), match)

	@Test
	fun `passes the raw query and the client limit to the client search and keeps its order`() {
		val hits = listOf(hit("Doe", ClientMatch.NAME_EXACT), hit("Brown", ClientMatch.NAME_PREFIX))
		val clients = mock<ClientService> { on { search(" John  Do ", CLIENT_LIMIT) } doReturn hits }

		assertEquals(hits, SearchService(clients).search(" John  Do "))
	}
}
