package com.wealthsearch.api

import com.wealthsearch.service.SearchService
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController

class InvalidSearchQueryException(message: String) : RuntimeException(message)

@RestController
@Tag(name = "Search")
class SearchController(private val search: SearchService) {

	/**
	 * A missing `q` is rejected by Spring MVC itself (`400`). A blank or one-character query is rejected here:
	 * as a substring it matches almost every client, so the result would be noise.
	 */
	@GetMapping("/search", produces = [MediaType.APPLICATION_JSON_VALUE])
	@Operation(
		summary = "Search clients and documents",
		description = """Clients come first, then documents; the two are ranked separately.

Clients are matched lexically: every word of `q` must occur (case-insensitive) in the first name, last name,
email or description; they are ordered by `match`. Up to ${SearchService.CLIENT_LIMIT} clients.

Documents are matched by meaning (`address proof` finds a utility bill): `q` is compared with every passage of
every document, a document scores as its closest passage, and documents below a relevance threshold are left out.
They are ordered by `score`. Up to ${SearchService.DOCUMENT_LIMIT} documents.

Nothing found is an empty array.""",
		operationId = "search",
	)
	@ApiResponse(responseCode = "200", description = "Results, possibly empty")
	@ApiResponse(
		responseCode = "400",
		description = "`q` is missing, or shorter than 2 characters after trimming",
		content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemSchema::class))],
	)
	@ApiResponse(
		responseCode = "503",
		description = "The embedding model is unavailable, so documents cannot be searched; the request can be retried",
		content = [Content(mediaType = MediaType.APPLICATION_PROBLEM_JSON_VALUE, schema = Schema(implementation = ProblemSchema::class))],
	)
	fun search(
		@Parameter(description = "Search text; at least 2 characters after trimming.", schema = Schema(minLength = MIN_QUERY_LENGTH))
		@RequestParam q: String,
	): List<SearchHitResponse> {
		val query = q.trim()
		if (query.length < MIN_QUERY_LENGTH) {
			throw InvalidSearchQueryException("Query parameter 'q' must be at least $MIN_QUERY_LENGTH characters")
		}
		return search.search(query).map { it.toResponse() }
	}

	companion object {
		const val MIN_QUERY_LENGTH = 2
	}
}
