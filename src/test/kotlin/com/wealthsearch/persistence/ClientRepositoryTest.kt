package com.wealthsearch.persistence

import com.wealthsearch.TestcontainersConfiguration
import com.wealthsearch.domain.Client
import com.wealthsearch.domain.NewClient
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DuplicateKeyException
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration::class, ClientRepository::class)
class ClientRepositoryTest {

	@Autowired
	lateinit var clients: ClientRepository

	private val john = NewClient(
		firstName = "John",
		lastName = "Doe",
		email = "john.doe@example.com",
		description = "Retired surgeon",
		socialLinks = listOf("https://linkedin.com/in/johndoe", "https://x.com/jd"),
	)

	@Test
	fun `insert returns the stored client with a generated id`() {
		val stored = clients.insert(john)

		assertEquals(
			Client(stored.id, "John", "Doe", "john.doe@example.com", "Retired surgeon", john.socialLinks),
			stored,
		)
	}

	@Test
	fun `stores an empty description and no social links`() {
		val stored = clients.insert(john.copy(description = null, socialLinks = emptyList()))

		assertEquals(null, stored.description)
		assertEquals(emptyList(), stored.socialLinks)
	}

	@Test
	fun `insert of a taken email throws DuplicateKeyException`() {
		clients.insert(john)

		assertFailsWith<DuplicateKeyException> { clients.insert(john.copy(firstName = "Johnny")) }
	}

	@Test
	fun `exists is true for a stored client`() {
		val stored = clients.insert(john)

		assertTrue(clients.exists(stored.id))
	}

	@Test
	fun `exists is false for an unknown id`() {
		clients.insert(john)

		assertFalse(clients.exists(UUID.randomUUID()))
	}
}
