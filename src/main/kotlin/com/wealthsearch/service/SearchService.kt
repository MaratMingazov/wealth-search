package com.wealthsearch.service

import com.wealthsearch.domain.SearchHit
import org.springframework.stereotype.Service

/**
 * `/search` across clients and documents. Each search gets the raw query and interprets it its own way;
 * this class only combines the results: clients first (exact, lexical matches), then documents (semantic).
 * The two kinds of relevance are on different scales, so they are not merged into one ranking.
 */
@Service
class SearchService(
	private val clients: ClientService,
	private val documents: DocumentService,
) {

	fun search(query: String): List<SearchHit> =
		clients.search(query, CLIENT_LIMIT) + documents.search(query, DOCUMENT_LIMIT)

	companion object {
		const val CLIENT_LIMIT = 10
		const val DOCUMENT_LIMIT = 10
	}
}
