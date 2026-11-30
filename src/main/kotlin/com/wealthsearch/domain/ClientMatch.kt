package com.wealthsearch.domain

/**
 * Why a client was found, from the strongest match to the weakest; clients are ordered by it.
 * Email ranks above name on the same strength: an email is unique, a name is not.
 *
 * The declaration order is the level computed in SQL (1 = [EMAIL_EXACT] … 7 = [DESCRIPTION]): keep them in sync.
 */
enum class ClientMatch {
	EMAIL_EXACT,
	NAME_EXACT,
	EMAIL_PREFIX,
	NAME_PREFIX,
	EMAIL_SUBSTRING,
	NAME_SUBSTRING,
	DESCRIPTION,
	;

	companion object {
		fun ofLevel(level: Int): ClientMatch = entries[level - 1]
	}
}
