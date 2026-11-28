package com.wealthsearch

import org.springframework.boot.autoconfigure.SpringBootApplication
import org.springframework.boot.runApplication

@SpringBootApplication
class WealthSearchApplication

fun main(args: Array<String>) {
	runApplication<WealthSearchApplication>(*args)
}
