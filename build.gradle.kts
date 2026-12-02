plugins {
	kotlin("jvm") version "2.4.21"
	kotlin("plugin.spring") version "2.4.21"
	id("org.springframework.boot") version "4.2.0"
	id("io.spring.dependency-management") version "1.1.7"
}

group = "com.wealthsearch"
version = "0.0.1"
description = "Search API for wealth advisors across clients and their documents"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(21)
	}
}

repositories {
	mavenCentral()
}

dependencyManagement {
	imports {
		mavenBom("org.springframework.ai:spring-ai-bom:2.1.0")
	}
}

dependencies {
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.springframework.boot:spring-boot-starter-validation")
	implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.2.1")
	implementation("org.springframework.ai:spring-ai-starter-model-ollama")
	implementation("org.springframework.boot:spring-boot-starter-jdbc")
	implementation("org.springframework.boot:spring-boot-starter-flyway")
	implementation("org.flywaydb:flyway-database-postgresql")
	implementation("org.jetbrains.kotlin:kotlin-reflect")
	implementation("tools.jackson.module:jackson-module-kotlin")
	runtimeOnly("org.postgresql:postgresql")
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	testImplementation("org.springframework.boot:spring-boot-starter-jdbc-test")
	testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
	testImplementation("org.springframework.boot:spring-boot-testcontainers")
	testImplementation("org.testcontainers:testcontainers-junit-jupiter")
	testImplementation("org.testcontainers:testcontainers-postgresql")
	testImplementation("org.mockito.kotlin:mockito-kotlin:6.4.0")
	testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
	compilerOptions {
		// -Xemit-jvm-type-annotations: Bean Validation on list elements (List<@NotBlank String>) needs
		// type-use annotations in the bytecode, which Kotlin does not emit by default.
		freeCompilerArgs.addAll("-Xjsr305=strict", "-Xemit-jvm-type-annotations")
	}
}

tasks.withType<Test> {
	useJUnitPlatform()
}

// Search-quality tests need the real embedding model (Ollama from docker-compose) and take minutes,
// so they are kept out of `test` and run on their own: ./gradlew qualityTest
tasks.test {
	useJUnitPlatform { excludeTags("quality", "comparison") }
}

/** A test task over the test classes with [tag] only; its results depend on models outside Gradle's view. */
fun registerModelTask(name: String, tag: String, description: String) = tasks.register<Test>(name) {
	this.description = description
	group = "verification"
	testClassesDirs = sourceSets.test.get().output.classesDirs
	classpath = sourceSets.test.get().runtimeClasspath
	useJUnitPlatform { includeTags(tag) }
	testLogging { showStandardStreams = true }
	outputs.upToDateWhen { false }
}

registerModelTask(
	"qualityTest", "quality",
	"Search quality against the configured embedding model; needs Ollama (docker compose up -d).",
)

// Needs every candidate model pulled into Ollama (see ModelComparison); kept apart so qualityTest needs only one.
registerModelTask(
	"modelComparison", "comparison",
	"Compares embedding models on the evaluation queries; needs the candidate models in Ollama.",
)
