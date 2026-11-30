package com.wealthsearch.service

import com.wealthsearch.domain.Client
import com.wealthsearch.domain.ClientHit
import com.wealthsearch.domain.NewClient
import com.wealthsearch.persistence.ClientRepository
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service

class EmailAlreadyExistsException(email: String) : RuntimeException("Client with email $email already exists")

@Service
class ClientService(private val clients: ClientRepository) {

	/**
	 * Creates a client. The unique index on the email is the source of truth: a check-then-insert would let
	 * two concurrent requests with the same email both pass the check.
	 */
	fun create(client: NewClient): Client =
		try {
			clients.insert(client)
		} catch (e: DuplicateKeyException) {
			throw EmailAlreadyExistsException(client.email)
		}

	/**
	 * Lexical client search: the query is split into words and every word must match a client field
	 * (see [ClientRepository.search]). Splitting is specific to this search: ILIKE matches one contiguous
	 * substring, so "john doe" as a whole would not find first name "John" + last name "Doe".
	 */
	fun search(query: String): List<ClientHit> {
		val words = splitIntoWords(query)
		return if (words.isEmpty()) emptyList() else clients.search(words, SEARCH_LIMIT)
	}

	companion object {
		const val SEARCH_LIMIT = 10

		/** `"  John   Doe "` → `["John", "Doe"]`. Case is kept: matching is case-insensitive anyway. */
		fun splitIntoWords(query: String): List<String> = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
	}
}
