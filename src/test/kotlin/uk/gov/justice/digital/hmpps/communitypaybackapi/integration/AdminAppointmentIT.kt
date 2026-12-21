package uk.gov.justice.digital.hmpps.communitypaybackapi.integration

import com.github.tomakehurst.wiremock.client.WireMock
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointmentPickUp
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointmentSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCaseSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDContactOutcome
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDEnforcementAction
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProject
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProjectAndLocation
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProjectType
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpwDetails
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.PageResponse
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.ApiResponseIssue
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.ErrorResponse
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentSummaryDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AttendanceDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentOutcomeResultType
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentsOutcomesResultDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEventEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEventTriggerType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentTaskEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity.Companion.CODE_ATTENDED_COMPLIED
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ProjectTypeEntity.Companion.GROUP_PLACEMENT_NATIONAL_PROJECT_CODE
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.validNoOutcome
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.SchedulingIT.Companion.CRN
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.SchedulingIT.Companion.EVENT_NUMBER
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.util.DomainEventAsserter
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.util.bodyAsObject
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.wiremock.CommunityPaybackAndDeliusMockServer
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentIdGenerator
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

class AdminAppointmentIT : IntegrationTestBase() {

  @Autowired
  lateinit var appointmentOutcomeEntityRepository: AppointmentEventEntityRepository

  @Autowired
  lateinit var appointmentTaskEntityRepository: AppointmentTaskEntityRepository

  @Autowired
  lateinit var appointmentEventEntityRepository: AppointmentEventEntityRepository

  @Autowired
  lateinit var appointmentEntityRepository: AppointmentEntityRepository

  @Autowired
  lateinit var domainEventAsserter: DomainEventAsserter

  @MockitoSpyBean
  lateinit var appointmentIdGenerator: AppointmentIdGenerator

  @Nested
  @DisplayName("GET /admin/projects/{projectCode}/appointments/{appointmentId}")
  inner class GetAppointment {

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.get()
        .uri("/admin/projects/PC01/appointments/101")
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      webTestClient.get()
        .uri("/admin/projects/PC01/appointments/101")
        .headers(setAuthorisation())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.get()
        .uri("/admin/projects/PC01/appointments/101")
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `Should return 404 if an appointment can't be found`() {
      CommunityPaybackAndDeliusMockServer.setupGetAppointment404Response(
        projectCode = "PC01",
        appointmentId = 101L,
        username = "theusername",
      )

      val response = webTestClient.get()
        .uri("/admin/projects/PC01/appointments/101")
        .addAdminUiAuthHeader("theusername")
        .exchange()
        .expectStatus()
        .isNotFound()
        .bodyAsObject<ErrorResponse>()

      assertThat(response.userMessage).isEqualTo("No resource found failure: Appointment not found for ID 'Project PC01, NDelius ID 101'")
    }

    @Test
    fun `Should return existing appointment with offender info`() {
      val id = 101L
      val projectName = "Community Garden Maintenance"
      val crn = "X434334"

      CommunityPaybackAndDeliusMockServer.setupGetAppointmentResponse(
        appointment = NDAppointment.valid(ctx).copy(
          id = id,
          project = NDProjectAndLocation.valid().copy(name = projectName, code = "PC01"),
          case = NDCaseSummary.valid().copy(crn = crn),
          outcome = NDContactOutcome.valid(ctx),
          enforcementAction = NDEnforcementAction.valid(ctx),
        ),
        username = "theusername",
      )

      val response = webTestClient.get()
        .uri("/admin/projects/PC01/appointments/101")
        .addAdminUiAuthHeader("theusername")
        .exchange()
        .expectStatus()
        .isOk()
        .bodyAsObject<AppointmentDto>()

      assertThat(response.id).isEqualTo(id)
      assertThat(response.projectName).isEqualTo(projectName)
    }
  }

  @Nested
  @DisplayName("PUT /admin/projects/{projectCode}/appointments/{deliusAppointmentId}")
  inner class PutAppointmentEndpoint {

    @BeforeEach
    fun setUp() {
      appointmentOutcomeEntityRepository.deleteAll()
    }

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.put()
        .uri("/admin/projects/proj123/appointments/1234")
        .bodyValue(UpdateAppointmentDto.valid())
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      webTestClient.put()
        .uri("/admin/projects/proj123/appointments/1234")
        .bodyValue(UpdateAppointmentDto.valid())
        .headers(setAuthorisation())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.put()
        .uri("/admin/projects/proj123/appointments/1234")
        .bodyValue(UpdateAppointmentDto.valid())
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `Should return 404 if an appointment can't be found`() {
      CommunityPaybackAndDeliusMockServer.setupGetAppointment404Response(
        projectCode = "proj123",
        appointmentId = 1234L,
        username = "theusername",
      )

      val response = webTestClient.put()
        .uri("/admin/projects/proj123/appointments/1234")
        .addAdminUiAuthHeader("theusername")
        .bodyValue(
          UpdateAppointmentDto.valid(ctx).copy(
            deliusId = 1234L,
            attendanceData = AttendanceDataDto.valid(),
          ),
        )
        .exchange()
        .expectStatus()
        .isNotFound()
        .bodyAsObject<ErrorResponse>()

      assertThat(response.userMessage).isEqualTo("No resource found failure: Appointment not found for ID 'Project proj123, NDelius ID 1234'")
    }

    @Test
    fun `Should update upstream, raise domain event, create travel time task`() {
      appointmentTaskEntityRepository.deleteAll()
      appointmentEventEntityRepository.deleteAll()

      CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForUpdateAppointment(
        existingAppointment = NDAppointment.validNoOutcome(ctx).copy(
          id = 1234L,
          project = NDProjectAndLocation.valid().copy(code = "proj123"),
          date = LocalDate.now(),
          event = NDEvent.valid().copy(number = EVENT_NUMBER),
          case = NDCaseSummary.valid().copy(crn = CRN),
        ),
        username = "theusername",
        project = NDProject.valid(ctx).copy(code = "proj123", type = NDProjectType.valid().copy(code = GROUP_PLACEMENT_NATIONAL_PROJECT_CODE)),
      )

      CommunityPaybackAndDeliusMockServer.setupPutAppointmentResponse(
        projectCode = "proj123",
        appointmentId = 1234L,
      )

      webTestClient.put()
        .uri("/admin/projects/proj123/appointments/1234")
        .addAdminUiAuthHeader("theusername")
        .bodyValue(
          UpdateAppointmentDto.valid(ctx).copy(
            deliusId = 1234L,
            attendanceData = AttendanceDataDto.valid(),
            contactOutcomeCode = CODE_ATTENDED_COMPLIED,
            startTime = LocalTime.of(0, 0),
            endTime = LocalTime.of(1, 0),
          ),
        )
        .exchange()
        .expectStatus()
        .isOk()

      CommunityPaybackAndDeliusMockServer.verifyPutAppointmentRequest(
        projectCode = "proj123",
        appointmentId = 1234L,
      )

      domainEventAsserter.assertEventCount("community-payback.appointment.updated", 1)

      assertThat(appointmentTaskEntityRepository.findAll()).hasSize(1)
    }
  }

  @Nested
  @DisplayName("POST /admin/appointments")
  inner class PostAppointment {

    @BeforeEach
    fun setUp() {
      appointmentEventEntityRepository.deleteAll()
      appointmentEntityRepository.deleteAll()
    }

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.post()
        .uri("/admin/appointments")
        .bodyValue(CreateAppointmentDto.valid())
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      webTestClient.post()
        .uri("/admin/appointments")
        .bodyValue(CreateAppointmentDto.valid())
        .headers(setAuthorisation())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.post()
        .uri("/admin/appointments")
        .bodyValue(CreateAppointmentDto.valid())
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `Should return 400 Bad Request if project with given code can't be found`() {
      CommunityPaybackAndDeliusMockServer.setupGetProject404Response("PC01")

      val response = webTestClient.post()
        .uri("/admin/appointments")
        .addAdminUiAuthHeader("theusername")
        .bodyValue(CreateAppointmentDto.valid().copy(projectCode = "PC01"))
        .exchange()
        .expectStatus()
        .isBadRequest()
        .bodyAsObject<ErrorResponse>()

      assertThat(response.errors).contains(ApiResponseIssue("$.projectCode", "UNKNOWN_PROJECT_CODE", mapOf("code" to "PC01")))
    }

    @Test
    fun `Should create new appointment with link to created appointment in Location header`() {
      val appointment = CreateAppointmentDto.valid().copy(
        contactOutcomeCode = null,
        date = LocalDate.now().plusDays(7),
        pickUpLocationCode = null,
        pickUpTime = null,
      )
      val project = NDProject.valid(ctx).copy(code = appointment.projectCode)

      val appointmentId = UUID.randomUUID()
      doReturn(appointmentId).whenever(appointmentIdGenerator).generateId(any())
      CommunityPaybackAndDeliusMockServer.setupDeleteAppointmentResponse(appointmentId)

      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(
        appointment.crn,
        NDCaseSummary.valid().copy(crn = appointment.crn),
        listOf(NDUpwDetails.valid(ctx).copy(eventNumber = appointment.deliusEventNumber)),
      )
      CommunityPaybackAndDeliusMockServer.setupGetProjectResponse(project)
      CommunityPaybackAndDeliusMockServer.setupPostAppointmentsResponse(appointment.projectCode, 1)

      val postResponse = webTestClient.post()
        .uri("/admin/appointments")
        .addAdminUiAuthHeader("theusername")
        .bodyValue(appointment)
        .exchange()
        .expectStatus()
        .isCreated
        .returnResult()

      assertThat(postResponse.responseHeaders.location).matches { it.toString().matches(Regex("/admin/projects/${appointment.projectCode}/appointments/\\d+")) }
    }

    @Test
    fun `Should URI encode the project code in the Location header`() {
      val appointment = CreateAppointmentDto.valid().copy(
        projectCode = "N51MCW 99",
        contactOutcomeCode = null,
        date = LocalDate.now().plusDays(7),
        pickUpLocationCode = null,
        pickUpTime = null,
      )
      val project = NDProject.valid(ctx).copy(code = appointment.projectCode)

      val appointmentId = UUID.randomUUID()
      doReturn(appointmentId).whenever(appointmentIdGenerator).generateId(any())
      CommunityPaybackAndDeliusMockServer.setupDeleteAppointmentResponse(appointmentId)

      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(
        appointment.crn,
        NDCaseSummary.valid().copy(crn = appointment.crn),
        listOf(NDUpwDetails.valid(ctx).copy(eventNumber = appointment.deliusEventNumber)),
      )
      CommunityPaybackAndDeliusMockServer.setupGetProjectResponse(project)
      CommunityPaybackAndDeliusMockServer.setupPostAppointmentsResponse(appointment.projectCode, 1)

      val postResponse = webTestClient.post()
        .uri("/admin/appointments")
        .addAdminUiAuthHeader("theusername")
        .bodyValue(appointment)
        .exchange()
        .expectStatus()
        .isCreated
        .returnResult()

      assertThat(postResponse.responseHeaders.location.toString())
        .matches("/admin/projects/N51MCW%2099/appointments/\\d+")
    }
  }

  @Nested
  @DisplayName("GET /admin/appointments")
  inner class GetAppointments {

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.get()
        .uri("/admin/appointments")
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      webTestClient.get()
        .uri("/admin/appointments")
        .headers(setAuthorisation())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.get()
        .uri("/admin/appointments")
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return filtered appointments with 200`() {
      val appointment1 = NDAppointmentSummary.valid(ctx)
      val appointment2 = NDAppointmentSummary.valid(ctx)

      CommunityPaybackAndDeliusMockServer.setupGetAppointmentsResponse(
        crn = "CRN000",
        eventNumber = 1,
        username = "theusername",
        appointments = listOf(appointment1, appointment2),
      )

      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(appointment1.case.crn, appointment1.eventNumber!!, emptyList())
      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(appointment2.case.crn, appointment2.eventNumber!!, emptyList())

      val pageResponse = webTestClient.get()
        .uri("/admin/appointments?crn=CRN000&eventNumber=1")
        .addAdminUiAuthHeader("theusername")
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PageResponse<AppointmentSummaryDto>>()

      assertThat(pageResponse.content).hasSize(2)
      assertThat(pageResponse.content[0].id).isEqualTo(appointment1.id)
      assertThat(pageResponse.content[1].id).isEqualTo(appointment2.id)
      assertThat(pageResponse.page.size).isEqualTo(50)
      assertThat(pageResponse.page.totalPages).isEqualTo(1)
      assertThat(pageResponse.page.totalElements).isEqualTo(2)
      assertThat(pageResponse.page.number).isEqualTo(0)
    }

    @ParameterizedTest
    @ValueSource(strings = ["name", "forename", "surname"])
    fun `should not add a tiebreak sort if sorting by name, forename, or surname is specified`(sort: String) {
      val appointment1 = NDAppointmentSummary.valid(ctx)
      val appointment2 = NDAppointmentSummary.valid(ctx)

      CommunityPaybackAndDeliusMockServer.setupGetAppointmentsResponse(
        crn = "CRN000",
        username = "theusername",
        appointments = listOf(appointment1, appointment2),
        sortStrings = arrayOf("$sort,asc"),
      )

      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(appointment1.case.crn, appointment1.eventNumber!!, emptyList())
      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(appointment2.case.crn, appointment2.eventNumber!!, emptyList())

      val pageResponse = webTestClient.get()
        .uri("/admin/appointments?crn=CRN000&sort=$sort,asc")
        .addAdminUiAuthHeader("theusername")
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PageResponse<AppointmentSummaryDto>>()

      assertThat(pageResponse.content).hasSize(2)
      assertThat(pageResponse.content[0].id).isEqualTo(appointment1.id)
      assertThat(pageResponse.content[1].id).isEqualTo(appointment2.id)
      assertThat(pageResponse.page.size).isEqualTo(50)
      assertThat(pageResponse.page.totalPages).isEqualTo(1)
      assertThat(pageResponse.page.totalElements).isEqualTo(2)
      assertThat(pageResponse.page.number).isEqualTo(0)
    }

    @Test
    fun `should automatically add name alphabetical order sorting as a tiebreak if sorting by name, forename, or surname is not specified`() {
      val appointment1 = NDAppointmentSummary.valid(ctx)
      val appointment2 = NDAppointmentSummary.valid(ctx)

      CommunityPaybackAndDeliusMockServer.setupGetAppointmentsResponse(
        crn = "CRN000",
        username = "theusername",
        appointments = listOf(appointment1, appointment2),
        sortStrings = arrayOf("date,asc", "name,asc"),
      )

      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(appointment1.case.crn, appointment1.eventNumber!!, emptyList())
      CommunityPaybackAndDeliusMockServer.setupGetAdjustmentsResponse(appointment2.case.crn, appointment2.eventNumber!!, emptyList())

      val pageResponse = webTestClient.get()
        .uri("/admin/appointments?crn=CRN000&sort=date,asc")
        .addAdminUiAuthHeader("theusername")
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<PageResponse<AppointmentSummaryDto>>()

      assertThat(pageResponse.content).hasSize(2)
      assertThat(pageResponse.content[0].id).isEqualTo(appointment1.id)
      assertThat(pageResponse.content[1].id).isEqualTo(appointment2.id)
      assertThat(pageResponse.page.size).isEqualTo(50)
      assertThat(pageResponse.page.totalPages).isEqualTo(1)
      assertThat(pageResponse.page.totalElements).isEqualTo(2)
      assertThat(pageResponse.page.number).isEqualTo(0)
    }
  }

  @Nested
  @DisplayName("PUT /admin/projects/{projectCode}/appointments/bulk")
  inner class BulkUpdate {

    @BeforeEach
    fun setUp() {
      appointmentOutcomeEntityRepository.deleteAll()
    }

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.put()
        .uri("/admin/projects/PC01/appointments/bulk")
        .bodyValue(UpdateAppointmentsDto.valid())
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      webTestClient.put()
        .uri("/admin/projects/PC01/appointments/bulk")
        .headers(setAuthorisation())
        .bodyValue(UpdateAppointmentsDto.valid())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.put()
        .uri("/admin/projects/PC01/appointments/bulk")
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .bodyValue(UpdateAppointmentsDto.valid())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `succeeds and calls upstream endpoint to update the appointment`() {
      val projectAndLocation = NDProjectAndLocation.valid().copy(code = "PC01")
      val project = NDProject.valid(ctx).copy(code = "PC01")
      val pickup = NDAppointmentPickUp.valid()

      CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForUpdateAppointment(
        existingAppointment = NDAppointment.validNoOutcome(ctx).copy(
          id = 1234L,
          project = projectAndLocation,
          date = LocalDate.now(),
          event = NDEvent.valid().copy(number = EVENT_NUMBER),
          case = NDCaseSummary.valid().copy(crn = CRN),
          pickUpData = pickup,
        ),
        project = project,
        username = "theusername",
      )

      CommunityPaybackAndDeliusMockServer.setupPutAppointmentResponse(
        projectCode = "PC01",
        appointmentId = 1234L,
      )

      CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForUpdateAppointment(
        existingAppointment = NDAppointment.validNoOutcome(ctx).copy(
          id = 5678L,
          project = projectAndLocation,
          date = LocalDate.now(),
          event = NDEvent.valid().copy(number = EVENT_NUMBER),
          case = NDCaseSummary.valid().copy(crn = CRN),
          pickUpData = pickup,
        ),
        project = project,
        username = "theusername",
      )

      CommunityPaybackAndDeliusMockServer.setupPutAppointmentResponse(
        projectCode = "PC01",
        appointmentId = 5678L,
      )

      val result = webTestClient.put()
        .uri("/admin/projects/PC01/appointments/bulk")
        .addAdminUiAuthHeader("theusername")
        .bodyValue(
          UpdateAppointmentsDto(
            updates = listOf(
              UpdateAppointmentDto.valid(ctx).copy(deliusId = 1234L),
              UpdateAppointmentDto.valid(ctx).copy(deliusId = 5678L),
            ),
          ),
        )
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<UpdateAppointmentsOutcomesResultDto>()

      assertThat(result.results).hasSize(2)
      assertThat(result.results[0].result).isEqualTo(UpdateAppointmentOutcomeResultType.SUCCESS)
      assertThat(result.results[1].result).isEqualTo(UpdateAppointmentOutcomeResultType.SUCCESS)

      CommunityPaybackAndDeliusMockServer.verifyPutAppointmentRequest("PC01", 1234L)
      CommunityPaybackAndDeliusMockServer.verifyPutAppointmentRequest("PC01", 5678L)
      // Fetch fresh balances once per appointment, even when both belong to the same case.
      WireMock.verify(
        2,
        WireMock.getRequestedFor(WireMock.urlPathEqualTo("/community-payback-and-delius/case/$CRN/summary"))
          .withQueryParam("username", WireMock.absent()),
      )

      domainEventAsserter.assertEventCount("community-payback.appointment.updated", 2)
    }

    @Test
    fun `fails one appointment due to validation failure and returns VALIDATION_ERROR for that appointment`() {
      val projectAndLocation = NDProjectAndLocation.valid().copy(code = "PC01")
      val project = NDProject.valid(ctx).copy(code = "PC01")
      val pickup = NDAppointmentPickUp.valid()

      // Appointment 1: Valid
      CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForUpdateAppointment(
        existingAppointment = NDAppointment.validNoOutcome(ctx).copy(
          id = 1234L,
          project = projectAndLocation,
          date = LocalDate.now(),
          event = NDEvent.valid().copy(number = EVENT_NUMBER),
          case = NDCaseSummary.valid().copy(crn = CRN),
          pickUpData = pickup,
        ),
        project = project,
        username = "theusername",
      )
      CommunityPaybackAndDeliusMockServer.setupPutAppointmentResponse("PC01", 1234L)

      // Appointment 2: Sensitive mismatch (Validation failure)
      CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForUpdateAppointment(
        existingAppointment = NDAppointment.validNoOutcome(ctx).copy(
          id = 5678L,
          project = projectAndLocation,
          date = LocalDate.now(),
          event = NDEvent.valid().copy(number = EVENT_NUMBER),
          case = NDCaseSummary.valid().copy(crn = CRN),
          pickUpData = pickup,
          sensitive = true,
        ),
        project = project,
        username = "theusername",
      )

      val result = webTestClient.put()
        .uri("/admin/projects/PC01/appointments/bulk")
        .addAdminUiAuthHeader("theusername")
        .bodyValue(
          UpdateAppointmentsDto(
            updates = listOf(
              UpdateAppointmentDto.valid(ctx).copy(deliusId = 1234L, sensitive = true),
              UpdateAppointmentDto.valid(ctx).copy(deliusId = 5678L, sensitive = false),
            ),
          ),
        )
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<UpdateAppointmentsOutcomesResultDto>()

      assertThat(result.results).hasSize(2)
      assertThat(result.results[0].deliusId).isEqualTo(1234L)
      assertThat(result.results[0].result).isEqualTo(UpdateAppointmentOutcomeResultType.SUCCESS)
      assertThat(result.results[1].deliusId).isEqualTo(5678L)
      assertThat(result.results[1].result).isEqualTo(UpdateAppointmentOutcomeResultType.VALIDATION_ERROR)
      assertThat(result.results[1].errorMessage).isEqualTo("This appointment has previously been marked as sensitive so this cannot be changed")

      CommunityPaybackAndDeliusMockServer.verifyPutAppointmentRequest("PC01", 1234L)
      domainEventAsserter.assertEventCount("community-payback.appointment.updated", 1)
    }

    @Test
    fun `returns bad request error response when every appointment fails validation`() {
      val validationMessage = "This appointment has previously been marked as sensitive so this cannot be changed"
      val projectAndLocation = NDProjectAndLocation.valid().copy(code = "PC01")
      val project = NDProject.valid(ctx).copy(code = "PC01")
      val pickup = NDAppointmentPickUp.valid()

      listOf(1234L, 5678L).forEach { appointmentId ->
        CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForUpdateAppointment(
          existingAppointment = NDAppointment.validNoOutcome(ctx).copy(
            id = appointmentId,
            project = projectAndLocation,
            date = LocalDate.now(),
            event = NDEvent.valid().copy(number = EVENT_NUMBER),
            case = NDCaseSummary.valid().copy(crn = CRN),
            pickUpData = pickup,
            sensitive = true,
          ),
          project = project,
          username = "theusername",
        )
      }

      val response = webTestClient.put()
        .uri("/admin/projects/PC01/appointments/bulk")
        .addAdminUiAuthHeader("theusername")
        .bodyValue(
          UpdateAppointmentsDto(
            updates = listOf(
              UpdateAppointmentDto.valid(ctx).copy(deliusId = 1234L, sensitive = false),
              UpdateAppointmentDto.valid(ctx).copy(deliusId = 5678L, sensitive = false),
            ),
          ),
        )
        .exchange()
        .expectStatus()
        .isBadRequest
        .bodyAsObject<ErrorResponse>()

      assertThat(response.status).isEqualTo(400)
      assertThat(response.developerMessage).isEqualTo(validationMessage)
      assertThat(response.userMessage).isEqualTo("Validation failure: $validationMessage")
      domainEventAsserter.assertEventCount("community-payback.appointment.updated", 0)
    }

    @Test
    fun `fails one appointment due to upstream failure and returns SERVER_ERROR for that appointment`() {
      val projectAndLocation = NDProjectAndLocation.valid().copy(code = "PC01")
      val project = NDProject.valid(ctx).copy(code = "PC01")
      val pickup = NDAppointmentPickUp.valid()

      // Appointment 1: Valid
      CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForUpdateAppointment(
        existingAppointment = NDAppointment.validNoOutcome(ctx).copy(
          id = 1234L,
          project = projectAndLocation,
          date = LocalDate.now(),
          event = NDEvent.valid().copy(number = EVENT_NUMBER),
          case = NDCaseSummary.valid().copy(crn = CRN),
          pickUpData = pickup,
        ),
        project = project,
        username = "theusername",
      )
      CommunityPaybackAndDeliusMockServer.setupPutAppointmentResponse("PC01", 1234L)

      // Appointment 2: Upstream failure
      CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForUpdateAppointment(
        existingAppointment = NDAppointment.validNoOutcome(ctx).copy(
          id = 5678L,
          project = projectAndLocation,
          date = LocalDate.now(),
          event = NDEvent.valid().copy(number = EVENT_NUMBER),
          case = NDCaseSummary.valid().copy(crn = CRN),
          pickUpData = pickup,
        ),
        project = project,
        username = "theusername",
      )
      // Setup 500 from upstream for 5678
      WireMock.stubFor(
        WireMock.put("/community-payback-and-delius/projects/PC01/appointments/5678")
          .willReturn(WireMock.aResponse().withStatus(500)),
      )

      val result = webTestClient.put()
        .uri("/admin/projects/PC01/appointments/bulk")
        .addAdminUiAuthHeader("theusername")
        .bodyValue(
          UpdateAppointmentsDto(
            updates = listOf(
              UpdateAppointmentDto.valid(ctx).copy(deliusId = 1234L),
              UpdateAppointmentDto.valid(ctx).copy(deliusId = 5678L),
            ),
          ),
        )
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<UpdateAppointmentsOutcomesResultDto>()

      assertThat(result.results).hasSize(2)
      assertThat(result.results[0].deliusId).isEqualTo(1234L)
      assertThat(result.results[0].result).isEqualTo(UpdateAppointmentOutcomeResultType.SUCCESS)
      assertThat(result.results[1].deliusId).isEqualTo(5678L)
      assertThat(result.results[1].result).isEqualTo(UpdateAppointmentOutcomeResultType.SERVER_ERROR)

      domainEventAsserter.assertEventCount("community-payback.appointment.updated", 1)
    }
  }

  @Nested
  @DisplayName("PUT /admin/v2/projects/{projectCode}/appointments/bulk")
  inner class BulkUpdateV2 {

    private val existingVersion = UUID.randomUUID()

    @BeforeEach
    fun setUp() {
      appointmentOutcomeEntityRepository.deleteAll()
    }

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.put()
        .uri("/admin/v2/projects/PC01/appointments/bulk")
        .bodyValue(UpdateAppointmentsDto.valid())
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      webTestClient.put()
        .uri("/admin/v2/projects/PC01/appointments/bulk")
        .headers(setAuthorisation())
        .bodyValue(UpdateAppointmentsDto.valid())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.put()
        .uri("/admin/v2/projects/PC01/appointments/bulk")
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .bodyValue(UpdateAppointmentsDto.valid())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    private fun setupExistingAppointment(id: Long, sensitive: Boolean = false) {
      CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForUpdateAppointment(
        existingAppointment = NDAppointment.validNoOutcome(ctx).copy(
          id = id,
          project = NDProjectAndLocation.valid().copy(code = "PC01"),
          date = LocalDate.now(),
          event = NDEvent.valid().copy(number = EVENT_NUMBER),
          case = NDCaseSummary.valid().copy(crn = CRN),
          pickUpData = NDAppointmentPickUp.valid(),
          version = existingVersion,
          sensitive = sensitive,
        ),
        project = NDProject.valid(ctx).copy(code = "PC01"),
        username = "theusername",
      )
    }

    private fun callBulkV2(vararg sensitiveUpdates: Pair<Long, Boolean>) = webTestClient.put()
      .uri("/admin/v2/projects/PC01/appointments/bulk")
      .addAdminUiAuthHeader("theusername")
      .bodyValue(
        UpdateAppointmentsDto(
          updates = sensitiveUpdates.map { (id, sensitive) ->
            UpdateAppointmentDto.valid(ctx).copy(deliusId = id, sensitive = sensitive, deliusVersionToUpdate = existingVersion)
          },
        ),
      )
      .exchange()

    @Test
    fun `sends all updates to Delius in a single request and records the USER trigger`() {
      setupExistingAppointment(1234L)
      setupExistingAppointment(5678L)
      CommunityPaybackAndDeliusMockServer.setupPutAppointmentsBulkResponse("PC01")

      val result = callBulkV2(1234L to false, 5678L to false)
        .expectStatus().isOk
        .bodyAsObject<UpdateAppointmentsOutcomesResultDto>()

      assertThat(result.results.map { it.result }).containsOnly(UpdateAppointmentOutcomeResultType.SUCCESS)
      CommunityPaybackAndDeliusMockServer.verifyPutAppointmentsBulkRequest("PC01", 2)
      domainEventAsserter.assertEventCount("community-payback.appointment.updated", 2)
      assertThat(appointmentOutcomeEntityRepository.findAll())
        .allMatch { it.triggerType == AppointmentEventTriggerType.USER }
    }

    @Test
    fun `returns 200 with mixed results when only some appointments fail validation`() {
      setupExistingAppointment(1234L)
      setupExistingAppointment(5678L, sensitive = true)
      CommunityPaybackAndDeliusMockServer.setupPutAppointmentsBulkResponse("PC01")

      val result = callBulkV2(1234L to false, 5678L to false)
        .expectStatus().isOk
        .bodyAsObject<UpdateAppointmentsOutcomesResultDto>()

      assertThat(result.results.map { it.deliusId to it.result }).containsExactly(
        1234L to UpdateAppointmentOutcomeResultType.SUCCESS,
        5678L to UpdateAppointmentOutcomeResultType.VALIDATION_ERROR,
      )
      CommunityPaybackAndDeliusMockServer.verifyPutAppointmentsBulkRequest("PC01", 1)
      domainEventAsserter.assertEventCount("community-payback.appointment.updated", 1)
    }

    @Test
    fun `returns bad request when every appointment fails validation with the same error`() {
      val validationMessage = "This appointment has previously been marked as sensitive so this cannot be changed"
      setupExistingAppointment(1234L, sensitive = true)
      setupExistingAppointment(5678L, sensitive = true)

      val response = callBulkV2(1234L to false, 5678L to false)
        .expectStatus().isBadRequest
        .bodyAsObject<ErrorResponse>()

      assertThat(response.status).isEqualTo(400)
      assertThat(response.developerMessage).isEqualTo(validationMessage)
      assertThat(response.userMessage).isEqualTo("Validation failure: $validationMessage")
      WireMock.verify(0, WireMock.putRequestedFor(WireMock.urlEqualTo("/community-payback-and-delius/projects/PC01/appointments")))
      domainEventAsserter.assertEventCount("community-payback.appointment.updated", 0)
    }

    @Test
    fun `returns internal server error when every appointment fails with a server error`() {
      setupExistingAppointment(1234L)
      setupExistingAppointment(5678L)
      CommunityPaybackAndDeliusMockServer.setupPutAppointmentsBulkResponse("PC01", status = 500)

      val response = callBulkV2(1234L to false, 5678L to false)
        .expectStatus().is5xxServerError
        .bodyAsObject<ErrorResponse>()

      assertThat(response.status).isEqualTo(500)
      domainEventAsserter.assertEventCount("community-payback.appointment.updated", 0)
    }
  }
}
