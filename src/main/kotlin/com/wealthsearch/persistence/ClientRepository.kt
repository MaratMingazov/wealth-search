package com.wealthsearch.persistence

import com.wealthsearch.domain.Client
import com.wealthsearch.domain.ClientHit
import com.wealthsearch.domain.ClientMatch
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

	/** Whether a client with this id exists; a primary key lookup. */
	fun exists(id: UUID): Boolean =
		jdbc.sql("SELECT EXISTS (SELECT 1 FROM client WHERE id = :id)")
			.param("id", id)
			.query(Boolean::class.java)
			.single()

	/**
	 * Clients in which **every** word occurs (case-insensitive) in at least one of first name, last name, email or
	 * description, best match first. Words are matched literally: `%` and `_` are not wildcards.
	 *
	 * Each word gets the level of its strongest match ([ClientMatch], 1 = email exact … 7 = description) or NULL
	 * if it is found nowhere. A client matches only if no word is NULL; its level is the worst (max) word level.
	 */
	fun search(words: List<String>, limit: Int): List<ClientHit> {
		require(words.isNotEmpty()) { "words must not be empty" }
		return jdbc.sql(
			"""
			SELECT id, first_name, last_name, email, description, social_links, level
			FROM (SELECT c.*,
			             (SELECT CASE WHEN count(word_level) = count(*) THEN max(word_level) END
			              FROM (SELECT CASE
			                               WHEN c.email ILIKE w                                         THEN 1
			                               WHEN c.first_name ILIKE w OR c.last_name ILIKE w             THEN 2
			                               WHEN c.email ILIKE w || '%'                                  THEN 3
			                               WHEN c.first_name ILIKE w || '%' OR c.last_name ILIKE w || '%' THEN 4
			                               WHEN c.email ILIKE '%' || w || '%'                           THEN 5
			                               WHEN c.first_name ILIKE '%' || w || '%'
			                                 OR c.last_name ILIKE '%' || w || '%'                       THEN 6
			                               WHEN c.description ILIKE '%' || w || '%'                     THEN 7
			                           END AS word_level
			                    FROM unnest(CAST(:words AS text[])) AS w) AS per_word) AS level
			      FROM client c) AS scored
			WHERE level IS NOT NULL
			ORDER BY level, last_name, first_name, id
			LIMIT :limit
			""".trimIndent(),
		)
			.param("words", words.map(::escapeLike).toTypedArray())
			.param("limit", limit)
			.query { rs, _ -> ClientHit(rs.toClient(), ClientMatch.ofLevel(rs.getInt("level"))) }
			.list()
	}

	// LIKE treats % and _ as wildcards and \ as the escape character; escape all three so words match literally.
	private fun escapeLike(word: String) =
		word.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")

	private fun ResultSet.toClient() = Client(
		id = getObject("id", UUID::class.java),
		firstName = getString("first_name"),
		lastName = getString("last_name"),
		email = getString("email"),
		description = getString("description"),
		socialLinks = (getArray("social_links").array as Array<*>).map { it as String },
	)
}
