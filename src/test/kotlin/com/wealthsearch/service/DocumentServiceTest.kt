package com.wealthsearch.service

import com.wealthsearch.FakeEmbeddingConfiguration
import com.wealthsearch.FakeEmbeddingModel
import com.wealthsearch.TestcontainersConfiguration
import com.wealthsearch.domain.DocumentStatus
import com.wealthsearch.domain.NewClient
import com.wealthsearch.domain.NewDocument
import com.wealthsearch.embedding.Embedder
import com.wealthsearch.persistence.ClientRepository
import com.wealthsearch.persistence.DocumentRepository
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doThrow
import org.mockito.kotlin.mock
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.jdbc.core.simple.JdbcClient
import java.sql.SQLException
import java.util.UUID
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import kotlin.test.assertTrue

/**
 * Storing, finding and searching documents on a real Postgres; indexing itself is [DocumentIndexerTest].
 * The model is the fake, whose scores are on another scale than the real model's, so the configured threshold is
 * replaced; thresholds are tested explicitly.
 */
@SpringBootTest(properties = ["wealth-search.search.min-document-score=0.0"])
@Import(TestcontainersConfiguration::class, FakeEmbeddingConfiguration::class)
class DocumentServiceTest {

	@Autowired lateinit var service: DocumentService
	@Autowired lateinit var indexer: DocumentIndexer
	@Autowired lateinit var model: FakeEmbeddingModel
	@Autowired lateinit var clients: ClientRepository
	@Autowired lateinit var documents: DocumentRepository
	@Autowired lateinit var jdbc: JdbcClient

	private lateinit var clientId: UUID

	private val bill = NewDocument("Electricity bill", "Account holder: John Doe. Supply address: 12 High Street, London.")

	@BeforeEach
	fun setUp() {
		clientId = clients.insert(NewClient("John", "Doe", "john.${UUID.randomUUID()}@example.com", null, emptyList())).id
		model.received.clear()
	}

	private fun documentCount() =
		jdbc.sql("SELECT count(*) FROM document WHERE client_id = :id").param("id", clientId).query(Int::class.java).single()

	@Test
	fun `a document is stored as pending, without calling the model`() {
		val stored = service.create(clientId, bill)

		assertEquals(DocumentStatus.PENDING, stored.status)
		assertEquals(bill.title, stored.title)
		assertEquals(bill.content, stored.content)
		assertEquals(stored, service.find(clientId, stored.id))
		assertEquals(emptyList(), model.received)
	}

	@Test
	fun `a missing client is rejected`() {
		assertFailsWith<ClientNotFoundException> { service.create(UUID.randomUUID(), bill) }
	}

	@Test
	fun `another integrity violation is not reported as a missing client`() {
		// Only a foreign key violation (SQLSTATE 23503) means "no such client"; e.g. a check violation is a bug.
		val check = DataIntegrityViolationException("check", SQLException("violates check constraint", "23514"))
		val failing = mock<DocumentRepository> { on { insert(any(), any()) } doThrow check }

		val thrown = assertFailsWith<DataIntegrityViolationException> {
			DocumentService(failing, clients, Embedder(FakeEmbeddingModel(), "", ""), 0.0).create(clientId, bill)
		}

		assertSame(check, thrown)
	}

	@Test
	fun `the same content twice is rejected, whatever the title`() {
		service.create(clientId, bill)

		assertFailsWith<DocumentAlreadyExistsException> { service.create(clientId, bill.copy(title = "Utility bill")) }

		assertEquals(1, documentCount())
	}

	@Test
	fun `a document is found only for its own client`() {
		val stored = service.create(clientId, bill)

		assertFailsWith<DocumentNotFoundException> { service.find(UUID.randomUUID(), stored.id) }
		assertFailsWith<DocumentNotFoundException> { service.find(clientId, UUID.randomUUID()) }
	}

	/** A word no other document in the shared database contains, so the fake model ranks this document first. */
	private fun uniqueWord() = "w" + UUID.randomUUID().toString().replace("-", "")

	@Test
	fun `a document is not found by search until it is indexed`() {
		val word = uniqueWord()
		val stored = service.create(clientId, NewDocument("Electricity bill", "Account holder: John Doe. Reference $word."))

		assertTrue(service.search(word, 10).none { it.document.id == stored.id })

		indexer.indexPending()
		model.received.clear()
		val hit = service.search("$word bill", limit = 10).first()

		assertEquals(stored.copy(status = DocumentStatus.INDEXED), hit.document)
		assertEquals(clientId, hit.client.id)
		assertEquals("Account holder: John Doe. Reference $word.", hit.snippet)
		// The query is embedded once, whole, with the configured query prefix.
		assertEquals(1, model.received.size)
		assertTrue(model.received.single().endsWith("$word bill"))
	}

	@Test
	fun `search for a client finds only that client's documents`() {
		val word = uniqueWord()
		val content = "Account holder: John Doe. Reference $word."
		val johns = service.create(clientId, NewDocument("Electricity bill", content))
		val otherClient = clients.insert(NewClient("Maria", "Garcia", "maria.${UUID.randomUUID()}@example.com", null, emptyList())).id
		val marias = service.create(otherClient, NewDocument("Electricity bill", content))
		indexer.indexPending()

		val found = service.searchForClient(clientId, word, limit = 10).map { it.document.id }

		assertTrue(johns.id in found)
		assertTrue(marias.id !in found)
	}

	@Test
	fun `search for an unknown client fails before calling the model`() {
		assertFailsWith<ClientNotFoundException> { service.searchForClient(UUID.randomUUID(), "address proof", limit = 10) }

		assertEquals(emptyList(), model.received)
	}

	@Test
	fun `search applies the relevance threshold`() {
		val word = uniqueWord()
		val stored = service.create(clientId, NewDocument("Electricity bill", "Account holder: John Doe. Reference $word."))
		indexer.indexPending()

		fun searchWith(minScore: Double) =
			DocumentService(documents, clients, Embedder(FakeEmbeddingModel(), "", ""), minScore).search(word, 10)

		// The query shares one word of eight with the document: similar, but far from identical.
		assertTrue(searchWith(0.0).any { it.document.id == stored.id })
		assertTrue(searchWith(0.9).none { it.document.id == stored.id })
	}
}
