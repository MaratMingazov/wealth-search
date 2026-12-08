package com.wealthsearch.api

class InvalidSearchQueryException(message: String) : RuntimeException(message)

/** Shortest search text accepted, after trimming: one character as a substring matches almost every client. */
const val MIN_QUERY_LENGTH = 2

/**
 * The search text of query parameter `q`, trimmed; [InvalidSearchQueryException] (`400`) if it is shorter than
 * [MIN_QUERY_LENGTH]. The same rule for every search endpoint.
 */
fun searchQuery(q: String): String {
	val query = q.trim()
	if (query.length < MIN_QUERY_LENGTH) {
		throw InvalidSearchQueryException("Query parameter 'q' must be at least $MIN_QUERY_LENGTH characters")
	}
	return query
}
