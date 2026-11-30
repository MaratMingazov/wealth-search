package com.wealthsearch.api

import com.fasterxml.jackson.annotation.JsonPropertyOrder
import com.wealthsearch.domain.ClientHit
import com.wealthsearch.domain.SearchHit
import io.swagger.v3.oas.annotations.media.DiscriminatorMapping
import io.swagger.v3.oas.annotations.media.Schema

/**
 * One element of the `/search` response; [type] tells which kind of result it is.
 * Clients carry [ClientSearchHit.match] (why they were found), not a score: their ranking is by match level,
 * not a measured similarity.
 */
@Schema(
	description = "One search result; `type` tells which kind.",
	discriminatorProperty = "type",
	discriminatorMapping = [DiscriminatorMapping(value = "client", schema = ClientSearchHit::class)],
)
sealed interface SearchHitResponse {
	val type: String
}

@JsonPropertyOrder("type", "match", "client")
@Schema(description = "A client matched by name, email or description.")
data class ClientSearchHit(
	// Must list ClientMatch in its order, lower-cased; OpenApiSpecTest checks it.
	@field:Schema(
		description = "Why the client was found, strongest first. Clients are ordered by it.",
		allowableValues = [
			"email_exact", "name_exact", "email_prefix", "name_prefix",
			"email_substring", "name_substring", "description",
		],
	)
	val match: String,
	val client: ClientResponse,
) : SearchHitResponse {
	@field:Schema(allowableValues = ["client"])
	override val type = "client"
}

fun SearchHit.toResponse(): SearchHitResponse = when (this) {
	is ClientHit -> ClientSearchHit(match = match.name.lowercase(), client = ClientResponse.from(client))
}
