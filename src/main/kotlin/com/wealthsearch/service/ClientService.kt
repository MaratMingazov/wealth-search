package com.wealthsearch.service

import com.wealthsearch.domain.Client
import com.wealthsearch.domain.NewClient
import com.wealthsearch.persistence.ClientRepository
import org.springframework.dao.DuplicateKeyException
import org.springframework.stereotype.Service

class EmailAlreadyExistsException(email: String) : RuntimeException("Client with email $email already exists")

@Service
class ClientService(private val clients: ClientRepository) {

	/**
	 * Creates a client. The unique index on the email is the source of truth: a check-then-insert would let
	 * two concurrent requests with the same email both pass the check.
	 */
	fun create(client: NewClient): Client =
		try {
			clients.insert(client)
		} catch (e: DuplicateKeyException) {
			throw EmailAlreadyExistsException(client.email)
		}
}
