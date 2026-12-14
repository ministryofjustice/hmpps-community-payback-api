package uk.gov.justice.digital.hmpps.communitypaybackapi.integration

import com.github.tomakehurst.wiremock.client.WireMock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doAnswer
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.data.repository.findByIdOrNull
import org.springframework.http.MediaType
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAdjustment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCaseSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDNameCode
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpwDetails
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.PageResponse
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AdjustmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAdjustmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAdjustmentTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentTaskEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentTaskEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentTaskStatus
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.persist
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.util.DomainEventAsserter
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.util.bodyAsObject
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.wiremock.CommunityPaybackAndDeliusMockServer
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AdjustmentIdGenerator
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AdjustmentIdGenerator.ManualAdjustmentProperties
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AdjustmentService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.DefaultAdjustmentIdGenerator
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toDto
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

class AdminAdjustmentIT : IntegrationTestBase() {

  @Autowired
  lateinit var appointmentTaskEntityRepository: AppointmentTaskEntityRepository

  @Autowired
  lateinit var domainEventAsserter: DomainEventAsserter

  @MockitoSpyBean
  lateinit var adjustmentService: AdjustmentService

  @MockitoSpyBean
  lateinit var adjustmentIdGenerator: AdjustmentIdGenerator

  @Autowired
  lateinit var adjustmentEntityRepository: AdjustmentEntityRepository

  @Autowired
  lateinit var adjustmentEventEntityRepository: AdjustmentEventEntityRepository

  companion object {
    const val CRN = "X123456"
    const val DELIUS_EVENT_NUMBER = 92
  }

  @Nested
  @DisplayName("GET /admin/offenders/{crn}/unpaid-work-details/{deliusEventNumber}/adjustments")
  inner class GetAdjustments {

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.get()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments")
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      webTestClient.get()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments")
        .headers(setAuthorisation())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.get()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments")
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should exclude travel time before pagination`() {
      val adjustments = listOf(
        NDAdjustment.valid().copy(date = LocalDate.of(2026, 8, 8), reason = NDNameCode("Travel Time", "TTX")),
        NDAdjustment.valid().copy(date = LocalDate.of(2026, 7, 7), reason = NDNameCode("Other", "OTH")),
        NDAdjustment.valid().copy(date = LocalDate.of(2026, 6, 6), reason = NDNameCode("Other", "OTH")),
      )
      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(CRN, DELIUS_EVENT_NUMBER, adjustments)

      val result = webTestClient.get()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments?type=OTHER&size=1&page=1")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus().isOk
        .bodyAsObject<PageResponse<AdjustmentDto>>()

      assertThat(result.page.totalElements).isEqualTo(2)
      assertThat(result.page.totalPages).isEqualTo(2)
      assertThat(result.content.map { it.id }).containsExactly(adjustments[2].reference)
    }

    @Test
    fun `should return travel time only`() {
      val travelTime = NDAdjustment.valid().copy(reason = NDNameCode("Travel Time", "TTX"))
      val other = NDAdjustment.valid().copy(reason = NDNameCode("Other", "OTH"))
      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(CRN, DELIUS_EVENT_NUMBER, listOf(travelTime, other))

      val result = webTestClient.get()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments?type=TRAVEL_TIME")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus().isOk
        .bodyAsObject<PageResponse<AdjustmentDto>>()

      assertThat(result.page.totalElements).isEqualTo(1)
      assertThat(result.content.map { it.id }).containsExactly(travelTime.reference)
    }

    @Test
    fun `should reject invalid adjustment filter type`() {
      webTestClient.get()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments?type=Invalid")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus().isBadRequest
    }

    @Test
    fun `should return OK with list of adjustments`() {
      val adjustments = listOf(
        NDAdjustment.valid().copy(date = LocalDate.of(2026, 8, 8)),
        NDAdjustment.valid().copy(date = LocalDate.of(2026, 7, 7)),
        NDAdjustment.valid().copy(date = LocalDate.of(2026, 6, 6)),
      )

      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(
        CRN,
        DELIUS_EVENT_NUMBER,
        adjustments,
      )

      val result = webTestClient.get()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PageResponse<AdjustmentDto>>()

      assertThat(result.page.number).isEqualTo(0)
      assertThat(result.page.size).isEqualTo(10)
      assertThat(result.page.totalPages).isEqualTo(1)
      assertThat(result.page.totalElements).isEqualTo(3)
      assertThat(result.content[0].id).isEqualTo(adjustments[0].reference)
      assertThat(result.content[1].id).isEqualTo(adjustments[1].reference)
      assertThat(result.content[2].id).isEqualTo(adjustments[2].reference)
    }

    @Test
    fun `should perform pagination and sorting`() {
      val adjustments = listOf(
        NDAdjustment.valid().copy(date = LocalDate.of(2026, 8, 8)),
        NDAdjustment.valid().copy(date = LocalDate.of(2026, 7, 7)),
        NDAdjustment.valid().copy(date = LocalDate.of(2026, 6, 6)),
        NDAdjustment.valid().copy(date = LocalDate.of(2026, 5, 5)),
        NDAdjustment.valid().copy(date = LocalDate.of(2026, 4, 4)),
        NDAdjustment.valid().copy(date = LocalDate.of(2026, 3, 3)),
        NDAdjustment.valid().copy(date = LocalDate.of(2026, 2, 2)),
        NDAdjustment.valid().copy(date = LocalDate.of(2026, 1, 1)),
      )

      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(
        CRN,
        DELIUS_EVENT_NUMBER,
        adjustments,
      )

      val result = webTestClient.get()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments?page=1&size=3&sort=date,asc")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PageResponse<AdjustmentDto>>()

      assertThat(result.page.number).isEqualTo(1)
      assertThat(result.page.size).isEqualTo(3)
      assertThat(result.page.totalPages).isEqualTo(3)
      assertThat(result.page.totalElements).isEqualTo(8)
      assertThat(result.content[0].id).isEqualTo(adjustments[4].reference)
      assertThat(result.content[1].id).isEqualTo(adjustments[3].reference)
      assertThat(result.content[2].id).isEqualTo(adjustments[2].reference)
    }
  }

  @Nested
  @DisplayName("POST /admin/offenders/{crn}/unpaid-work-details/{deliusEventNumber}/adjustments")
  inner class PostAdjustment {

    @Test
    fun `rejects creation without an idempotency key`() {
      webTestClient.post()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments")
        .addAdminUiAuthHeader("theusername")
        .bodyValue(CreateAdjustmentDto.valid(ctx))
        .exchange()
        .expectStatus().isBadRequest
      CommunityPaybackAndDeliusMockServer.verifyPostAdjustment("theusername", count = 0)
    }

    @Test
    fun `different keys create identical adjustments and a committed retry leaves both intact`() {
      val request = manualRequest()
      val firstKey = UUID.randomUUID().toString()
      val secondKey = UUID.randomUUID().toString()
      val firstReference = reference(request, firstKey)
      val secondReference = reference(request, secondKey)
      setupGetUpwDetailsResponse()
      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentResponse(adjustment = NDAdjustment.valid())
      CommunityPaybackAndDeliusMockServer.setupPostAdjustmentResponse("theusername", adjustmentId = 25L)

      callCreateAdjustment(request, 201, firstKey)
      CommunityPaybackAndDeliusMockServer.setupPostAdjustmentResponse("theusername", adjustmentId = 26L)
      callCreateAdjustment(request, 201, secondKey)
      // Bypass the HTTP result cache to verify replay after cache expiry or loss.
      val replay = adjustmentService.createManualAdjustment(UnpaidWorkDetailsIdDto(CRN, DELIUS_EVENT_NUMBER), request, "theusername", firstKey)

      assertThat(replay.value?.id).isEqualTo(firstReference)
      assertThat(adjustmentEntityRepository.findByIdOrNull(firstReference)?.deliusId).isEqualTo(25L)
      assertThat(adjustmentEntityRepository.findByIdOrNull(secondReference)?.deliusId).isEqualTo(26L)
      CommunityPaybackAndDeliusMockServer.verifyPostAdjustment("theusername", count = 2)
      CommunityPaybackAndDeliusMockServer.verifyDeleteAdjustment(firstReference, count = 1)
      CommunityPaybackAndDeliusMockServer.verifyDeleteAdjustment(secondReference, count = 1)
      domainEventAsserter.assertEventCount("community-payback.adjustment.created", 2)
    }

    @Test
    fun `retry without an original Delius response cleans up with the same reference`() {
      val request = manualRequest()
      val key = UUID.randomUUID().toString()
      val reference = reference(request, key)
      setupGetUpwDetailsResponse()
      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentResponse(reference, NDAdjustment.valid())
      WireMock.stubFor(
        WireMock.post("/community-payback-and-delius/adjustments?username=theusername")
          .willReturn(WireMock.aResponse().withStatus(500)),
      )

      callCreateAdjustment(request, 500, key)

      assertThat(adjustmentEntityRepository.findByIdOrNull(reference)).isNull()
      // No creation event was raised, so recovery happens when the request is retried.
      CommunityPaybackAndDeliusMockServer.verifyDeleteAdjustment(reference, count = 1)
      CommunityPaybackAndDeliusMockServer.setupPostAdjustmentResponse("theusername", adjustmentId = 25L)

      callCreateAdjustment(request, 201, key)

      CommunityPaybackAndDeliusMockServer.verifyDeleteAdjustment(reference, count = 2)
      assertThat(adjustmentEntityRepository.findByIdOrNull(reference)?.deliusId).isEqualTo(25L)
      domainEventAsserter.assertEventCount("community-payback.adjustment.created", 1)
    }

    private fun manualRequest(): CreateAdjustmentDto {
      val appointment = AppointmentEntity.valid().copy(crn = CRN, deliusEventNumber = DELIUS_EVENT_NUMBER).persist(ctx)
      return CreateAdjustmentDto.valid(ctx).copy(taskId = null, appointmentId = appointment.id, type = CreateAdjustmentTypeDto.Negative, minutes = 30)
    }

    private fun reference(request: CreateAdjustmentDto, key: String) = DefaultAdjustmentIdGenerator().generateId(
      ManualAdjustmentProperties(UnpaidWorkDetailsIdDto(CRN, DELIUS_EVENT_NUMBER), request, key),
    )

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.post()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments")
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(CreateAdjustmentDto.valid(ctx))
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      webTestClient.post()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments")
        .headers(setAuthorisation())
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(CreateAdjustmentDto.valid(ctx))
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.post()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments")
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(CreateAdjustmentDto.valid(ctx))
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `Should create an adjustment upstream, raise a domain event and close related task`() {
      val appointment = AppointmentEntity.valid().copy(crn = CRN, deliusEventNumber = DELIUS_EVENT_NUMBER).persist(ctx)
      val task = AppointmentTaskEntity.valid().copy(appointment = appointment).persist(ctx)
      doReturn(task.id).whenever(adjustmentIdGenerator).generateId(any<ManualAdjustmentProperties>())

      setupGetUpwDetailsResponse()
      CommunityPaybackAndDeliusMockServer.setupPostAdjustmentResponse(username = "theusername", adjustmentId = 25L)
      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentResponse(task.id, NDAdjustment.valid())

      val request = CreateAdjustmentDto.valid(ctx).copy(
        taskId = task.id,
        appointmentId = appointment.id,
        type = CreateAdjustmentTypeDto.Negative,
        minutes = 30,
      )
      callCreateAdjustment(request = request, expectedStatus = 201)

      CommunityPaybackAndDeliusMockServer.verifyPostAdjustment(username = "theusername")

      val adjustment = requireNotNull(adjustmentEntityRepository.findByIdOrNull(task.id))
      assertThat(adjustment.deliusId).isEqualTo(25L)
      assertThat(adjustment.crn).isEqualTo(CRN)
      assertThat(adjustment.deliusEventNumber).isEqualTo(DELIUS_EVENT_NUMBER)
      assertThat(adjustment.type).isEqualTo(AdjustmentType.NEGATIVE)
      assertThat(adjustment.minutes).isEqualTo(30)
      assertThat(adjustment.date).isEqualTo(request.adjustmentDate)
      assertThat(adjustment.reason.id).isEqualTo(request.adjustmentReasonId)
      assertThat(adjustment.appointment?.id).isEqualTo(appointment.id)
      assertThat(adjustment.createdAt).isBeforeOrEqualTo(adjustment.updatedAt)
      assertThat(adjustmentEventEntityRepository.findByIdOrNull(task.id)!!.adjustment?.id).isEqualTo(adjustment.id)

      domainEventAsserter.assertEventCount("community-payback.adjustment.created", 1)
      assertThat(appointmentTaskEntityRepository.findByIdOrNull(task.id)!!.taskStatus).isEqualTo(AppointmentTaskStatus.COMPLETE)
    }

    @Test
    fun `Rollback on unexpected request failure, ensuring previously created adjustments aren't rolled back too`() {
      val appointment = AppointmentEntity.valid().copy(crn = CRN, deliusEventNumber = DELIUS_EVENT_NUMBER).persist(ctx)
      val task = AppointmentTaskEntity.valid().copy(appointment = appointment).persist(ctx)
      val failedReference = UUID.randomUUID()
      doReturn(task.id, failedReference).whenever(adjustmentIdGenerator).generateId(any<ManualAdjustmentProperties>())

      setupGetUpwDetailsResponse()
      CommunityPaybackAndDeliusMockServer.setupPostAdjustmentResponse(username = "theusername", adjustmentId = 25L)
      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentResponse(task.id, NDAdjustment.valid())

      // successful request
      callCreateAdjustment(
        request = CreateAdjustmentDto.valid(ctx).copy(taskId = task.id, appointmentId = appointment.id),
        expectedStatus = 201,
      )
      CommunityPaybackAndDeliusMockServer.verifyPostAdjustment(username = "theusername", count = 1)
      // preemptive attempt to delete orphaned adjustment with the same reference
      CommunityPaybackAndDeliusMockServer.verifyDeleteAdjustment(reference = task.id, count = 1)

      // setup request that fails after adjustment is created
      CommunityPaybackAndDeliusMockServer.setupPostAdjustmentResponse(username = "theusername", adjustmentId = 26L)
      doAnswer { invocation ->
        invocation.callRealMethod()
        error("Test-managed exception used to test rollback behaviour")
      }.`when`(adjustmentService).createManualAdjustment(any(), any(), any(), any())

      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentResponse(failedReference, NDAdjustment.valid())

      callCreateAdjustment(
        request = CreateAdjustmentDto.valid(ctx).copy(taskId = task.id, appointmentId = appointment.id),
        expectedStatus = 500,
      )

      // ensure both creations worked, but only one was deleted
      CommunityPaybackAndDeliusMockServer.verifyPostAdjustment(username = "theusername", count = 2)
      // one delete for an orphaned adjustment and one for the actual rollback
      CommunityPaybackAndDeliusMockServer.verifyDeleteAdjustment(reference = failedReference, count = 2)
      CommunityPaybackAndDeliusMockServer.verifyDeleteAdjustment(reference = task.id, count = 1)

      assertThat(adjustmentEntityRepository.findByIdOrNull(task.id)?.deliusId).isEqualTo(25L)
      assertThat(adjustmentEntityRepository.findByIdOrNull(failedReference)).isNull()

      // only 1 domain event is published because the second transaction is rolled back
      domainEventAsserter.assertEventCount("community-payback.adjustment.created", 1)
    }

    private fun setupGetUpwDetailsResponse() {
      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(
        crn = CRN,
        case = NDCaseSummary.valid(),
        unpaidWorkDetails = listOf(
          NDUpwDetails.valid().copy(
            eventNumber = DELIUS_EVENT_NUMBER,
            requiredMinutes = 1000,
            completedMinutes = 0,
            adjustments = 0,
          ),
        ),
        username = "theusername",
      )
    }

    private fun callCreateAdjustment(
      request: CreateAdjustmentDto,
      expectedStatus: Int = 200,
      idempotencyKey: String = UUID.randomUUID().toString(),
    ) {
      webTestClient.post()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments")
        .addAdminUiAuthHeader("theusername")
        .contentType(MediaType.APPLICATION_JSON)
        .header("Idempotency-Key", idempotencyKey)
        .bodyValue(request)
        .exchange()
        .expectStatus().isEqualTo(expectedStatus)
    }
  }

  @Nested
  @DisplayName("GET /admin/adjustments/{communityPaybackId}")
  inner class GetAdjustment {
    val adjustmentId: UUID = UUID.randomUUID()

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.get()
        .uri("/admin/adjustments/$adjustmentId")
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      webTestClient.get()
        .uri("/admin/adjustments/$adjustmentId")
        .headers(setAuthorisation())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.get()
        .uri("/admin/adjustments/$adjustmentId")
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return adjustment details`() {
      val adjustment = NDAdjustment.valid().copy(reference = adjustmentId)
      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentResponse(adjustmentId, adjustment)

      val result = webTestClient.get()
        .uri("/admin/adjustments/$adjustmentId")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus().isOk
        .bodyAsObject<AdjustmentDto>()

      assertThat(result).isEqualTo(adjustment.toDto())
    }

    @Test
    fun `should return not found when adjustment does not exist`() {
      CommunityPaybackAndDeliusMockServer.setupGetAdjustment404Response(adjustmentId)

      webTestClient.get()
        .uri("/admin/adjustments/$adjustmentId")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus().isNotFound
    }

    @Test
    fun `should return bad request for invalid adjustment ID`() {
      webTestClient.get()
        .uri("/admin/adjustments/invalid")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus().isBadRequest
    }
  }

  @Nested
  @DisplayName("PUT /admin/offenders/{crn}/unpaid-work-details/{deliusEventNumber}/adjustments/{deliusAdjustmentId}")
  inner class ImportAdjustment {
    @Test
    fun `links the requested Delius adjustment once across repeated imports`() {
      val adjustment = NDAdjustment.valid().copy(id = 12345L, reference = null, reason = NDNameCode("Travel Time", "TTX"))
      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(
        CRN,
        DELIUS_EVENT_NUMBER,
        listOf(NDAdjustment.valid(), adjustment),
      )
      CommunityPaybackAndDeliusMockServer.setupSetAdjustmentReferenceResponse(adjustment.id)

      val result = importAdjustment(adjustment.id).expectStatus().isOk.bodyAsObject<AdjustmentDto>()
      val uuid = requireNotNull(result.id)
      assertThat(result).isEqualTo(adjustment.copy(reference = uuid).toDto().copy(lastUpdatedBy = null))

      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(CRN, DELIUS_EVENT_NUMBER, emptyList())
      assertThat(importAdjustment(adjustment.id).expectStatus().isOk.bodyAsObject<AdjustmentDto>()).isEqualTo(result)

      CommunityPaybackAndDeliusMockServer.verifySetAdjustmentReference(adjustment.id, uuid)
      CommunityPaybackAndDeliusMockServer.verifySetAdjustmentReferenceCount(adjustment.id, count = 1)

      val saved = requireNotNull(adjustmentEntityRepository.findByIdOrNull(uuid))
      assertThat(saved.deliusId).isEqualTo(adjustment.id)
      assertThat(saved.crn).isEqualTo(CRN)
      assertThat(saved.deliusEventNumber).isEqualTo(DELIUS_EVENT_NUMBER)
      assertThat(saved.reason.deliusCode).isEqualTo(adjustment.reason.code)
      assertThat(adjustmentEntityRepository.count()).isEqualTo(1)
    }

    @Test
    fun `rolls back the local adjustment when linking fails`() {
      val adjustment = NDAdjustment.valid().copy(id = 12350L, reference = null, reason = NDNameCode("Travel Time", "TTX"))
      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(CRN, DELIUS_EVENT_NUMBER, listOf(adjustment))
      CommunityPaybackAndDeliusMockServer.setupSetAdjustmentReferenceResponse(adjustment.id, status = 500)

      importAdjustment(adjustment.id).expectStatus().is5xxServerError

      assertThat(adjustmentEntityRepository.count()).isZero()
    }

    private fun importAdjustment(deliusAdjustmentId: Long) = webTestClient.put()
      .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments/$deliusAdjustmentId")
      .addAdminUiAuthHeader()
      .exchange()

    @Test
    fun `backfills and links the local adjustment for a legacy CREATE event`() {
      val adjustment = NDAdjustment.valid().copy(id = 12348L, reference = null, reason = NDNameCode("Travel Time", "TTX"))
      val appointment = AppointmentEntity.valid().copy(crn = CRN, deliusEventNumber = DELIUS_EVENT_NUMBER).persist(ctx)
      val createEvent = adjustmentEventEntityRepository.save(
        AdjustmentEventEntity.valid(ctx).copy(
          eventType = AdjustmentEventType.CREATE,
          deliusAdjustmentId = adjustment.id,
          appointment = appointment,
        ),
      )
      assertThat(adjustmentEntityRepository.count()).isZero()

      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(CRN, DELIUS_EVENT_NUMBER, listOf(adjustment))
      CommunityPaybackAndDeliusMockServer.setupSetAdjustmentReferenceResponse(adjustment.id)

      val result = webTestClient.put()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments/${adjustment.id}")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus().isOk
        .bodyAsObject<AdjustmentDto>()

      assertThat(result).isEqualTo(adjustment.copy(reference = createEvent.id).toDto().copy(lastUpdatedBy = null))
      val saved = requireNotNull(adjustmentEntityRepository.findByIdOrNull(createEvent.id))
      assertThat(saved.appointment?.id).isEqualTo(appointment.id)
      assertThat(adjustmentEventEntityRepository.findAll()).containsExactly(createEvent)
      CommunityPaybackAndDeliusMockServer.verifySetAdjustmentReference(adjustment.id, createEvent.id)
    }

    @Test
    fun `returns the same UUID when two requests import the same Delius adjustment concurrently`() {
      val adjustment = NDAdjustment.valid().copy(id = 12347L, reference = null, reason = NDNameCode("Travel Time", "TTX"))
      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(CRN, DELIUS_EVENT_NUMBER, listOf(adjustment), delayMs = 250)
      CommunityPaybackAndDeliusMockServer.setupSetAdjustmentReferenceResponse(adjustment.id)

      val imports = List(2) {
        CompletableFuture.supplyAsync {
          webTestClient.put()
            .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments/${adjustment.id}")
            .addAdminUiAuthHeader()
            .exchange()
            .expectStatus().isOk
            .bodyAsObject<AdjustmentDto>()
        }
      }

      val (first, second) = imports.map { it.get(15, TimeUnit.SECONDS) }
      assertThat(first.id).isNotNull()
      assertThat(second).isEqualTo(first)
      CommunityPaybackAndDeliusMockServer.verifySetAdjustmentReferenceCount(adjustment.id, count = 1)
      assertThat(adjustmentEntityRepository.count()).isEqualTo(1)
      assertThat(adjustmentEventEntityRepository.count()).isZero()
    }
  }

  @Nested
  @DisplayName("DELETE /admin/adjustments/{communityPaybackId}")
  inner class DeleteAdjustment {

    val adjustmentId: UUID = UUID.randomUUID()

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.delete()
        .uri("/admin/adjustments/$adjustmentId")
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      webTestClient.delete()
        .uri("/admin/adjustments/$adjustmentId")
        .headers(setAuthorisation())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.delete()
        .uri("/admin/adjustments/$adjustmentId")
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `Should delete the adjustment upstream and raise a domain event`() {
      adjustmentEventEntityRepository.save(
        AdjustmentEventEntity.valid(ctx).copy(id = adjustmentId, eventType = AdjustmentEventType.CREATE),
      )

      CommunityPaybackAndDeliusMockServer.setupDeleteAdjustmentResponse(reference = adjustmentId)

      webTestClient.delete()
        .uri("/admin/adjustments/$adjustmentId")
        .addAdminUiAuthHeader("theusername")
        .exchange()
        .expectStatus()
        .isNoContent

      CommunityPaybackAndDeliusMockServer.verifyDeleteAdjustment(reference = adjustmentId, count = 1)

      domainEventAsserter.assertEventCount("community-payback.adjustment.deleted", 1)
    }

    @Test
    fun `deletes an imported adjustment and records the deletion without a CREATE event`() {
      val adjustment = NDAdjustment.valid().copy(id = 12353L, reference = adjustmentId, reason = NDNameCode("Travel Time", "TTX"))
      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(CRN, DELIUS_EVENT_NUMBER, listOf(adjustment))
      CommunityPaybackAndDeliusMockServer.setupDeleteAdjustmentResponse(reference = adjustmentId)

      webTestClient.put()
        .uri("/admin/offenders/$CRN/unpaid-work-details/$DELIUS_EVENT_NUMBER/adjustments/${adjustment.id}")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus().isOk

      webTestClient.delete()
        .uri("/admin/adjustments/$adjustmentId")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus().isNoContent

      CommunityPaybackAndDeliusMockServer.verifyDeleteAdjustment(reference = adjustmentId, count = 1)
      domainEventAsserter.assertEventCount("community-payback.adjustment.deleted", 1)

      val deletion = adjustmentEventEntityRepository.findAll().single()
      assertThat(deletion.eventType).isEqualTo(AdjustmentEventType.DELETE)
      assertThat(deletion.adjustment?.id).isEqualTo(adjustmentId)
      assertThat(deletion.referencedEvent).isNull()
    }

    @Test
    fun `Should return a 404 Not Found response when adjustment not found`() {
      CommunityPaybackAndDeliusMockServer.setupDeleteAdjustmentResponse(reference = adjustmentId)

      webTestClient.delete()
        .uri("/admin/adjustments/$adjustmentId")
        .addAdminUiAuthHeader("theusername")
        .exchange()
        .expectStatus()
        .isNotFound

      CommunityPaybackAndDeliusMockServer.verifyDeleteAdjustment(reference = adjustmentId, count = 0)

      domainEventAsserter.assertEventCount("community-payback.adjustment.deleted", 0)
    }
  }
}
