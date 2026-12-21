package uk.gov.justice.digital.hmpps.communitypaybackapi.integration

import com.fasterxml.jackson.databind.json.JsonMapper
import io.swagger.v3.parser.OpenAPIV3Parser
import io.swagger.v3.parser.util.OpenAPIDeserializer
import net.minidev.json.JSONArray
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Disabled
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.ValueSource
import org.springframework.http.MediaType
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.util.bodyAsObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class OpenApiDocsIT : IntegrationTestBase() {

  @Test
  fun `open api docs are available`() {
    webTestClient.get()
      .uri("/swagger-ui/index.html?configUrl=/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
  }

  @Test
  fun `open api docs redirect to correct page`() {
    webTestClient.get()
      .uri("/swagger-ui.html")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().is3xxRedirection
      .expectHeader().value("Location") { it.contains("/swagger-ui/index.html?configUrl=/v3/api-docs/swagger-config") }
  }

  @Test
  @Disabled("TODO Enable this test once you have an endpoint. It checks that endpoints appear on the OpenAPI spec.")
  fun `the open api json contains documentation`() {
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody()
      .jsonPath("paths").isNotEmpty
  }

  @Test
  fun `the open api json contains the version number`() {
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody().jsonPath("info.version").value<String> {
        assertThat(it).startsWith(DateTimeFormatter.ISO_DATE.format(LocalDate.now()))
      }
  }

  @Test
  fun `bulk appointment outcome endpoints document their successful response`() {
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody()
      .jsonPath("$.paths['/admin/projects/{projectCode}/appointments/bulk'].put.responses['200'].content['application/json'].schema['${'$'}ref']")
      .isEqualTo("#/components/schemas/UpdateAppointmentsOutcomesResultDto")
      .jsonPath("$.paths['/supervisor/projects/{projectCode}/appointments/bulk'].put.responses['200'].content['application/json'].schema['${'$'}ref']")
      .isEqualTo("#/components/schemas/UpdateAppointmentsOutcomesResultDto")
      .jsonPath("$.paths['/admin/v2/projects/{projectCode}/appointments/bulk'].put.responses['200'].content['application/json'].schema['${'$'}ref']")
      .isEqualTo("#/components/schemas/UpdateAppointmentsOutcomesResultDto")
      .jsonPath("$.paths['/supervisor/v2/projects/{projectCode}/appointments/bulk'].put.responses['200'].content['application/json'].schema['${'$'}ref']")
      .isEqualTo("#/components/schemas/UpdateAppointmentsOutcomesResultDto")
  }

  @Test
  fun `the open api json is valid`() {
    val document = webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .bodyAsObject<String>()

    // Swagger Parser 2 expects Jackson 2, but Swagger Core 3's YAML loader uses Jackson 3.
    val result = OpenAPIDeserializer().deserialize(JsonMapper().readTree(document))
    assertThat(result.messages).isEmpty()
    assertThat(result.openAPI).isNotNull
  }

  @ParameterizedTest
  @CsvSource(value = ["/providers", "/providers/{providerCode}/teams"])
  fun `provider endpoints document deprecated admin routes and common replacements`(path: String) {
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody()
      .jsonPath("$.paths['/admin$path'].get.deprecated").isEqualTo(true)
      .jsonPath("$.paths['/admin$path'].get.description").value<String> {
        assertThat(it).contains("Deprecated in favour of GET /common$path")
      }
      .jsonPath("$.paths['/common$path'].get.responses['200']").exists()
      .jsonPath("$.paths['/common$path'].get.deprecated").doesNotExist()
  }

  @ParameterizedTest
  @ValueSource(strings = ["", "/All", "/ForCommunityPaybackAdminUI", "/DomainEventDetails", "/ForCommunityPaybackSupervisorUI"])
  fun `the schemas are in alphabetical order`(group: String) {
    val apiSpec = webTestClient.get()
      .uri("/v3/api-docs$group")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .bodyAsObject<ApiSpec>()

    assertThat(apiSpec.components.schemas.keys.toList())
      .withFailMessage { "Schemas are not in alphabetical order: ${apiSpec.components.schemas.keys}" }
      .isSorted
  }

  @ParameterizedTest
  @ValueSource(strings = ["", "/All", "/ForCommunityPaybackAdminUI", "/DomainEventDetails", "/ForCommunityPaybackSupervisorUI"])
  fun `the schema properties are in alphabetical order`(group: String) {
    val apiSpec = webTestClient.get()
      .uri("/v3/api-docs$group")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .bodyAsObject<ApiSpec>()

    val (objectSchemas, rest) = apiSpec.components.schemas.entries.partition { it.value.type == "object" }
    val (allOfSchemas, _) = rest.partition { it.value.allOf != null }

    objectSchemas.forEach { (schemaName, schema) -> schema.assertPropertiesAreSorted(schemaName) }
    allOfSchemas.forEach { (schemaName, schema) ->
      schema.allOf!!
        .filter { it.type == "object" }
        .forEachIndexed { index, subschema -> subschema.assertPropertiesAreSorted("$schemaName.allOf[$index]") }
    }
  }

  @Test
  @Disabled("TODO Enable this test once you have added security schema to OpenApiConfiguration.OpenAPi().components()")
  fun `the open api json path security requirements are valid`() {
    val result = OpenAPIV3Parser().readLocation("http://localhost:$port/v3/api-docs", null, null)

    // The security requirements of each path don't appear to be validated like they are at https://editor.swagger.io/
    // We therefore need to grab all the valid security requirements and check that each path only contains those items
    val securityRequirements = result.openAPI.security.flatMap { it.keys }
    result.openAPI.paths.forEach { pathItem ->
      assertThat(pathItem.value.get.security.flatMap { it.keys }).isSubsetOf(securityRequirements)
    }
  }

  @ParameterizedTest
  @Disabled("TODO Enable this test once you have added security schema to OpenApiConfiguration.OpenAPi().components(). Add the security scheme / roles to @CsvSource")
  @CsvSource(value = ["security-scheme-name, ROLE_"])
  fun `the security scheme is setup for bearer tokens`(key: String, role: String) {
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody()
      .jsonPath("$.components.securitySchemes.$key.type").isEqualTo("http")
      .jsonPath("$.components.securitySchemes.$key.scheme").isEqualTo("bearer")
      .jsonPath("$.components.securitySchemes.$key.description").value<String> {
        assertThat(it).contains(role)
      }
      .jsonPath("$.components.securitySchemes.$key.bearerFormat").isEqualTo("JWT")
      .jsonPath("$.security[0].$key").isEqualTo(JSONArray().apply { this.add("read") })
  }

  @Test
  @Disabled("TODO Enable this test once you have an endpoint.")
  fun `all endpoints have a security scheme defined`() {
    webTestClient.get()
      .uri("/v3/api-docs")
      .accept(MediaType.APPLICATION_JSON)
      .exchange()
      .expectStatus().isOk
      .expectBody()
      .jsonPath("$.paths[*][*][?(!@.security)]").doesNotExist()
  }

  private data class ApiSpec(val components: Components)
  private data class Components(val schemas: Map<String, Schema>)

  private data class Schema(val type: String?, val properties: Map<String, *>?, val allOf: List<Schema>?) {
    fun assertPropertiesAreSorted(schemaName: String) {
      assertThat(this.properties)
        .withFailMessage { "Schema '$schemaName' does not have any properties" }
        .isNotNull

      assertThat(this.properties!!.keys.toList())
        .withFailMessage { "Schema '$schemaName' does not have properties in alphabetical order: ${this.properties.keys}" }
        .isSorted
    }
  }
}
