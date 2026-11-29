package com.wealthsearch.api

import com.wealthsearch.domain.Client
import com.wealthsearch.domain.NewClient
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.Email
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.Size
import java.util.UUID

/**
 * Body of `POST /clients`.
 *
 * Fields are nullable so that a missing field reaches Bean Validation and is reported like any other invalid
 * field, instead of failing JSON deserialization with a generic message. Values are normalized (trimmed, email
 * lower-cased) in the property initializers, i.e. before validation, so the limits apply to what is stored.
 */
class CreateClientRequest(
	firstName: String?,
	lastName: String?,
	email: String?,
	description: String?,
	socialLinks: List<String?>?,
) {
	@field:NotBlank
	@field:Size(max = 100)
	val firstName: String? = firstName?.trim()

	@field:NotBlank
	@field:Size(max = 100)
	val lastName: String? = lastName?.trim()

	@field:NotBlank
	@field:Email
	@field:Size(max = 254)
	val email: String? = email?.trim()?.lowercase()

	@field:Size(max = 2000)
	val description: String? = description?.trim()

	// Non-null in Kotlin (missing → empty list), but optional in the JSON contract.
	@field:Schema(requiredMode = Schema.RequiredMode.NOT_REQUIRED)
	@field:Size(max = 20)
	val socialLinks: List<@NotBlank String?> = socialLinks.orEmpty().map { it?.trim() }

	/** Call only after validation has passed. */
	fun toNewClient() = NewClient(
		firstName = firstName!!,
		lastName = lastName!!,
		email = email!!,
		description = description,
		socialLinks = socialLinks.map { it!! },
	)
}

data class ClientResponse(
	val id: UUID,
	val firstName: String,
	val lastName: String,
	val email: String,
	val description: String?,
	val socialLinks: List<String>,
) {
	companion object {
		fun from(client: Client) = ClientResponse(
			id = client.id,
			firstName = client.firstName,
			lastName = client.lastName,
			email = client.email,
			description = client.description,
			socialLinks = client.socialLinks,
		)
	}
}
