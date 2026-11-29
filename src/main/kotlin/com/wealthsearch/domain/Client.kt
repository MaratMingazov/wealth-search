package com.wealthsearch.domain

import java.util.UUID

/** A client to be stored; values are already validated and normalized by the API layer. */
data class NewClient(
	val firstName: String,
	val lastName: String,
	val email: String,
	val description: String?,
	val socialLinks: List<String>,
)

data class Client(
	val id: UUID,
	val firstName: String,
	val lastName: String,
	val email: String,
	val description: String?,
	val socialLinks: List<String>,
)
