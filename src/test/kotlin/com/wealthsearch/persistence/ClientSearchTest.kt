package com.wealthsearch.persistence

import com.wealthsearch.TestcontainersConfiguration
import com.wealthsearch.domain.ClientMatch.DESCRIPTION
import com.wealthsearch.domain.ClientMatch.EMAIL_EXACT
import com.wealthsearch.domain.ClientMatch.EMAIL_PREFIX
import com.wealthsearch.domain.ClientMatch.EMAIL_SUBSTRING
import com.wealthsearch.domain.ClientMatch.NAME_EXACT
import com.wealthsearch.domain.ClientMatch.NAME_PREFIX
import com.wealthsearch.domain.ClientMatch.NAME_SUBSTRING
import com.wealthsearch.domain.NewClient
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.jdbc.test.autoconfigure.AutoConfigureTestDatabase
import org.springframework.boot.jdbc.test.autoconfigure.JdbcTest
import org.springframework.context.annotation.Import
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

/** Which clients match a list of words, how (`match`), and in which order. */
@JdbcTest
@AutoConfigureTestDatabase(replace = AutoConfigureTestDatabase.Replace.NONE)
@Import(TestcontainersConfiguration::class, ClientRepository::class)
class ClientSearchTest {

	@Autowired
	lateinit var clients: ClientRepository

	@BeforeEach
	fun seed() {
		listOf(
			NewClient("John", "Doe", "john.doe@neviswealth.com", "Retired surgeon", emptyList()),
			NewClient("Jonathan", "Brown", "jbrown@neviswealth.com", null, emptyList()),
			NewClient("Joanna", "Smith", "joanna_smith@gmail.com", "Tech entrepreneur, 100% equity", emptyList()),
			NewClient("Hannah", "Lee", "hannah@lee.com", null, emptyList()),
		).forEach(clients::insert)
	}

	/** Results as "First Last: MATCH", in the returned order. */
	private fun search(vararg words: String, limit: Int = 10): List<String> =
		clients.search(words.toList(), limit).map { "${it.client.firstName} ${it.client.lastName}: ${it.match}" }

	// --- which clients match ---

	@Test
	fun `finds clients by part of the email domain, case-insensitive (example from the assignment)`() {
		assertEquals(listOf("Jonathan Brown: $EMAIL_SUBSTRING", "John Doe: $EMAIL_SUBSTRING"), search("NevisWealth"))
	}

	@Test
	fun `every word must match, in any order`() {
		assertEquals(listOf("John Doe: $NAME_EXACT"), search("john", "doe"))
		assertEquals(listOf("John Doe: $NAME_EXACT"), search("doe", "john"))
	}

	@Test
	fun `words may match different fields`() {
		assertEquals(listOf("John Doe: $EMAIL_SUBSTRING"), search("john", "neviswealth"))
	}

	@Test
	fun `a word found in no field excludes the client`() {
		assertEquals(emptyList(), search("john", "address", "proof"))
	}

	@Test
	fun `a missing description does not let an unmatched word through`() {
		assertEquals(emptyList(), search("jonathan", "zzz"))
	}

	@Test
	fun `underscore and percent are matched literally, not as wildcards`() {
		// Unescaped, "_" would match the "." in john.doe@... and "%" would match every client.
		assertEquals(emptyList(), search("john_doe"))
		assertEquals(listOf("Joanna Smith: $EMAIL_PREFIX"), search("joanna_smith"))
		assertEquals(listOf("Joanna Smith: $DESCRIPTION"), search("%"))
		assertEquals(listOf("Joanna Smith: $DESCRIPTION"), search("100%"))
	}

	@Test
	fun `requires at least one word`() {
		assertFailsWith<IllegalArgumentException> { clients.search(emptyList(), 10) }
	}

	// --- how they match ---

	@Test
	fun `reports each match level`() {
		assertEquals(listOf("John Doe: $EMAIL_EXACT"), search("john.doe@neviswealth.com"))
		assertEquals(listOf("John Doe: $NAME_EXACT"), search("DOE"))
		assertEquals(listOf("Jonathan Brown: $EMAIL_PREFIX"), search("jbrown"))
		assertEquals(listOf("Jonathan Brown: $NAME_PREFIX"), search("jon"))
		assertEquals(listOf("Jonathan Brown: $NAME_SUBSTRING"), search("nath"))
		assertEquals(listOf("John Doe: $DESCRIPTION"), search("surgeon"))
	}

	@Test
	fun `a word takes its strongest match`() {
		// "hannah" is both an exact first name and an email prefix (hannah@...): exact wins.
		assertEquals(listOf("Hannah Lee: $NAME_EXACT"), search("hannah"))
	}

	@Test
	fun `a client takes the match of its weakest word`() {
		// "john" is an exact first name, "retired" is only in the description.
		assertEquals(listOf("John Doe: $DESCRIPTION"), search("john", "retired"))
	}

	// --- order ---

	@Test
	fun `stronger matches come first, then by last name`() {
		assertEquals(
			listOf("John Doe: $EMAIL_PREFIX", "Joanna Smith: $EMAIL_PREFIX", "Jonathan Brown: $NAME_PREFIX"),
			search("jo"),
		)
	}

	@Test
	fun `results are limited`() {
		assertEquals(
			listOf("Jonathan Brown: $EMAIL_SUBSTRING", "John Doe: $EMAIL_SUBSTRING", "Hannah Lee: $EMAIL_SUBSTRING"),
			search("@", limit = 3),
		)
	}
}
