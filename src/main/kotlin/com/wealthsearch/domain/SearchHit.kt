package com.wealthsearch.domain

/** One `/search` result. Each kind of search contributes its own variant (documents will add theirs). */
sealed interface SearchHit

data class ClientHit(val client: Client, val match: ClientMatch) : SearchHit
