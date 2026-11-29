package com.wealthsearch.persistence

import com.wealthsearch.TestcontainersConfiguration
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DuplicateKeyException
import org.springframework.jdbc.core.simple.JdbcClient
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration::class)
class ClientSchemaTest {

	@Autowired
	lateinit var jdbc: JdbcClient

	private fun insert(email: String) =
		jdbc.sql("INSERT INTO client (first_name, last_name, email) VALUES ('John', 'Doe', :email) RETURNING *")
			.param("email", email)
			.query { rs, _ ->
				mapOf(
					"id" to rs.getObject("id"),
					"email" to rs.getString("email"),
					"description" to rs.getString("description"),
					"social_links" to (rs.getArray("social_links").array as Array<*>).toList(),
					"created_at" to rs.getObject("created_at"),
				)
			}
			.single()

	@Test
	fun `optional columns get defaults`() {
		val row = insert("john.doe@example.com")

		assertNotNull(row["id"])
		assertNotNull(row["created_at"])
		assertNull(row["description"])
		assertEquals(emptyList<Any>(), row["social_links"])
	}

	@Test
	fun `email is stored as sent`() {
		assertEquals("John.Doe@Example.com", insert("John.Doe@Example.com")["email"])
	}

	@Test
	fun `emails differing only in case are duplicates`() {
		insert("john.doe@example.com")

		assertFailsWith<DuplicateKeyException> { insert("John.Doe@EXAMPLE.com") }
	}

	@Test
	fun `different emails are accepted`() {
		insert("john.doe@example.com")
		insert("jane.doe@example.com")

		assertEquals(2, jdbc.sql("SELECT count(*) FROM client").query(Int::class.java).single())
	}
}
