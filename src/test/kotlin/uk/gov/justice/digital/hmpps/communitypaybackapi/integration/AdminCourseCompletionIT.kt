package uk.gov.justice.digital.hmpps.communitypaybackapi.integration

import com.github.tomakehurst.wiremock.client.WireMock
import com.github.tomakehurst.wiremock.client.WireMock.containing
import com.github.tomakehurst.wiremock.client.WireMock.equalTo
import com.github.tomakehurst.wiremock.client.WireMock.matchingJsonPath
import com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor
import com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.beans.factory.getBean
import org.springframework.data.repository.findByIdOrNull
import org.springframework.hateoas.PagedModel
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCaseSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDNameCode
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProject
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProjectAndLocation
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDSupervisorSummaries
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDSupervisorSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpwDetails
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.atFirstSecondOfDay
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.atLastSecondOfDay
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.toLocalTimeEuropeLondon
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionCreditTimeDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionDontCreditTimeDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionDraftResolutionDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionRecommendationDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionResolutionDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionResolutionTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.EteCourseCompletionEventDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.CommunityCampusPduEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionDraftResolutionEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionDraftResolutionRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventResolutionEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventResolutionRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionResolution
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.unallocated
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.validNoOutcome
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.failed
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.passed
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.SchedulingIT.Companion.EVENT_NUMBER
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.util.DatabasePurgeUtils
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.util.DomainEventAsserter
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.util.bodyAsObject
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.wiremock.CommunityPaybackAndDeliusMockServer
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.wiremock.CommunityPaybackAndDeliusMockServer.ExpectedAppointmentCreate
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.wiremock.CommunityPaybackAndDeliusMockServer.ExpectedAppointmentUpdate
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentIdGenerator
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.util.UUID

class AdminCourseCompletionIT : IntegrationTestBase() {

  @Autowired
  lateinit var communityCampusPduEntityRepository: CommunityCampusPduEntityRepository

  @Autowired
  lateinit var eteCourseCompletionEventEntityRepository: EteCourseCompletionEventEntityRepository

  @Autowired
  lateinit var eteCourseCompletionEventResolutionRepository: EteCourseCompletionEventResolutionRepository

  @Autowired
  lateinit var eteCourseCompletionDraftResolutionRepository: EteCourseCompletionDraftResolutionRepository

  @Autowired
  lateinit var domainEventAsserter: DomainEventAsserter

  @Autowired
  lateinit var databasePurgeUtils: DatabasePurgeUtils

  @MockitoSpyBean
  lateinit var appointmentIdGenerator: AppointmentIdGenerator

  companion object {
    const val CRN = "X12345"
    const val DELIUS_EVENT_NUMBER = 5
    const val PROJECT_CODE = "PRJ001"
  }

  @Nested
  @DisplayName("GET /providers/N07/course-completions")
  inner class GetCourseCompletionsEndpoint {

    @BeforeEach
    fun setUp() {
      databasePurgeUtils.deleteAllEteData()
    }

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.get()
        .uri("/admin/providers/N07/course-completions")
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      webTestClient.get()
        .uri("/admin/providers/N07/course-completions")
        .headers(setAuthorisation())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.get()
        .uri("/admin/providers/N07/course-completions")
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return results for requested provider only`() {
      val walesProviderEvent1 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = communityCampusPduEntityRepository.findByNameIgnoreCase("Dyfed Powys")!!,
        ),
      )

      val walesProviderEvent2 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = communityCampusPduEntityRepository.findByNameIgnoreCase("Cwm Taf Morgannwg")!!,
        ),
      )

      // london
      eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = communityCampusPduEntityRepository.findByNameIgnoreCase("Enfield and Haringey")!!,
        ),
      )

      val pagedCourseCompletions = webTestClient.get()
        .uri("/admin/providers/N03/course-completions")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(pagedCourseCompletions.content.map { it.id }).containsExactlyInAnyOrder(walesProviderEvent1.id, walesProviderEvent2.id)
    }

    @Test
    fun `should return results for requested pdu only`() {
      val walesPdu1 = communityCampusPduEntityRepository.findByNameIgnoreCase("Dyfed Powys")!!
      val walesPdu2 = communityCampusPduEntityRepository.findByNameIgnoreCase("Cwm Taf Morgannwg")!!

      val walesPdu1Completion1 = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = walesPdu1))
      val walesPdu1Completion2 = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = walesPdu1))
      eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = walesPdu2))

      val pagedCourseCompletions = webTestClient.get()
        .uri("/admin/providers/N03/course-completions?pduId=${walesPdu1.id}")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(pagedCourseCompletions.content.map { it.id }).containsExactlyInAnyOrder(walesPdu1Completion1.id, walesPdu1Completion2.id)
    }

    @Test
    fun `should return OK for one course completion`() {
      val entity = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx),
      )

      val pagedCourseCompletions = webTestClient.get()
        .uri("/admin/providers/${entity.pdu.providerCode}/course-completions")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(pagedCourseCompletions.content).hasSize(1)
      assertThat(pagedCourseCompletions.content.first().id).isEqualTo(entity.id)
    }

    @Test
    fun `should exclude failed completions by default`() {
      val pdu = communityCampusPduEntityRepository.findByNameIgnoreCase("Dyfed Powys")!!

      val completionPassed = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = pdu))
      eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.failed(ctx).copy(pdu = pdu))

      val pagedCourseCompletions = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(pagedCourseCompletions.content.map { it.id }).containsExactly(completionPassed.id)
    }

    @Test
    fun `should exclude failed completions when show course failures is not requested`() {
      val pdu = communityCampusPduEntityRepository.findByNameIgnoreCase("Dyfed Powys")!!

      val completionPassed = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = pdu))
      eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.failed(ctx).copy(pdu = pdu))

      val pagedCourseCompletions = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions?showCourseFailures=No")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(pagedCourseCompletions.content.map { it.id }).containsExactly(completionPassed.id)
    }

    @Test
    fun `should show all completions when show course failures requested`() {
      val pdu = communityCampusPduEntityRepository.findByNameIgnoreCase("Dyfed Powys")!!

      val completionPassed = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = pdu))
      val completionFailed1 = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.failed(ctx).copy(pdu = pdu, attempts = 1))
      val completionFailed2 = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.failed(ctx).copy(pdu = pdu, attempts = 2))
      val completionFailed3 = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.failed(ctx).copy(pdu = pdu, attempts = 3))

      val pagedCourseCompletions = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions?showCourseFailures=Yes")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(pagedCourseCompletions.content.map { it.id }).containsExactlyInAnyOrder(completionPassed.id, completionFailed1.id, completionFailed2.id, completionFailed3.id)
    }

    @Test
    fun `should show only failures on the third attempt when 'OnlyWhenMaxAttemptsReached' requested`() {
      val pdu = communityCampusPduEntityRepository.findByNameIgnoreCase("Dyfed Powys")!!

      val completionPassed = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = pdu))
      eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.failed(ctx).copy(pdu = pdu, attempts = 1))
      eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.failed(ctx).copy(pdu = pdu, attempts = 2))
      val completionFailed3 = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.failed(ctx).copy(pdu = pdu, attempts = 3))

      val pagedCourseCompletions = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions?showCourseFailures=OnlyWhenMaxAttemptsReached")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(pagedCourseCompletions.content.map { it.id }).containsExactlyInAnyOrder(completionPassed.id, completionFailed3.id)
    }

    @Test
    fun `should apply date range`() {
      val pdu = communityCampusPduEntityRepository.findAll().first()

      // before range
      eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
          completionDateTime = LocalDate.of(2026, 5, 9).atFirstSecondOfDay(),
        ),
      )

      val inRange1 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
          completionDateTime = LocalDate.of(2026, 5, 10).atFirstSecondOfDay(),
        ),
      )

      val inRange2 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
          completionDateTime = LocalDate.of(2026, 6, 20).atLastSecondOfDay(),
        ),
      )

      // after range
      eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
          completionDateTime = LocalDate.of(2026, 6, 21).atFirstSecondOfDay(),
        ),
      )

      val pagedCourseCompletions = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions?dateFrom=2026-05-10&dateTo=2026-06-20&sort=completionDateTime,asc")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(pagedCourseCompletions.content).hasSize(2)
      assertThat(pagedCourseCompletions.content.first().id).isEqualTo(inRange1.id)
      assertThat(pagedCourseCompletions.content.last().id).isEqualTo(inRange2.id)
    }

    @Test
    fun `should return resolved and unresolved if no resolution filter defined`() {
      val pdu = communityCampusPduEntityRepository.findAll().first()

      val resolved = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
        ),
      )
      eteCourseCompletionEventResolutionRepository.save(
        EteCourseCompletionEventResolutionEntity.valid(ctx).copy(
          eteCourseCompletionEvent = resolved,
        ),
      )

      val unresolved = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
        ),
      )

      val result = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(result.content.map { it.id }).containsExactlyInAnyOrder(resolved.id, unresolved.id)
    }

    @Test
    fun `should only return resolved if resolved requested`() {
      val pdu = communityCampusPduEntityRepository.findAll().first()

      val resolved = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
        ),
      )

      eteCourseCompletionEventResolutionRepository.save(
        EteCourseCompletionEventResolutionEntity.valid(ctx).copy(
          eteCourseCompletionEvent = resolved,
        ),
      )

      // unresolved
      eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
        ),
      )

      val result = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions?resolutionStatus=Resolved")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(result.content.map { it.id }).containsExactlyInAnyOrder(resolved.id)
    }

    @Test
    fun `should only return unresolved if unresolved requested`() {
      val pdu = communityCampusPduEntityRepository.findAll().first()

      val resolved = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
        ),
      )

      eteCourseCompletionEventResolutionRepository.save(
        EteCourseCompletionEventResolutionEntity.valid(ctx).copy(
          eteCourseCompletionEvent = resolved,
        ),
      )

      val unresolved = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
        ),
      )

      val result = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions?resolutionStatus=Unresolved")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(result.content.map { it.id }).containsExactlyInAnyOrder(unresolved.id)
    }

    @Test
    fun `should return results with any attempt count if attempts parameter is not defined`() {
      val pdu = communityCampusPduEntityRepository.findAll().first()

      val firstAttemptCompletion = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = pdu, attempts = 1))
      val secondAttemptCompletion = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = pdu, attempts = 2))
      val thirdAttemptCompletion = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = pdu, attempts = 3))

      val result = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(result.content.map { it.id }).containsExactlyInAnyOrder(firstAttemptCompletion.id, secondAttemptCompletion.id, thirdAttemptCompletion.id)
    }

    @Test
    fun `should return results with any external reference if external reference parameter is not defined`() {
      val pdu = communityCampusPduEntityRepository.findAll().first()

      val completion1 = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = pdu, externalReference = "EXT-REF-000001"))
      val completion2 = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = pdu, externalReference = "EXT-REF-000002"))
      val completion3 = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = pdu, externalReference = "EXT-REF-000003"))

      val result = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(result.content.map { it.id }).containsExactlyInAnyOrder(completion1.id, completion2.id, completion3.id)
    }

    @Test
    fun `should only return results with the requested external reference`() {
      val pdu = communityCampusPduEntityRepository.findAll().first()

      val completion1 = eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = pdu, externalReference = "EXT-REF-000001"))
      eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = pdu, externalReference = "EXT-REF-000002"))
      eteCourseCompletionEventEntityRepository.save(EteCourseCompletionEventEntity.passed(ctx).copy(pdu = pdu, externalReference = "EXT-REF-000003"))

      val result = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions?externalReference=EXT-REF-000001")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(result.content.map { it.id }).containsExactlyInAnyOrder(completion1.id)
    }

    @Test
    fun `should apply office filter`() {
      val pdu = communityCampusPduEntityRepository.findAll().first()

      eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
          office = "Hammersmith",
        ),
      )

      val inOffice = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
          office = "Whitechapel",
        ),
      )

      val pagedCourseCompletions = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions?office=Whitechapel")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(pagedCourseCompletions.content).hasSize(1)
      assertThat(pagedCourseCompletions.content.first().id).isEqualTo(inOffice.id)
    }

    @Test
    fun `should apply multiple office filters`() {
      val pdu = communityCampusPduEntityRepository.findAll().first()

      eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
          office = "Hammersmith",
        ),
      )

      val inOffice1 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
          office = "Whitechapel",
        ),
      )

      val inOffice2 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          pdu = pdu,
          office = "Croydon",
        ),
      )

      val pagedCourseCompletions = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions?office=Whitechapel&office=Croydon")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(pagedCourseCompletions.content.map { it.id }).containsExactlyInAnyOrder(
        inOffice1.id,
        inOffice2.id,
      )
    }

    @Test
    fun `should return OK for multiple course completions with pagination`() {
      val pdu = communityCampusPduEntityRepository.findAll().first()

      repeat(10) {
        eteCourseCompletionEventEntityRepository.save(
          EteCourseCompletionEventEntity.passed(ctx).copy(
            pdu = pdu,
          ),
        )
      }

      val pagedCourseCompletionsPage1 = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions?page=0&size=5")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(pagedCourseCompletionsPage1.metadata?.totalPages).isEqualTo(2)
      assertThat(pagedCourseCompletionsPage1.metadata?.size).isEqualTo(5)
      assertThat(pagedCourseCompletionsPage1.metadata?.number).isEqualTo(0)
      assertThat(pagedCourseCompletionsPage1.content).hasSize(5)

      val pagedCourseCompletionsPage2 = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions?page=1&size=5")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(pagedCourseCompletionsPage2.metadata?.totalPages).isEqualTo(2)
      assertThat(pagedCourseCompletionsPage2.metadata?.size).isEqualTo(5)
      assertThat(pagedCourseCompletionsPage2.metadata?.number).isEqualTo(1)
      assertThat(pagedCourseCompletionsPage2.content).hasSize(5)
    }

    @Test
    fun `should return OK for multiple course completions with sorting`() {
      val pdu = communityCampusPduEntityRepository.findAll().first()

      eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          firstName = "John",
          lastName = "Smith",
          pdu = pdu,
        ),
      )
      eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          firstName = "John",
          lastName = "Doe",
          pdu = pdu,
        ),
      )
      eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          firstName = "Pi",
          lastName = "Patel",
          pdu = pdu,
        ),
      )
      eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          firstName = "Zack",
          lastName = "Jones",
          pdu = pdu,
        ),
      )

      val pagedCourseCompletionsPage = webTestClient.get()
        .uri("/admin/providers/${pdu.providerCode}/course-completions?&sort=firstName,lastName,desc")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PagedModel<EteCourseCompletionEventDto>>()

      assertThat(pagedCourseCompletionsPage.content).hasSize(4)
      val contentList = pagedCourseCompletionsPage.content.toList()
      assertThat(contentList[0].firstName).isEqualTo("Zack")
      assertThat(contentList[0].lastName).isEqualTo("Jones")
      assertThat(contentList[1].firstName).isEqualTo("Pi")
      assertThat(contentList[1].lastName).isEqualTo("Patel")
      assertThat(contentList[2].firstName).isEqualTo("John")
      assertThat(contentList[2].lastName).isEqualTo("Smith")
      assertThat(contentList[3].firstName).isEqualTo("John")
      assertThat(contentList[3].lastName).isEqualTo("Doe")
    }
  }

  @Nested
  @DisplayName("POST /course-completion/{eteCourseCompletionEventId}/resolution")
  inner class PostCourseCompletionResolution {

    @BeforeEach
    fun setUp() {
      databasePurgeUtils.deleteAllEteData()
    }

    @BeforeEach
    fun setupCommonWiremocks() {
      val project = NDProject.valid(ctx).copy(code = PROJECT_CODE, actualEndDateExclusive = null)
      CommunityPaybackAndDeliusMockServer.setupGetProjectResponse(project)
      CommunityPaybackAndDeliusMockServer.setupGetTeamSupervisorsResponse(
        forProject = project,
        supervisorSummaries = NDSupervisorSummaries(listOf(NDSupervisorSummary.unallocated())),
      )
    }

    @Test
    fun `should return unauthorized if no token`() {
      val id = UUID.randomUUID()
      webTestClient.post()
        .uri("/admin/course-completion/$id/resolution")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(CourseCompletionResolutionDto.valid())
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      val id = UUID.randomUUID()
      webTestClient.post()
        .uri("/admin/course-completions/$id/resolution")
        .headers(setAuthorisation())
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(CourseCompletionResolutionDto.valid())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      val id = UUID.randomUUID()
      webTestClient.post()
        .uri("/admin/course-completions/$id/resolution")
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(CourseCompletionResolutionDto.valid())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return 404 if course completion not found`() {
      webTestClient.post()
        .uri("/admin/course-completions/${UUID.randomUUID()}/resolution")
        .addAdminUiAuthHeader("theusername")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(CourseCompletionResolutionDto.valid(ctx))
        .exchange()
        .expectStatus()
        .isNotFound
    }

    @Test
    fun `should error if validation fails`() {
      val eventEntity = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx).copy(),
      )

      val resolution = CourseCompletionResolutionDto.valid().copy(
        type = CourseCompletionResolutionTypeDto.CREDIT_TIME,
        creditTimeDetails = CourseCompletionCreditTimeDetailsDto.valid().copy(
          contactOutcomeCode = "WRONG",
        ),
      )

      webTestClient.post()
        .uri("/admin/course-completions/${eventEntity.id}/resolution")
        .addAdminUiAuthHeader("theusername")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(resolution)
        .exchange()
        .expectStatus()
        .isBadRequest
    }

    @Test
    fun `if type is DONT_CREDIT_TIME, just record resolution and notes`() {
      val eventEntity = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx),
      )

      val resolutionDto = CourseCompletionResolutionDto.valid(ctx).copy(
        type = CourseCompletionResolutionTypeDto.DONT_CREDIT_TIME,
        crn = CRN,
        creditTimeDetails = null,
        dontCreditTimeDetails = CourseCompletionDontCreditTimeDetailsDto(
          notes = "Some notes",
        ),
      )

      webTestClient.post()
        .uri("/admin/course-completions/${eventEntity.id}/resolution")
        .addAdminUiAuthHeader("theusername")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(resolutionDto)
        .exchange()
        .expectStatus()
        .isNoContent

      val resolutionEntity = eteCourseCompletionEventEntityRepository.findByIdOrNull(eventEntity.id)!!.resolution!!
      assertThat(resolutionEntity.resolution).isEqualTo(EteCourseCompletionResolution.DONT_CREDIT_TIME)
      assertThat(resolutionEntity.notes).isEqualTo("Some notes")
    }

    @Test
    fun `if type is CREDIT_TIME, should create appointment when appointmentIdToUpdate is null`() {
      val eventEntity = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx).copy(),
      )

      val resolution = CourseCompletionResolutionDto.valid(ctx).copy(
        type = CourseCompletionResolutionTypeDto.CREDIT_TIME,
        crn = CRN,
        creditTimeDetails = CourseCompletionCreditTimeDetailsDto.valid(ctx).copy(
          date = LocalDate.of(2021, 1, 30),
          deliusEventNumber = DELIUS_EVENT_NUMBER,
          appointmentIdToUpdate = null,
          projectCode = PROJECT_CODE,
          minutesToCredit = 90,
        ),
      )

      val appointmentId = UUID.randomUUID()
      doReturn(appointmentId).whenever(appointmentIdGenerator).generateId(any())
      CommunityPaybackAndDeliusMockServer.setupDeleteAppointmentResponse(appointmentId)

      CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForCreateAppointment(
        crn = CRN,
        eventNumber = DELIUS_EVENT_NUMBER,
        project = NDProject.valid(ctx).copy(code = PROJECT_CODE, actualEndDateExclusive = null),
      )
      CommunityPaybackAndDeliusMockServer.setupPostAppointmentsResponse(projectCode = PROJECT_CODE, appointmentCount = 1)

      webTestClient.post()
        .uri("/admin/course-completions/${eventEntity.id}/resolution")
        .addAdminUiAuthHeader("theusername")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(resolution)
        .exchange()
        .expectStatus()
        .isNoContent

      val expectedAppointment = ExpectedAppointmentCreate(
        crn = CRN,
        eventNumber = DELIUS_EVENT_NUMBER,
        date = LocalDate.of(2021, 1, 30),
        startTime = eventEntity.completionDateTime.toLocalTimeEuropeLondon().minusMinutes(90),
        endTime = eventEntity.completionDateTime.toLocalTimeEuropeLondon(),
      )

      CommunityPaybackAndDeliusMockServer.verifyPostAppointmentsRequest(
        projectCode = PROJECT_CODE,
        expectedAppointments = listOf(expectedAppointment),
      )

      val resolutionEntity = eteCourseCompletionEventEntityRepository.findByIdOrNull(eventEntity.id)!!.resolution!!
      assertThat(resolutionEntity.resolution).isEqualTo(EteCourseCompletionResolution.CREDIT_TIME)
    }

    @ParameterizedTest(name = "{0} minutes credits {2} appointment(s) of {1} minutes on the same date")
    @CsvSource(
      "90, 90, 1, 13:30, 15:00",
      "1380, 1380, 1, 00:01, 23:01",
      "1438, 1438, 1, 00:01, 23:59",
      "1439, 1439, 1, 00:00, 23:59",
      "1440, 720, 2, 03:00, 15:00",
      "1500, 750, 2, 02:30, 15:00",
      "1800, 900, 2, 00:00, 15:00",
      "2880, 960, 3, 00:01, 16:01",
      "3000, 1000, 3, 00:01, 16:41",
    )
    fun `should credit the full course completion duration across same date appointments`(
      minutesToCredit: Long,
      minutesPerAppointment: Long,
      appointmentCount: Int,
      expectedStartTime: LocalTime,
      expectedEndTime: LocalTime,
    ) {
      val date = LocalDate.of(2026, 1, 30)
      val eventEntity = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx).copy(
          completionDateTime = OffsetDateTime.parse("2026-01-30T15:00:00Z"),
        ),
      )
      val resolution = CourseCompletionResolutionDto.valid(ctx).copy(
        type = CourseCompletionResolutionTypeDto.CREDIT_TIME,
        crn = CRN,
        creditTimeDetails = CourseCompletionCreditTimeDetailsDto.valid(ctx).copy(
          date = date,
          deliusEventNumber = DELIUS_EVENT_NUMBER,
          appointmentIdToUpdate = null,
          projectCode = PROJECT_CODE,
          minutesToCredit = minutesToCredit,
          contactOutcomeCode = ContactOutcomeEntity.CODE_ATTENDED_COMPLIED,
          notes = "Credit the full course completion duration",
        ),
      )
      val appointmentIds = List(appointmentCount) { UUID.randomUUID() }
      // like the real generator, the same request always gets the same ID
      val generatedIds = mutableMapOf<Any, UUID>()
      val unusedIds = appointmentIds.iterator()
      doAnswer { generatedIds.getOrPut(it.getArgument<Any>(0)) { unusedIds.next() } }.whenever(appointmentIdGenerator).generateId(any())
      appointmentIds.forEach { CommunityPaybackAndDeliusMockServer.setupDeleteAppointmentResponse(it) }
      CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForCreateAppointment(
        crn = CRN,
        eventNumber = DELIUS_EVENT_NUMBER,
        project = NDProject.valid(ctx).copy(code = PROJECT_CODE, actualEndDateExclusive = null),
      )
      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(
        crn = CRN,
        case = NDCaseSummary.valid().copy(crn = CRN),
        unpaidWorkDetails = listOf(
          NDUpwDetails.valid().copy(
            eventNumber = DELIUS_EVENT_NUMBER,
            sentenceDate = date.minusYears(1),
            requiredMinutes = 18000,
            completedMinutes = 0,
            adjustments = 0,
            completedEteMinutes = 0,
          ),
        ),
      )
      CommunityPaybackAndDeliusMockServer.setupPostAppointmentsResponse(projectCode = PROJECT_CODE, appointmentCount = appointmentCount)

      webTestClient.post()
        .uri("/admin/course-completions/${eventEntity.id}/resolution")
        .addAdminUiAuthHeader("theusername")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(resolution)
        .exchange()
        .expectStatus()
        .isNoContent

      CommunityPaybackAndDeliusMockServer.verifyPostAppointmentsRequest(
        projectCode = PROJECT_CODE,
        expectedAppointments = List(appointmentCount) {
          ExpectedAppointmentCreate(
            crn = CRN,
            eventNumber = DELIUS_EVENT_NUMBER,
            date = date,
            startTime = expectedStartTime,
            endTime = expectedEndTime,
          )
        },
      )
      val request = postRequestedFor(urlEqualTo("/community-payback-and-delius/projects/$PROJECT_CODE/appointments"))
        .withRequestBody(matchingJsonPath("$.appointments.length()", equalTo(appointmentCount.toString())))
      appointmentIds.forEachIndexed { index, appointmentId ->
        request
          .withRequestBody(matchingJsonPath("$.appointments[$index].reference", equalTo(appointmentId.toString())))
          .withRequestBody(matchingJsonPath("$.appointments[$index].minutesCredited", equalTo(minutesPerAppointment.toString())))
          .withRequestBody(matchingJsonPath("$.appointments[$index].notes", containing("Credit the full course completion duration")))
        if (appointmentCount > 1) {
          request.withRequestBody(matchingJsonPath("$.appointments[$index].notes", containing("Course completion appointment ${index + 1} of $appointmentCount")))
        }
      }
      WireMock.verify(1, request)
      val appointments = ctx.getBean<AppointmentEntityRepository>().findAll()
      assertThat(appointments.map { it.id }).containsExactlyInAnyOrderElementsOf(appointmentIds)
      assertThat(appointments).allSatisfy { assertThat(it.date).isEqualTo(date) }
      val resolutionEntity = eteCourseCompletionEventEntityRepository.findByIdOrNull(eventEntity.id)!!.resolution!!
      assertThat(resolutionEntity.resolution).isEqualTo(EteCourseCompletionResolution.CREDIT_TIME)
      assertThat(resolutionEntity.minutesCredited).isEqualTo(minutesToCredit)
      assertThat(resolutionEntity.deliusAppointmentCreated).isTrue()
      assertThat(resolutionEntity.deliusAppointmentId).isIn(appointments.map { it.deliusId })
      assertThat(eteCourseCompletionEventResolutionRepository.existsByDeliusAppointmentId(appointments.map { it.deliusId }))
        .containsExactlyInAnyOrderElementsOf(appointments.map { it.deliusId })
      assertThat(resolutionEntity.notes).isEqualTo("Credit the full course completion duration")
    }

    @Test
    fun `if type is CREDIT_TIME, should split the credit between the existing appointment and a new appointment on the same date`() {
      val existingAppointmentId = 12345L
      val date = LocalDate.of(2026, 1, 30)
      val createdAppointmentId = UUID.randomUUID()

      CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForUpdateAppointment(
        existingAppointment = NDAppointment.validNoOutcome(ctx).copy(
          id = existingAppointmentId,
          project = NDProjectAndLocation.valid().copy(code = PROJECT_CODE),
          date = date.minusDays(1),
          event = NDEvent.valid().copy(number = DELIUS_EVENT_NUMBER),
          case = NDCaseSummary.valid().copy(crn = CRN),
        ),
        username = "theusername",
        project = NDProject.valid(ctx).copy(code = PROJECT_CODE, actualEndDateExclusive = null),
      )
      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(
        crn = CRN,
        case = NDCaseSummary.valid().copy(crn = CRN),
        unpaidWorkDetails = listOf(
          NDUpwDetails.valid().copy(
            eventNumber = DELIUS_EVENT_NUMBER,
            sentenceDate = date.minusYears(1),
            requiredMinutes = 18000,
            completedMinutes = 0,
            adjustments = 0,
            completedEteMinutes = 0,
          ),
        ),
      )
      CommunityPaybackAndDeliusMockServer.setupPutAppointmentResponse(projectCode = PROJECT_CODE, appointmentId = existingAppointmentId)
      doReturn(createdAppointmentId).whenever(appointmentIdGenerator).generateId(any())
      CommunityPaybackAndDeliusMockServer.setupDeleteAppointmentResponse(createdAppointmentId)
      CommunityPaybackAndDeliusMockServer.setupPostAppointmentsResponse(projectCode = PROJECT_CODE, appointmentCount = 1)

      val eventEntity = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx).copy(
          completionDateTime = OffsetDateTime.parse("2026-01-30T15:00:00Z"),
        ),
      )
      val resolution = CourseCompletionResolutionDto.valid(ctx).copy(
        type = CourseCompletionResolutionTypeDto.CREDIT_TIME,
        crn = CRN,
        creditTimeDetails = CourseCompletionCreditTimeDetailsDto.valid(ctx).copy(
          date = date,
          deliusEventNumber = DELIUS_EVENT_NUMBER,
          appointmentIdToUpdate = existingAppointmentId,
          projectCode = PROJECT_CODE,
          minutesToCredit = 1500,
          contactOutcomeCode = ContactOutcomeEntity.CODE_ATTENDED_COMPLIED,
          notes = "Credit the full course completion duration",
        ),
      )

      webTestClient.post()
        .uri("/admin/course-completions/${eventEntity.id}/resolution")
        .addAdminUiAuthHeader("theusername")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(resolution)
        .exchange()
        .expectStatus()
        .isNoContent

      CommunityPaybackAndDeliusMockServer.verifyPutAppointmentRequest(
        ExpectedAppointmentUpdate(
          projectCode = PROJECT_CODE,
          appointmentId = existingAppointmentId,
          date = date,
          startTime = LocalTime.of(2, 30),
          endTime = LocalTime.of(15, 0),
        ),
      )
      WireMock.verify(
        1,
        WireMock.putRequestedFor(urlEqualTo("/community-payback-and-delius/projects/$PROJECT_CODE/appointments/$existingAppointmentId"))
          .withRequestBody(matchingJsonPath("$.minutesCredited", equalTo("750")))
          .withRequestBody(matchingJsonPath("$.notes", containing("Credit the full course completion duration")))
          .withRequestBody(matchingJsonPath("$.notes", containing("Course completion appointment 1 of 2"))),
      )
      CommunityPaybackAndDeliusMockServer.verifyPostAppointmentsRequest(
        projectCode = PROJECT_CODE,
        expectedAppointments = listOf(
          ExpectedAppointmentCreate(
            crn = CRN,
            eventNumber = DELIUS_EVENT_NUMBER,
            date = date,
            startTime = LocalTime.of(2, 30),
            endTime = LocalTime.of(15, 0),
          ),
        ),
      )
      WireMock.verify(
        1,
        postRequestedFor(urlEqualTo("/community-payback-and-delius/projects/$PROJECT_CODE/appointments"))
          .withRequestBody(matchingJsonPath("$.appointments.length()", equalTo("1")))
          .withRequestBody(matchingJsonPath("$.appointments[0].reference", equalTo(createdAppointmentId.toString())))
          .withRequestBody(matchingJsonPath("$.appointments[0].minutesCredited", equalTo("750")))
          .withRequestBody(matchingJsonPath("$.appointments[0].notes", containing("Course completion appointment 2 of 2"))),
      )

      val createdAppointment = ctx.getBean<AppointmentEntityRepository>().findAll().single { it.id == createdAppointmentId }
      val resolutionEntity = eteCourseCompletionEventEntityRepository.findByIdOrNull(eventEntity.id)!!.resolution!!
      assertThat(resolutionEntity.resolution).isEqualTo(EteCourseCompletionResolution.CREDIT_TIME)
      assertThat(resolutionEntity.minutesCredited).isEqualTo(1500)
      assertThat(resolutionEntity.deliusAppointmentId).isEqualTo(existingAppointmentId)
      assertThat(resolutionEntity.deliusAppointmentCreated).isFalse()
      assertThat(eteCourseCompletionEventResolutionRepository.existsByDeliusAppointmentId(listOf(existingAppointmentId, createdAppointment.deliusId)))
        .containsExactlyInAnyOrder(existingAppointmentId, createdAppointment.deliusId)
    }

    @Test
    fun `if type is CREDIT_TIME, should update appointment when appointmentIdToUpdate is present`() {
      val appointmentId = 12345L

      CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForUpdateAppointment(
        existingAppointment = NDAppointment.validNoOutcome(ctx).copy(
          id = appointmentId,
          project = NDProjectAndLocation.valid().copy(
            code = PROJECT_CODE,
          ),
          date = LocalDate.now().minusDays(10),
          event = NDEvent.valid().copy(number = EVENT_NUMBER),
          case = NDCaseSummary.valid().copy(crn = SchedulingIT.CRN),
        ),
        username = "theusername",
        project = NDProject.valid(ctx).copy(code = PROJECT_CODE),
      )

      CommunityPaybackAndDeliusMockServer.setupPutAppointmentResponse(
        projectCode = PROJECT_CODE,
        appointmentId = appointmentId,
      )

      val eventEntity = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx).copy(),
      )

      val resolution = CourseCompletionResolutionDto.valid(ctx).copy(
        type = CourseCompletionResolutionTypeDto.CREDIT_TIME,
        crn = CRN,
        creditTimeDetails = CourseCompletionCreditTimeDetailsDto.valid(ctx).copy(
          date = LocalDate.now().minusDays(5),
          appointmentIdToUpdate = appointmentId,
          projectCode = PROJECT_CODE,
          minutesToCredit = 30,
        ),
      )

      webTestClient.post()
        .uri("/admin/course-completions/${eventEntity.id}/resolution")
        .addAdminUiAuthHeader("theusername")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(resolution)
        .exchange()
        .expectStatus()
        .isNoContent

      CommunityPaybackAndDeliusMockServer.verifyPutAppointmentRequest(
        ExpectedAppointmentUpdate(
          projectCode = PROJECT_CODE,
          appointmentId = appointmentId,
          date = LocalDate.now().minusDays(5),
          startTime = eventEntity.completionDateTime.toLocalTimeEuropeLondon().minusMinutes(30),
          endTime = eventEntity.completionDateTime.toLocalTimeEuropeLondon(),
        ),
      )

      val resolutionEntity = eteCourseCompletionEventEntityRepository.findByIdOrNull(eventEntity.id)!!.resolution!!
      assertThat(resolutionEntity.resolution).isEqualTo(EteCourseCompletionResolution.CREDIT_TIME)
      assertThat(eteCourseCompletionEventResolutionRepository.existsByDeliusAppointmentId(listOf(appointmentId)))
        .containsExactly(appointmentId)
    }

    @Test
    fun `should return success but do nothing if an identical resolution has already been applied`() {
      val eventEntity = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx).copy(
          completionDateTime = OffsetDateTime.now().minusDays(1),
        ),
      )

      val resolution = CourseCompletionResolutionDto.valid(ctx).copy(
        type = CourseCompletionResolutionTypeDto.CREDIT_TIME,
        crn = CRN,
        creditTimeDetails = CourseCompletionCreditTimeDetailsDto.valid(ctx).copy(
          deliusEventNumber = DELIUS_EVENT_NUMBER,
          appointmentIdToUpdate = null,
          projectCode = PROJECT_CODE,
          minutesToCredit = 90,
        ),
      )

      val appointmentId = UUID.randomUUID()
      doReturn(appointmentId).whenever(appointmentIdGenerator).generateId(any())
      CommunityPaybackAndDeliusMockServer.setupDeleteAppointmentResponse(appointmentId)

      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(
        crn = CRN,
        case = NDCaseSummary.valid(),
        unpaidWorkDetails = listOf(
          NDUpwDetails.valid().copy(
            eventNumber = DELIUS_EVENT_NUMBER,
            sentenceDate = LocalDate.now().minusDays(10),
          ),
        ),
      )
      CommunityPaybackAndDeliusMockServer.setupPostAppointmentsResponse(projectCode = PROJECT_CODE, appointmentCount = 1)

      webTestClient.post()
        .uri("/admin/course-completions/${eventEntity.id}/resolution")
        .addAdminUiAuthHeader("theusername")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(resolution)
        .exchange()
        .expectStatus()
        .isNoContent

      webTestClient.post()
        .uri("/admin/course-completions/${eventEntity.id}/resolution")
        .addAdminUiAuthHeader("theusername")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(resolution)
        .exchange()
        .expectStatus()
        .isNoContent

      CommunityPaybackAndDeliusMockServer.verifyPostAppointmentsRequestSimple(
        projectCode = PROJECT_CODE,
        totalExpectedCalls = 1,
      )

      assertThat(eteCourseCompletionEventEntityRepository.findByIdOrNull(eventEntity.id)!!.resolution).isNotNull
    }

    @Test
    fun `should error if a differing resolution has already been applied`() {
      val eventEntity = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx).copy(
          completionDateTime = OffsetDateTime.now().minusDays(1),
        ),
      )

      val resolution = CourseCompletionResolutionDto.valid(ctx).copy(
        type = CourseCompletionResolutionTypeDto.CREDIT_TIME,
        crn = CRN,
        creditTimeDetails = CourseCompletionCreditTimeDetailsDto.valid(ctx).copy(
          deliusEventNumber = DELIUS_EVENT_NUMBER,
          appointmentIdToUpdate = null,
          projectCode = PROJECT_CODE,
          minutesToCredit = 90,
        ),
      )

      val appointmentId = UUID.randomUUID()
      doReturn(appointmentId).whenever(appointmentIdGenerator).generateId(any())
      CommunityPaybackAndDeliusMockServer.setupDeleteAppointmentResponse(appointmentId)

      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(
        crn = CRN,
        case = NDCaseSummary.valid(),
        unpaidWorkDetails = listOf(
          NDUpwDetails.valid().copy(
            eventNumber = DELIUS_EVENT_NUMBER,
            sentenceDate = LocalDate.now().minusDays(10),
          ),
        ),
      )
      CommunityPaybackAndDeliusMockServer.setupPostAppointmentsResponse(projectCode = PROJECT_CODE, appointmentCount = 1)

      webTestClient.post()
        .uri("/admin/course-completions/${eventEntity.id}/resolution")
        .addAdminUiAuthHeader("theusername")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(resolution)
        .exchange()
        .expectStatus()
        .isNoContent

      webTestClient.post()
        .uri("/admin/course-completions/${eventEntity.id}/resolution")
        .addAdminUiAuthHeader("theusername")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(
          resolution.copy(
            creditTimeDetails = CourseCompletionCreditTimeDetailsDto.valid(ctx).copy(
              minutesToCredit = resolution.creditTimeDetails!!.minutesToCredit + 1,
            ),
          ),
        )
        .exchange()
        .expectStatus()
        .isBadRequest
        .expectBody()
        .jsonPath("$.userMessage").isEqualTo("Validation failure: A resolution has already been defined for this course completion record")
    }
  }

  @Nested
  @DisplayName("GET /course-completions/{id}")
  inner class GetCourseCompletionEndpoint {

    val id: UUID = UUID.randomUUID()

    @BeforeEach
    fun setUp() {
      eteCourseCompletionEventEntityRepository.deleteAll()
    }

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.get()
        .uri("/admin/course-completions/$id")
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      webTestClient.get()
        .uri("/admin/course-completions/$id")
        .headers(setAuthorisation())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.get()
        .uri("/admin/course-completions/$id")
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return 404 when course completion not found`() {
      webTestClient.get()
        .uri("/admin/course-completions/$id")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isNotFound
    }

    @Test
    fun `should return OK for a course completion`() {
      val entity = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx).copy(
          region = "London",
        ),
      )

      val courseCompletionEvent = webTestClient.get()
        .uri("/admin/course-completions/${entity.id}")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<EteCourseCompletionEventDto>()

      assertThat(courseCompletionEvent.id).isEqualTo(entity.id)
      assertThat(courseCompletionEvent.firstName).isEqualTo(entity.firstName)
    }
  }

  @Nested
  @DisplayName("GET /course-completions/{id}/recommended-selection")
  open inner class GetCourseCompletionRecommendationEndpoint {

    @BeforeEach
    fun setUp() {
      databasePurgeUtils.deleteAllEteData()
    }

    @Test
    fun `should return unauthorized if no token`() {
      val id = UUID.randomUUID()
      webTestClient.get()
        .uri("/admin/course-completions/$id/recommended-selection")
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      val id = UUID.randomUUID()
      webTestClient.get()
        .uri("/admin/course-completions/$id/recommended-selection")
        .headers(setAuthorisation())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return 404 when course completion not found`() {
      val id = UUID.randomUUID()
      webTestClient.get()
        .uri("/admin/course-completions/$id/recommended-selection")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isNotFound
    }

    @Test
    fun `should return recommendation with all fields when available`() {
      val email = "matched@example.com"
      val eventWithCrn = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx).copy(
          email = email,
        ),
      )
      val crn = "X123456"
      eteCourseCompletionEventResolutionRepository.save(
        EteCourseCompletionEventResolutionEntity.valid(ctx).copy(
          eteCourseCompletionEvent = eventWithCrn,
          crn = crn,
        ),
      )

      val office = "Office A"
      val courseName = "Course B"
      val projectCode = "PRJ001"
      val eventWithProject = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx).copy(
          office = office,
          courseName = courseName,
        ),
      )
      eteCourseCompletionEventResolutionRepository.save(
        EteCourseCompletionEventResolutionEntity.valid(ctx).copy(
          eteCourseCompletionEvent = eventWithProject,
          projectCode = projectCode,
        ),
      )

      val targetEvent = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx).copy(
          email = email,
          office = office,
          courseName = courseName,
        ),
      )

      val teamCode = "TEAM1"
      val project = NDProject.valid(ctx).copy(
        code = projectCode,
        team = NDNameCode("team name", teamCode),
      )
      CommunityPaybackAndDeliusMockServer.setupGetProjectResponse(project)

      val recommendation = webTestClient.get()
        .uri("/admin/course-completions/${targetEvent.id}/recommended-selection")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<CourseCompletionRecommendationDto>()

      assertThat(recommendation.crn).isEqualTo(crn)
    }

    @Test
    fun `should return recommendation with nulls when no previous resolutions exist`() {
      val targetEvent = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx),
      )

      val recommendation = webTestClient.get()
        .uri("/admin/course-completions/${targetEvent.id}/recommended-selection")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<CourseCompletionRecommendationDto>()

      assertThat(recommendation.crn).isNull()
    }
  }

  @Nested
  @DisplayName("GET /course-completions/{id}/history-block")
  inner class GetCourseCompletionHistoryBlockEndpoint {

    @BeforeEach
    fun setUp() {
      databasePurgeUtils.deleteAllEteData()
    }

    @Test
    fun `should return unauthorized if no token`() {
      val id = UUID.randomUUID()
      webTestClient.get()
        .uri("/admin/course-completions/$id/history-block")
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      val id = UUID.randomUUID()
      webTestClient.get()
        .uri("/admin/course-completions/$id/history-block")
        .headers(setAuthorisation())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return 404 when course completion not found`() {
      val id = UUID.randomUUID()
      webTestClient.get()
        .uri("/admin/course-completions/$id/history-block")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isNotFound
    }

    @Test
    fun `should return block of 3 completions by default`() {
      val externalReference = "EXT-REF-3"
      val pdu = communityCampusPduEntityRepository.findAll().first()

      val courseCompletion1 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.failed(ctx).copy(
          id = UUID.randomUUID(),
          externalReference = externalReference,
          completionDateTime = OffsetDateTime.parse("2026-06-15T17:00:00Z"),
          attempts = 1,
          pdu = pdu,
        ),
      )
      val courseCompletion2 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.failed(ctx).copy(
          id = UUID.randomUUID(),
          externalReference = externalReference,
          completionDateTime = OffsetDateTime.parse("2026-06-15T17:15:00Z"),
          attempts = 2,
          pdu = pdu,
        ),
      )
      val courseCompletion3 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.failed(ctx).copy(
          id = UUID.randomUUID(),
          externalReference = externalReference,
          completionDateTime = OffsetDateTime.parse("2026-06-15T17:24:00Z"),
          attempts = 3,
          pdu = pdu,
        ),
      )
      val courseCompletion4 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.failed(ctx).copy(
          id = UUID.randomUUID(),
          externalReference = externalReference,
          completionDateTime = OffsetDateTime.parse("2026-06-17T12:00:00Z"),
          attempts = 4,
          pdu = pdu,
        ),
      )
      val courseCompletion5 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.failed(ctx).copy(
          id = UUID.randomUUID(),
          externalReference = externalReference,
          completionDateTime = OffsetDateTime.parse("2026-06-18T12:00:00Z"),
          attempts = 5,
          pdu = pdu,
        ),
      )
      val courseCompletion6 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          id = UUID.randomUUID(),
          externalReference = externalReference,
          completionDateTime = OffsetDateTime.parse("2026-06-19T12:00:00Z"),
          attempts = 6,
          pdu = pdu,
        ),
      )

      val block1 = webTestClient.get()
        .uri("/admin/course-completions/${courseCompletion3.id}/history-block")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<List<EteCourseCompletionEventDto>>()

      assertThat(block1.map { it.id }).containsExactly(courseCompletion1.id, courseCompletion2.id, courseCompletion3.id)

      val block2 = webTestClient.get()
        .uri("/admin/course-completions/${courseCompletion6.id}/history-block")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<List<EteCourseCompletionEventDto>>()

      assertThat(block2.map { it.id }).containsExactly(courseCompletion4.id, courseCompletion5.id, courseCompletion6.id)
    }

    @Test
    fun `should return block of custom size`() {
      val externalReference = "EXT-REF-CUSTOM"
      val pdu = communityCampusPduEntityRepository.findAll().first()

      val courseCompletion1 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.failed(ctx).copy(
          id = UUID.randomUUID(),
          externalReference = externalReference,
          completionDateTime = OffsetDateTime.parse("2026-06-15T17:00:00Z"),
          attempts = 1,
          pdu = pdu,
        ),
      )
      val courseCompletion2 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.failed(ctx).copy(
          id = UUID.randomUUID(),
          externalReference = externalReference,
          completionDateTime = OffsetDateTime.parse("2026-06-15T17:15:00Z"),
          attempts = 2,
          pdu = pdu,
        ),
      )
      val courseCompletion3 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.failed(ctx).copy(
          id = UUID.randomUUID(),
          externalReference = externalReference,
          completionDateTime = OffsetDateTime.parse("2026-06-15T17:24:00Z"),
          attempts = 3,
          pdu = pdu,
        ),
      )
      val courseCompletion4 = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.passed(ctx).copy(
          id = UUID.randomUUID(),
          externalReference = externalReference,
          completionDateTime = OffsetDateTime.parse("2026-06-17T12:00:00Z"),
          attempts = 4,
          pdu = pdu,
        ),
      )

      val block = webTestClient.get()
        .uri("/admin/course-completions/${courseCompletion1.id}/history-block?blockSize=2")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<List<EteCourseCompletionEventDto>>()

      assertThat(block.map { it.id }).containsExactly(courseCompletion1.id, courseCompletion2.id)

      val block2 = webTestClient.get()
        .uri("/admin/course-completions/${courseCompletion4.id}/history-block?blockSize=2")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<List<EteCourseCompletionEventDto>>()

      assertThat(block2.map { it.id }).containsExactly(courseCompletion3.id, courseCompletion4.id)
    }

    @Test
    fun `should return 400 when block size is less than 1`() {
      val pdu = communityCampusPduEntityRepository.findAll().first()
      val event = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.failed(ctx).copy(id = UUID.randomUUID(), pdu = pdu),
      )

      webTestClient.get()
        .uri("/admin/course-completions/${event.id}/history-block?blockSize=0")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isBadRequest
    }
  }

  @Nested
  @DisplayName("GET /course-completions/{id}/draft-resolution")
  inner class GetCourseCompletionDraftResolutionEndpoint {

    @BeforeEach
    fun setUp() {
      databasePurgeUtils.deleteAllEteData()
    }

    @Test
    fun `should return unauthorized if no token`() {
      val id = UUID.randomUUID()
      webTestClient.get()
        .uri("/admin/course-completions/$id/draft-resolution")
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      val id = UUID.randomUUID()
      webTestClient.get()
        .uri("/admin/course-completions/$id/draft-resolution")
        .headers(setAuthorisation())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return 404 when course completion not found`() {
      val id = UUID.randomUUID()
      webTestClient.get()
        .uri("/admin/course-completions/$id/draft-resolution")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isNotFound
    }

    @Test
    fun `should return draft resolution with all fields when available`() {
      val crn = "X123456"

      val targetEvent = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx),
      )

      eteCourseCompletionDraftResolutionRepository.save(
        EteCourseCompletionDraftResolutionEntity.valid().copy(eteCourseCompletionEvent = targetEvent, crn = crn),
      )

      val result = webTestClient.get()
        .uri("/admin/course-completions/${targetEvent.id}/draft-resolution")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<CourseCompletionDraftResolutionDto>()

      assertThat(result.crn).isEqualTo(crn)
    }

    @Test
    fun `should return 404 Not Found when no draft resolution is found`() {
      val targetEvent = eteCourseCompletionEventEntityRepository.save(
        EteCourseCompletionEventEntity.valid(ctx),
      )

      webTestClient.get()
        .uri("/admin/course-completions/${targetEvent.id}/draft-resolution")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isNotFound
    }
  }
}
