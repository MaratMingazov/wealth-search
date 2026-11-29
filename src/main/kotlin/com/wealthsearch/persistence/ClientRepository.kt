package com.wealthsearch.persistence

import com.wealthsearch.domain.Client
import com.wealthsearch.domain.NewClient
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.stereotype.Repository
import java.sql.ResultSet
import java.util.UUID

@Repository
class ClientRepository(private val jdbc: JdbcClient) {

	/** Inserts a client; throws [org.springframework.dao.DuplicateKeyException] if the email is taken. */
	fun insert(client: NewClient): Client =
		jdbc.sql(
			"""
			INSERT INTO client (first_name, last_name, email, description, social_links)
			VALUES (:firstName, :lastName, :email, :description, :socialLinks)
			RETURNING id, first_name, last_name, email, description, social_links
			""".trimIndent(),
		)
			.param("firstName", client.firstName)
			.param("lastName", client.lastName)
			.param("email", client.email)
			.param("description", client.description)
			.param("socialLinks", client.socialLinks.toTypedArray())
			.query { rs, _ -> rs.toClient() }
			.single()

	private fun ResultSet.toClient() = Client(
		id = getObject("id", UUID::class.java),
		firstName = getString("first_name"),
		lastName = getString("last_name"),
		email = getString("email"),
		description = getString("description"),
		socialLinks = (getArray("social_links").array as Array<*>).map { it as String },
	)
}
