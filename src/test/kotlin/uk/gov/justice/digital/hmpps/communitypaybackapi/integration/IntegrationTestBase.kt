package uk.gov.justice.digital.hmpps.communitypaybackapi.integration

import org.junit.jupiter.api.BeforeEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.getBean
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment.RANDOM_PORT
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import org.springframework.test.web.reactive.server.WebTestClient
import org.wiremock.spring.EnableWireMock
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEventEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentTaskEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.config.ClockConfiguration
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.container.LocalStackContainer
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.container.LocalStackContainer.setLocalStackProperties
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.container.PostgresContainer
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.container.PostgresContainer.setPostgresProperties
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.container.RedisContainer
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.container.RedisContainer.setRedisProperties
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.wiremock.ArnsMockServer
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.wiremock.CommunityPaybackAndDeliusMockServer
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.wiremock.HmppsAuthMockServer
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.wiremock.ProbationAccessControlMockServer
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.wiremock.ProbationOffenderSearchMockServer
import uk.gov.justice.digital.hmpps.subjectaccessrequest.SarIntegrationTestHelperConfig
import uk.gov.justice.hmpps.test.kotlin.auth.JwtAuthorisationHelper

@SpringBootTest(webEnvironment = RANDOM_PORT)
@ActiveProfiles("integrationtest")
@AutoConfigureWebTestClient(timeout = "P1D")
@EnableWireMock
@Import(SarIntegrationTestHelperConfig::class)
abstract class IntegrationTestBase {

  @LocalServerPort
  protected var port: Int = 0

  @Autowired
  protected lateinit var ctx: ApplicationContext

  @Autowired
  protected lateinit var webTestClient: WebTestClient

  @Autowired
  protected lateinit var jwtAuthHelper: JwtAuthorisationHelper

  @Autowired
  protected lateinit var clock: ClockConfiguration.MutableClock

  @BeforeEach
  fun before() {
    // this provides an oauth token for any calls to upstream APIs
    HmppsAuthMockServer.stubGrantToken()
  }

  @BeforeEach
  fun clearAppointments() {
    ctx.getBean<AdjustmentEventEntityRepository>().deleteAll()
    ctx.getBean<AdjustmentEntityRepository>().deleteAll()
    ctx.getBean<AppointmentEventEntityRepository>().deleteAll()
    ctx.getBean<AppointmentTaskEntityRepository>().deleteAll()
    ctx.getBean<AppointmentEntityRepository>().deleteAll()
  }

  companion object {
    private val localStackContainer = LocalStackContainer.instance
    private val postgresContainer = PostgresContainer.instance
    private val redisContainer = RedisContainer.instance

    @JvmStatic
    @DynamicPropertySource
    fun properties(registry: DynamicPropertyRegistry) {
      System.setProperty("aws.region", "eu-west-2")

      localStackContainer?.also { setLocalStackProperties(it, registry) }
      postgresContainer?.also { setPostgresProperties(it, registry) }
      redisContainer?.also { setRedisProperties(it, registry) }
    }
  }

  internal fun setAuthorisation(
    username: String? = "AUTH_ADM",
    roles: List<String> = listOf(),
    scopes: List<String> = listOf("read"),
  ): (HttpHeaders) -> Unit = jwtAuthHelper.setAuthorisationHeader(username = username, scope = scopes, roles = roles)

  protected fun stubPingWithResponse(status: Int) {
    ArnsMockServer.stubHealthPing(status)
    CommunityPaybackAndDeliusMockServer.stubHealthPing(status)
    HmppsAuthMockServer.stubHealthPing(status)
    ProbationAccessControlMockServer.stubHealthPing(status)
    ProbationOffenderSearchMockServer.stubHealthPing(status)
  }

  fun <S : WebTestClient.RequestHeadersSpec<S>> S.addAdminUiAuthHeader(username: String = "AUTH_ADM"): S = this.headers(
    setAuthorisation(
      username = username,
      roles = listOf("ROLE_COMMUNITY_PAYBACK__COMMUNITY_PAYBACK_UI"),
    ),
  ) as S

  fun <S : WebTestClient.RequestHeadersSpec<S>> S.addSupervisorUiAuthHeader(username: String = "AUTH_ADM"): S = this.headers(
    setAuthorisation(
      username = username,
      roles = listOf("ROLE_COMMUNITY_PAYBACK__SUPERVISOR"),
    ),
  ) as S
}
