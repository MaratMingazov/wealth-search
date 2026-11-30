package com.wealthsearch.service

import com.wealthsearch.domain.SearchHit
import org.springframework.stereotype.Service

/**
 * `/search` across clients and documents. Each search gets the raw query and interprets it its own way;
 * this class only combines the results: clients first (exact, lexical matches), then documents (semantic).
 * The two kinds of relevance are on different scales, so they are not merged into one ranking.
 */
@Service
class SearchService(private val clients: ClientService) {

	fun search(query: String): List<SearchHit> = clients.search(query) // + documents, once they exist
}
