package com.wealthsearch.domain

/** One `/search` result: a [ClientHit] or a [DocumentHit]. */
sealed interface SearchHit

data class ClientHit(val client: Client, val match: ClientMatch) : SearchHit
