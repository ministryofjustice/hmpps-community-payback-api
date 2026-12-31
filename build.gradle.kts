import java.net.InetSocketAddress
import java.net.Socket

plugins {
  id("uk.gov.justice.hmpps.gradle-spring-boot") version "11.1.5"
  kotlin("plugin.spring") version "2.5.0"
  kotlin("plugin.jpa") version "2.5.0"
  id("dev.detekt") version "2.0.0-alpha.8"
  jacoco
  id("io.sentry.jvm.gradle") version "6.29.0"
}

val patchedSpringModules = setOf(
  "spring-aop", "spring-aspects", "spring-beans", "spring-context", "spring-context-support", "spring-core", "spring-expression", "spring-jdbc", "spring-messaging", "spring-orm", "spring-oxm", "spring-tx", "spring-web", "spring-webflux", "spring-webmvc",
)

configurations {
  testImplementation {
    exclude(group = "org.junit.vintage")
  }
  all {
    exclude(group = "dev.detekt", module = "detekt-report-checkstyle")
    // The Spring Boot BOM is enforced, so dependency constraints can't override it; force patched versions instead.
    resolutionStrategy.eachDependency {
      when {
        requested.group == "org.springframework" && requested.name in patchedSpringModules ->
          useVersion("7.1.1") // CVE-2026-59451, CVE-2026-59495, CVE-2026-59496, CVE-2026-123896
        requested.group == "org.apache.httpcomponents.client5" && requested.name == "httpclient5" ->
          useVersion("5.6.6") // CVE-2026-135460 (SNYK-JAVA-ORGAPACHEHTTPCOMPONENTSCLIENT5-24872755 and -24872700)
        requested.group == "org.apache.tomcat.embed" ->
          useVersion("11.0.30") // CVE-2026-95517 and other Tomcat CVEs fixed after 11.0.27
      }
    }
  }
}

dependencies {
  implementation("uk.gov.justice.service.hmpps:hmpps-kotlin-spring-boot-starter:3.1.0")
  implementation("uk.gov.justice.service.hmpps:hmpps-sqs-spring-boot-starter:7.7.0")

  implementation("org.springframework.boot:spring-boot-starter-webflux")
  implementation("org.springframework.boot:spring-boot-starter-webclient")
  implementation("org.springdoc:springdoc-openapi-starter-webmvc-ui:3.3.0")
  implementation("org.springframework.boot:spring-boot-starter-data-jpa")
  implementation("org.springframework.boot:spring-boot-starter-hateoas")
  implementation("org.springframework.boot:spring-boot-starter-cache")

  implementation("org.springframework.boot:spring-boot-starter-flyway")
  implementation("org.postgresql:postgresql:42.7.15")

  implementation("org.redisson:redisson-spring-boot-starter:4.9.0")
  implementation("com.github.ben-manes.caffeine:caffeine:3.3.1")
  implementation("net.javacrumbs.shedlock:shedlock-spring:7.12.0")
  implementation("net.javacrumbs.shedlock:shedlock-provider-redis-spring:7.12.0")

  implementation("com.googlecode.owasp-java-html-sanitizer:owasp-java-html-sanitizer:20260313.1")

  runtimeOnly("org.flywaydb:flyway-database-postgresql")

  testImplementation("uk.gov.justice.service.hmpps:hmpps-kotlin-spring-boot-starter-test:3.1.0")
  testImplementation("org.springframework.boot:spring-boot-starter-webflux-test")
  testImplementation("org.wiremock:wiremock-standalone:3.13.3")
  testImplementation("io.swagger.parser.v3:swagger-parser:2.1.49") {
    exclude(group = "io.swagger.core.v3")
  }
  testImplementation("org.testcontainers:testcontainers-localstack:2.0.5")
  testImplementation("org.testcontainers:testcontainers-postgresql:2.0.5")
  testImplementation("com.redis:testcontainers-redis:3.0.1")
  testImplementation("org.awaitility:awaitility-kotlin:4.4.1")
  testImplementation("org.wiremock.integrations:wiremock-spring-boot:4.4.5")
  testImplementation("io.mockk:mockk:1.14.13")
  testImplementation("com.lemonappdev:konsist:0.18.1")
  testImplementation("uk.gov.justice.service.hmpps:hmpps-subject-access-request-test-support:2.12.2")
  testImplementation("org.zalando:logbook-spring-boot-starter:4.2.0")
  testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")

  testImplementation("org.junit.platform:junit-platform-launcher")
}

kotlin {
  jvmToolchain(25)
}

detekt {
  buildUponDefaultConfig = true
  allRules = false
  ignoreFailures = false
  config.setFrom(files("$rootDir/detekt.yml"))
}

// detekt must use a specific kotlin version when running, this block ensures it's using the correct version
// this is variation on https://detekt.dev/docs/gettingstarted/gradle/#gradle-runtime-dependencies
configurations.matching { it.name == "detekt" }.all {
  resolutionStrategy.eachDependency {
    if (requested.group == "org.jetbrains.kotlin") {
      useVersion(dev.detekt.gradle.plugin.getSupportedKotlinVersion())
    }
  }
}

tasks {
  // Gatling depends on the API DTOs through the plain project JAR.
  named<Jar>("jar") {
    enabled = true
  }

  withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile> {
    compilerOptions.jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_25
  }

  named<Test>("test") {
    finalizedBy(named("jacocoTestReport"))

    jvmArgs = listOf(
      "--add-opens=java.base/java.lang=ALL-UNNAMED",
      "--add-opens=java.base/java.lang.invoke=ALL-UNNAMED",
      "--add-opens=java.base/java.lang.reflect=ALL-UNNAMED",
    )
  }

  val excludedFromCodeCoverage = listOf(
    "**/uk/gov/justice/digital/hmpps/communitypaybackapi/CommunityPaybackApi*",
    "**/uk/gov/justice/digital/hmpps/communitypaybackapi/config/*",
    "**/uk/gov/justice/digital/hmpps/communitypaybackapi/mock/*",
  )

  named<JacocoReport>("jacocoTestReport") {
    dependsOn(named("test"))
    classDirectories.setFrom(
      classDirectories.files.map { file ->
        fileTree(file) { exclude(excludedFromCodeCoverage) }
      },
    )
  }

  named<JacocoCoverageVerification>("jacocoTestCoverageVerification") {
    dependsOn(named("test"))
    classDirectories.setFrom(
      classDirectories.files.map { file ->
        fileTree(file) { exclude(excludedFromCodeCoverage) }
      },
    )

    violationRules {
      rule {
        element = "BUNDLE"
        limit {
          counter = "LINE"
          value = "COVEREDRATIO"
          minimum = "0.80".toBigDecimal()
        }
      }
    }
  }

  named("check") {
    dependsOn(named("jacocoTestCoverageVerification"))
    dependsOn(named("detekt"))
  }
}

tasks.register("bootRunDebug") {
  group = "application"
  description = "Runs this project as a Spring Boot application with debug configuration"
  doFirst {
    tasks.bootRun.configure {
      jvmArgs("-Xmx512m", "-agentlib:jdwp=transport=dt_socket,server=y,suspend=n,address=32323")
    }
  }
  finalizedBy("bootRun")
}

fun isPortInUse(port: Int): Boolean = try {
  Socket().use { socket ->
    socket.connect(InetSocketAddress("localhost", port), 1000)
    true
  }
} catch (_: Exception) {
  false
}

tasks.bootRun {
  val debugPort = 32323
  val maxRetries = 10
  val retryDelayMs = 1000L

  doFirst {

    println("Ensuring debug port isn't currently in use before starting spring boot")

    // Check if debug port is in use and wait if necessary
    var retries = 0
    while (isPortInUse(debugPort) && retries < maxRetries) {
      println("Debug port $debugPort is in use. Waiting for ${retryDelayMs}ms (attempt ${retries + 1}/$maxRetries)...")
      Thread.sleep(retryDelayMs)
      retries++
    }

    if (isPortInUse(debugPort)) {
      throw IllegalStateException("Debug port $debugPort is still in use after $maxRetries attempts. Please make sure the previous application instance is stopped.")
    }

    System.getenv()["BOOT_RUN_ENV_FILE"]?.let { envFilePath ->
      println("Reading env vars from file $envFilePath")
      file(envFilePath).readLines().forEach {
        if (it.isNotBlank() && !it.startsWith("#")) {
          val (key, value) = it.split("=", limit = 2)
          println("Setting env var $key")
          environment(key, value)
        }
      }
    }
  }
}

sentry {
  includeSourceContext = false
  projectName = rootProject.name
}
