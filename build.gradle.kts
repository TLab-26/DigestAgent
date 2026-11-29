import java.net.URI
import java.security.MessageDigest
import java.util.HexFormat

plugins {
	java
	id("org.springframework.boot") version "4.1.2"
	id("io.spring.dependency-management") version "1.1.7"
}

group = "com.digest"
version = "0.0.1-SNAPSHOT"
description = "Digest Ai agent"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(21)
	}
}

repositories {
	mavenCentral()
}

extra["springAiVersion"] = "2.0.1"

dependencies {

	implementation("org.springframework.boot:spring-boot-starter-data-jpa")
	implementation("org.springframework.boot:spring-boot-starter-flyway")
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.flywaydb:flyway-database-postgresql")
	implementation("org.springframework.ai:spring-ai-starter-model-openai")
	implementation("org.springframework.ai:spring-ai-mcp")
	implementation("org.springframework.ai:spring-ai-starter-vector-store-pgvector")
	implementation("com.cronutils:cron-utils:9.2.1")
	implementation("ai.djl.huggingface:tokenizers:0.40.0")

	compileOnly("org.projectlombok:lombok")
	runtimeOnly("org.postgresql:postgresql")
	annotationProcessor("org.projectlombok:lombok")

	testImplementation("org.springframework.boot:spring-boot-starter-data-jpa-test")
	testImplementation("org.springframework.boot:spring-boot-starter-flyway-test")
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	testImplementation("org.awaitility:awaitility")
	testImplementation("org.testcontainers:testcontainers-postgresql")
	testImplementation("org.testcontainers:testcontainers-junit-jupiter")
	testCompileOnly("org.projectlombok:lombok")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
	testAnnotationProcessor("org.projectlombok:lombok")
}

dependencyManagement {
	imports {
		mavenBom("org.springframework.ai:spring-ai-bom:${property("springAiVersion")}")
	}
}

tasks.withType<Test> {
	useJUnitPlatform()
}

val downloadEmbeddingTokenizer = tasks.register("downloadEmbeddingTokenizer") {
	val tokenizerUrl = "https://huggingface.co/nvidia/Nemotron-3.5-Embed-1B-BF16/resolve/e24ca1e346bcc53572bd7bdc02b3e8ebf66c197c/tokenizer.json"
	val checksum = "b78fc125e4896d169ab6683914ba1e9515eed36a65faffa2421d4cdb3061de02"
	val output = layout.buildDirectory.file("tokenizer/tokenizer.json")
	val localTokenizer = providers.gradleProperty("embeddingTokenizerFile").map { file(it) }
	val offline = gradle.startParameter.isOffline
	inputs.file(localTokenizer).optional()
	inputs.property("checksum", checksum)
	outputs.file(output)
	doLast {
		val bytes = localTokenizer.orNull?.readBytes() ?: if (offline) {
			val cached = output.get().asFile
			check(cached.isFile) { "Supply -PembeddingTokenizerFile=/path/to/tokenizer.json for an offline build" }
			cached.readBytes()
		} else {
			URI.create(tokenizerUrl).toURL().openConnection().apply {
				connectTimeout = 15_000
				readTimeout = 30_000
			}.getInputStream().use { it.readBytes() }
		}
		val actual = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))
		check(actual == checksum) { "Unexpected Nemotron tokenizer checksum" }
		val file = output.get().asFile
		file.parentFile.mkdirs()
		file.writeBytes(bytes)
	}
}

tasks.processResources {
	from(downloadEmbeddingTokenizer) {
		into("embedding")
	}
}
