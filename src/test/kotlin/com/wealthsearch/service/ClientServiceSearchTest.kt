package com.wealthsearch.service

import com.wealthsearch.persistence.ClientRepository
import com.wealthsearch.service.ClientService.Companion.SEARCH_LIMIT
import com.wealthsearch.service.ClientService.Companion.splitIntoWords
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.mock
import org.mockito.kotlin.never
import org.mockito.kotlin.verify
import kotlin.test.assertEquals

class ClientServiceSearchTest {

	@Test
	fun `splits on any whitespace and drops empty parts`() {
		assertEquals(listOf("john"), splitIntoWords("john"))
		assertEquals(listOf("John", "Doe"), splitIntoWords("  John   Doe "))
		assertEquals(listOf("john", "doe"), splitIntoWords("john\tdoe\n"))
		assertEquals(emptyList(), splitIntoWords("   "))
	}

	@Test
	fun `keeps punctuation inside words`() {
		assertEquals(listOf("john.doe@neviswealth.com"), splitIntoWords("john.doe@neviswealth.com"))
		assertEquals(listOf("o'brien", "100%"), splitIntoWords("o'brien 100%"))
	}

	@Test
	fun `passes the words and the limit to the repository`() {
		val repository = mock<ClientRepository>()
		ClientService(repository).search(" john  doe ")

		verify(repository).search(listOf("john", "doe"), SEARCH_LIMIT)
	}

	@Test
	fun `a blank query does not reach the repository`() {
		val repository = mock<ClientRepository>()

		assertEquals(emptyList(), ClientService(repository).search("   "))
		verify(repository, never()).search(any(), any())
	}
}
