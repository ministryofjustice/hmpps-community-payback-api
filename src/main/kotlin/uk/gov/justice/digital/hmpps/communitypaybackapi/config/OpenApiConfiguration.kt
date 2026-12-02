package uk.gov.justice.digital.hmpps.communitypaybackapi.config

import io.swagger.v3.oas.models.Components
import io.swagger.v3.oas.models.OpenAPI
import io.swagger.v3.oas.models.Operation
import io.swagger.v3.oas.models.info.Contact
import io.swagger.v3.oas.models.info.Info
import io.swagger.v3.oas.models.media.Content
import io.swagger.v3.oas.models.media.MediaType
import io.swagger.v3.oas.models.media.Schema
import io.swagger.v3.oas.models.parameters.HeaderParameter
import io.swagger.v3.oas.models.parameters.QueryParameter
import io.swagger.v3.oas.models.responses.ApiResponse
import io.swagger.v3.oas.models.security.SecurityScheme
import io.swagger.v3.oas.models.servers.Server
import org.springdoc.core.customizers.OpenApiCustomizer
import org.springdoc.core.models.GroupedOpenApi
import org.springframework.boot.info.BuildProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

@Configuration
class OpenApiConfiguration(buildProperties: BuildProperties) {
  private val version: String = buildProperties.version!!

  companion object {
    const val SECURITY_SCHEME_ANY_UI = "any-ui"
    const val SECURITY_SCHEME_ADMIN_UI = "admin-ui"
    const val SECURITY_SCHEME_DOMAIN_EVENT_DETAILS = "domain-event-details"
    const val SECURITY_SCHEME_SUPERVISOR_UI = "supervisor-ui"
  }

  @Bean
  fun customOpenAPI(): OpenAPI = OpenAPI()
    .servers(
      listOf(
        Server().url("https://community-payback-api-dev.hmpps.service.justice.gov.uk").description("Development"),
        Server().url("https://community-payback-api-test.hmpps.service.justice.gov.uk").description("Test"),
        Server().url("https://community-payback-api-preprod.hmpps.service.justice.gov.uk")
          .description("Pre-Production"),
        Server().url("https://community-payback-api.hmpps.service.justice.gov.uk").description("Production"),
        Server().url("http://localhost:8080").description("Local"),
      ),
    )
    .tags(
      listOf(),
    )
    .info(
      Info().title("HMPPS Community Payback Api").version(version)
        .contact(Contact().name("HMPPS Digital Studio").email("feedback@digital.justice.gov.uk")),
    )
    .components(
      Components()
        .addSecuritySchemes(
          SECURITY_SCHEME_ADMIN_UI,
          SecurityScheme().addBearerJwtRequirement(SecurityConfiguration.ROLE_ADMIN_UI),
        )
        .addSecuritySchemes(
          SECURITY_SCHEME_ANY_UI,
          SecurityScheme().addBearerJwtRequirement(SecurityConfiguration.ROLE_ADMIN_UI, SecurityConfiguration.ROLE_SUPERVISOR_UI),
        )
        .addSecuritySchemes(
          SECURITY_SCHEME_DOMAIN_EVENT_DETAILS,
          SecurityScheme().addBearerJwtRequirement(SecurityConfiguration.ROLE_DOMAIN_EVENT_DETAILS),
        )
        .addSecuritySchemes(
          SECURITY_SCHEME_SUPERVISOR_UI,
          SecurityScheme().addBearerJwtRequirement(SecurityConfiguration.ROLE_SUPERVISOR_UI),
        ),

    )

  @Bean
  fun allEndpoints(): GroupedOpenApi = GroupedOpenApi.builder()
    .group("All")
    .displayName("All Endpoints")
    .addOpenApiCustomizer(defaultErrorResponseCustomizer())
    .addOpenApiCustomizer(idempotencyKeyCustomizer())
    .addOpenApiCustomizer(validatedCustomizer())
    .addOpenApiCustomizer(stableSchemaPropertiesOrderCustomizer())
    .addOpenApiCustomizer(stableSchemaOrderCustomizer())
    .build()

  @Bean
  fun forCommunityPaybackAdminUI(): GroupedOpenApi = GroupedOpenApi.builder()
    .group("ForCommunityPaybackAdminUI")
    .displayName("For Community Payback Admin UI")
    .pathsToMatch("/admin/**", "/common/**")
    .addOpenApiCustomizer(defaultErrorResponseCustomizer())
    .addOpenApiCustomizer(idempotencyKeyCustomizer())
    .addOpenApiCustomizer(validatedCustomizer())
    .addOpenApiCustomizer(stableSchemaPropertiesOrderCustomizer())
    .addOpenApiCustomizer(stableSchemaOrderCustomizer())
    .build()

  @Bean
  fun forDomainEvents(): GroupedOpenApi = GroupedOpenApi.builder()
    .group("DomainEventDetails")
    .displayName("Domain Event Details")
    .pathsToMatch("/domain-event-details/**")
    .addOpenApiCustomizer(defaultErrorResponseCustomizer())
    .addOpenApiCustomizer(idempotencyKeyCustomizer())
    .addOpenApiCustomizer(validatedCustomizer())
    .addOpenApiCustomizer(stableSchemaPropertiesOrderCustomizer())
    .addOpenApiCustomizer(stableSchemaOrderCustomizer())
    .build()

  @Bean
  fun forSupervisorUI(): GroupedOpenApi = GroupedOpenApi.builder()
    .group("ForCommunityPaybackSupervisorUI")
    .displayName("For Community Payback Supervisor UI")
    .pathsToMatch("/supervisor/**", "/common/**")
    .addOpenApiCustomizer(defaultErrorResponseCustomizer())
    .addOpenApiCustomizer(idempotencyKeyCustomizer())
    .addOpenApiCustomizer(validatedCustomizer())
    .addOpenApiCustomizer(stableSchemaPropertiesOrderCustomizer())
    .addOpenApiCustomizer(stableSchemaOrderCustomizer())
    .build()

  private fun SecurityScheme.addBearerJwtRequirement(vararg roles: String): SecurityScheme = type(SecurityScheme.Type.HTTP)
    .scheme("bearer")
    .bearerFormat("JWT")
    .`in`(SecurityScheme.In.HEADER)
    .name("Authorization")
    .description("A HMPPS Auth access token with one of the roles `${roles.toList()}`.")

  /**
   * Adds 401, 403 and 500 error response structures to all endpoints, aligned
   * with the responses returned by [CommunityPaybackApiExceptionHandler]
   */
  fun defaultErrorResponseCustomizer(): OpenApiCustomizer = OpenApiCustomizer { openApi: OpenAPI ->
    checkNotNull(openApi.components.schemas.keys.firstOrNull { it == "ErrorResponse" }) {
      """/components/schemas/ErrorResponse must exist so it can be referred to for
        for default error responses. Ensure at least one API is defined in code that
         explicitly references the `ErrorResponse` type
      """.trimMargin()
    }

    openApi.paths.values.forEach { pathItem ->
      pathItem.readOperations().forEach { operation ->
        val responses = operation.responses

        addDefaultErrorResponse(responses, "401", "Not authenticated")
        addDefaultErrorResponse(responses, "403", "Unauthorized")
        addDefaultErrorResponse(responses, "500", "Unexpected error")
      }
    }
  }

  fun idempotencyKeyCustomizer(): OpenApiCustomizer = OpenApiCustomizer { openApi: OpenAPI ->
    openApi.paths.values.forEach { pathItem ->
      pathItem.readOperations().forEach { operation ->

        if (operation.tags.contains("supportsIdempotencyKey")) {
          operation.addParametersItem(
            HeaderParameter()
              .required(false)
              .description("If defined and the key and request body has previously resulted in a successful outcome, the previous result will be returned. Keys should be unique across all endpoints")
              .name("Idempotency-key"),
          )
        }
      }
    }
  }

  fun validatedCustomizer(): OpenApiCustomizer = OpenApiCustomizer { openApi: OpenAPI ->
    val addConfirmWarningsQueryParam = { o: Operation ->
      o.addParametersItem(
        QueryParameter()
          .required(false)
          .description(
            "This query parameter indicates that a user has confirmed that they wish to proceed despite any warnings that may be present.\n\n" +
              "If present and set to `true` then validation rules for warnings will not be processed.",
          )
          .schema(Schema<Boolean>().also { it.addType("boolean") })
          .name("confirmWarnings"),
      )
    }

    openApi.paths.values.forEach { pathItem ->
      pathItem.post?.let { addConfirmWarningsQueryParam(it) }
      pathItem.put?.let { addConfirmWarningsQueryParam(it) }
      pathItem.patch?.let { addConfirmWarningsQueryParam(it) }
    }
  }

  @Bean
  fun stableSchemaOrderCustomizer(): OpenApiCustomizer = OpenApiCustomizer { openApi: OpenAPI ->
    openApi.components.schemas = openApi.components.schemas.toSortedMap()
  }

  @Bean
  fun stableSchemaPropertiesOrderCustomizer(): OpenApiCustomizer = OpenApiCustomizer { openApi: OpenAPI ->
    openApi.components.schemas.values.forEach { value ->
      value.properties = value.properties?.toSortedMap()
      value.allOf?.forEach { subschema -> subschema.properties = subschema.properties?.toSortedMap() }
    }
  }

  private fun addDefaultErrorResponse(
    responses: MutableMap<String, ApiResponse>,
    code: String,
    description: String,
  ) {
    if (!responses.containsKey(code)) {
      responses[code] = ApiResponse()
        .description(description)
        .content(
          Content().addMediaType(
            "application/json",
            MediaType().schema(createErrorSchemaRef()),
          ),
        )
    }
  }

  private fun createErrorSchemaRef(): Schema<*> {
    val schema = Schema<Any>()
    schema.`$ref` = "ErrorResponse"
    return schema
  }
}
