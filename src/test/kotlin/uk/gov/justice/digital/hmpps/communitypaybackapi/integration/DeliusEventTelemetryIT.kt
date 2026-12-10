package uk.gov.justice.digital.hmpps.communitypaybackapi.integration

import org.assertj.core.api.Assertions.assertThat
import org.awaitility.Awaitility.await
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.kotlin.any
import org.mockito.kotlin.doReturn
import org.mockito.kotlin.whenever
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.http.MediaType
import org.springframework.mock.web.MockHttpServletRequest
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.web.context.request.RequestContextHolder
import org.springframework.web.context.request.ServletRequestAttributes
import software.amazon.awssdk.services.sqs.model.SendMessageRequest
import tools.jackson.databind.json.JsonMapper
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAdjustment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCaseSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDNameCode
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProject
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProjectAndLocation
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProjectType
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProvider
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDSupervisorSummaries
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDSupervisorSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDTeam
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpwDetails
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AttendanceDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionCreditTimeDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionResolutionDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionResolutionTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAdjustmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventTriggerType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEventTriggerType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentTaskEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentTaskStatus
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentTaskType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity.Companion.CODE_ATTENDED_COMPLIED
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ProjectTypeEntity.Companion.GROUP_PLACEMENT_NATIONAL_PROJECT_CODE
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.unallocated
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.validNoOutcome
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.persist
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.validPending
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.listener.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.util.DatabasePurgeUtils
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.util.MockTelemetryService
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.wiremock.CommunityPaybackAndDeliusMockServer
import uk.gov.justice.digital.hmpps.communitypaybackapi.listener.EducationCourseCompletionMessage
import uk.gov.justice.digital.hmpps.communitypaybackapi.listener.EducationCourseMessageAttributes
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AdjustmentIdGenerator
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AdjustmentIdGenerator.ManualAdjustmentProperties
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentCreationService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventTrigger
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentIdGenerator
import uk.gov.justice.hmpps.sqs.HmppsQueueService
import uk.gov.justice.hmpps.sqs.MissingQueueException
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.TimeUnit

class DeliusEventTelemetryIT : IntegrationTestBase() {

  @Autowired
  lateinit var mockTelemetryService: MockTelemetryService

  @Autowired
  lateinit var appointmentCreationService: AppointmentCreationService

  @Autowired
  lateinit var jsonMapper: JsonMapper

  @Autowired
  lateinit var hmppsQueueService: HmppsQueueService

  @Autowired
  lateinit var eteCourseCompletionEventEntityRepository: EteCourseCompletionEventEntityRepository

  @Autowired
  lateinit var databasePurgeUtils: DatabasePurgeUtils

  @MockitoSpyBean
  lateinit var adjustmentIdGenerator: AdjustmentIdGenerator

  @MockitoSpyBean
  lateinit var appointmentIdGenerator: AppointmentIdGenerator

  companion object {
    const val QUEUE_NAME = "educationcoursecompletionevents"

    const val CRN = "X123456"
    const val EVENT_NUMBER = 1
    const val PROJECT_CODE = "PROJ001"
    const val PROJECT_NAME = "Test Project"
    const val PROVIDER_CODE = "P01"
    const val PROVIDER_NAME = "Provider 1"
    const val TEAM_CODE = "T01"
    const val TEAM_NAME = "Team 1"
  }

  @BeforeEach
  fun setUp() {
    mockTelemetryService.beforeTestMethod()
    databasePurgeUtils.deleteAllEteData()
  }

  @AfterEach
  fun tearDown() {
    eteCourseCompletionEventEntityRepository.deleteAll()
  }

  @Test
  fun `should track telemetry when an appointment is created`() {
    val appointmentId = UUID.randomUUID()
    doReturn(appointmentId).whenever(appointmentIdGenerator).generateId(any())
    CommunityPaybackAndDeliusMockServer.setupDeleteAppointmentResponse(appointmentId)

    CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForCreateAppointment(
      crn = CRN,
      eventNumber = EVENT_NUMBER,
      project = NDProject.valid(ctx).copy(
        code = PROJECT_CODE,
        name = PROJECT_NAME,
        type = NDProjectType.valid().copy(code = GROUP_PLACEMENT_NATIONAL_PROJECT_CODE),
        provider = NDNameCode(name = PROVIDER_NAME, code = PROVIDER_CODE),
        team = NDNameCode(name = TEAM_NAME, code = TEAM_CODE),
        actualEndDateExclusive = null,
      ),
    )
    CommunityPaybackAndDeliusMockServer.setupPostAppointmentsResponse(PROJECT_CODE, 1)

    val outcome = ContactOutcomeEntity.valid().persist(ctx)
    val request = MockHttpServletRequest()
    RequestContextHolder.setRequestAttributes(ServletRequestAttributes(request))
    try {
      appointmentCreationService.createAppointment(
        CreateAppointmentDto.valid().copy(
          crn = CRN,
          projectCode = PROJECT_CODE,
          deliusEventNumber = EVENT_NUMBER,
          contactOutcomeCode = outcome.code,
          pickUpLocationCode = null,
          date = LocalDate.now(),
        ),
        AppointmentEventTrigger(
          triggeredAt = OffsetDateTime.now(),
          triggerType = AppointmentEventTriggerType.USER,
          triggeredBy = "theusername",
        ),
      )
    } finally {
      RequestContextHolder.resetRequestAttributes()
    }

    val events = mockTelemetryService.getEventsWithName("AppointmentEvent")
    assertThat(events).hasSize(1)
    val properties = events[0].properties
    assertThat(properties["crn"]).isEqualTo(CRN)
    assertThat(properties["deliusAppointmentId"]).isNotNull()
    assertThat(properties["projectType"]).isEqualTo("Group Placement - National Project")
    assertThat(properties["region"]).isEqualTo(PROVIDER_NAME)
    assertThat(properties["triggeredAt"]).isNotNull()
    assertThat(properties["triggeredBy"]).isEqualTo("theusername")
    assertThat(properties["triggerType"]).isEqualTo(AppointmentEventTriggerType.USER.name)
    assertThat(properties["eventType"]).isEqualTo("CREATED")
  }

  @Test
  fun `should track telemetry when an appointment is updated`() {
    CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForUpdateAppointment(
      existingAppointment = NDAppointment.validNoOutcome(ctx).copy(
        id = 1234L,
        project = NDProjectAndLocation.valid().copy(code = PROJECT_CODE, name = PROJECT_NAME),
        date = LocalDate.now(),
        event = NDEvent.valid().copy(number = EVENT_NUMBER),
        case = NDCaseSummary.valid().copy(crn = CRN),
        team = NDTeam(name = TEAM_NAME, code = TEAM_CODE),
        provider = NDProvider(name = PROVIDER_NAME, code = PROVIDER_CODE),
      ),
      username = "theusername",
      project = NDProject.valid(ctx).copy(
        code = PROJECT_CODE,
        name = PROJECT_NAME,
        type = NDProjectType.valid().copy(code = GROUP_PLACEMENT_NATIONAL_PROJECT_CODE),
        provider = NDNameCode(name = PROVIDER_NAME, code = PROVIDER_CODE),
        team = NDNameCode(name = TEAM_NAME, code = TEAM_CODE),
      ),
    )

    CommunityPaybackAndDeliusMockServer.setupPutAppointmentResponse(
      projectCode = PROJECT_CODE,
      appointmentId = 1234L,
    )

    webTestClient.put()
      .uri("/admin/projects/$PROJECT_CODE/appointments/1234")
      .addAdminUiAuthHeader("theusername")
      .bodyValue(
        UpdateAppointmentDto.valid(ctx).copy(
          deliusId = 1234L,
        ),
      )
      .exchange()
      .expectStatus()
      .isOk

    val events = mockTelemetryService.getEventsWithName("AppointmentEvent")
    assertThat(events).hasSize(1)
    val properties = events[0].properties
    assertThat(properties["crn"]).isEqualTo(CRN)
    assertThat(properties["deliusAppointmentId"]).isEqualTo("1234")
    assertThat(properties["projectType"]).isEqualTo("Group Placement - National Project")
    assertThat(properties["region"]).isEqualTo(PROVIDER_NAME)
    assertThat(properties["triggeredAt"]).isNotNull()
    assertThat(properties["triggeredBy"]).isEqualTo("theusername")
    assertThat(properties["triggerType"]).isEqualTo(AppointmentEventTriggerType.USER.name)
    assertThat(properties["eventType"]).isEqualTo("UPDATED")
  }

  @Test
  fun `should track telemetry when an adjustment is created`() {
    val appointment = AppointmentEntity.valid().copy(
      crn = CRN,
      deliusId = 1234L,
      providerCode = PROVIDER_CODE,
    ).persist(ctx)

    val adjustmentId = UUID.randomUUID()
    doReturn(adjustmentId).whenever(adjustmentIdGenerator).generateId(any<ManualAdjustmentProperties>())

    CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(
      crn = CRN,
      username = "theusername",
      case = NDCaseSummary.valid(),
      unpaidWorkDetails = listOf(
        NDUpwDetails.valid().copy(
          eventNumber = EVENT_NUMBER,
          requiredMinutes = 1000,
          completedMinutes = 0,
          adjustments = 0,
        ),
      ),
    )
    CommunityPaybackAndDeliusMockServer.setupPostAdjustmentResponse(username = "theusername")
    CommunityPaybackAndDeliusMockServer.setupGetAdjustmentResponse(adjustmentId, NDAdjustment.valid())

    webTestClient.post()
      .uri("/admin/offenders/$CRN/unpaid-work-details/$EVENT_NUMBER/adjustments")
      .header("Idempotency-Key", UUID.randomUUID().toString())
      .addAdminUiAuthHeader("theusername")
      .contentType(MediaType.APPLICATION_JSON)
      .bodyValue(
        CreateAdjustmentDto.valid(ctx).copy(
          appointmentId = appointment.id,
          minutes = 45,
        ),
      )
      .exchange()
      .expectStatus()
      .isCreated

    val events = mockTelemetryService.getEventsWithName("AdjustmentEvent")
    assertThat(events).hasSize(1)
    val properties = events[0].properties
    assertThat(properties["crn"]).isEqualTo(CRN)
    assertThat(properties["deliusAppointmentId"]).isEqualTo("1234")
    assertThat(properties["deliusAdjustmentId"]).isEqualTo("1")
    assertThat(properties["providerCode"]).isEqualTo(PROVIDER_CODE)
    assertThat(properties["triggeredAt"]).isNotNull()
    assertThat(properties["triggeredBy"]).isEqualTo(appointment.id.toString())
    assertThat(properties["triggerType"]).isEqualTo(AdjustmentEventTriggerType.APPOINTMENT_TASK.name)
    assertThat(properties["eventType"]).isEqualTo("CREATED")
    assertThat(properties["adjustmentReasonCode"]).isEqualTo("TTX")
    assertThat(properties["adjustmentReasonName"]).isEqualTo("Travel Time")
    assertThat(properties["adjustmentMinutes"]).isEqualTo("45")
  }

  @Test
  fun `should track telemetry when an adjustment is deleted`() {
    val appointment = AppointmentEntity.valid().copy(
      crn = CRN,
      deliusId = 1234L,
      providerCode = PROVIDER_CODE,
    ).persist(ctx)

    val adjustmentId = UUID.randomUUID()
    val adjustment = AdjustmentEventEntity.valid(ctx).copy(
      id = adjustmentId,
      deliusAdjustmentId = 1L,
      eventType = AdjustmentEventType.CREATE,
      appointment = appointment,
    ).persist(ctx)

    CommunityPaybackAndDeliusMockServer.setupDeleteAdjustmentResponse(adjustmentId)

    webTestClient.delete()
      .uri("/admin/adjustments/$adjustmentId")
      .addAdminUiAuthHeader("theusername")
      .exchange()
      .expectStatus()
      .isNoContent

    val events = mockTelemetryService.getEventsWithName("AdjustmentEvent")
    assertThat(events).hasSize(1)
    val properties = events[0].properties
    assertThat(properties["crn"]).isEqualTo(CRN)
    assertThat(properties["deliusAppointmentId"]).isEqualTo("1234")
    assertThat(properties["deliusAdjustmentId"]).isEqualTo("1")
    assertThat(properties["providerCode"]).isEqualTo(PROVIDER_CODE)
    assertThat(properties["triggeredAt"]).isNotNull()
    assertThat(properties["triggeredBy"]).isEqualTo("theusername")
    assertThat(properties["triggerType"]).isEqualTo(AdjustmentEventTriggerType.APPOINTMENT_TASK.name)
    assertThat(properties["eventType"]).isEqualTo("DELETED")
    assertThat(properties["adjustmentReasonCode"]).isEqualTo(adjustment.adjustmentReason.deliusCode)
    assertThat(properties["adjustmentReasonName"]).isEqualTo(adjustment.adjustmentReason.name)
  }

  @Test
  fun `should track telemetry when a course completion is received`() {
    val queue = hmppsQueueService.findByQueueId(QUEUE_NAME)
      ?: throw MissingQueueException("HmppsQueue $QUEUE_NAME not found")

    val attributes = EducationCourseMessageAttributes.valid(ctx).copy()
    val message = EducationCourseCompletionMessage.valid(ctx).copy(messageAttributes = attributes)

    queue.sqsClient.sendMessage(
      SendMessageRequest.builder()
        .messageBody(jsonMapper.writeValueAsString(message))
        .queueUrl(queue.queueUrl)
        .build(),
    )

    await().atMost(10, TimeUnit.SECONDS).untilAsserted {
      val events = mockTelemetryService.getEventsWithName("CourseCompletionEvent")
      assertThat(events).hasSize(1)
      val properties = events[0].properties

      assertThat(properties["attempts"]).isNotNull
      assertThat(properties["attempts"]).isEqualTo(attributes.attempts.toString())
      assertThat(properties["courseName"]).isEqualTo(attributes.courseName)
      assertThat(properties["courseType"]).isEqualTo(attributes.courseType)
      assertThat(properties["provider"]).isEqualTo(attributes.provider)
      assertThat(properties["region"]).isEqualTo(attributes.region)
      assertThat(properties["triggeredAt"]).isNotNull()
      assertThat(properties["triggeredBy"]).isEqualTo(attributes.externalReference)
      assertThat(properties["eventType"]).isEqualTo("RECEIVED")
    }
  }

  @Test
  fun `should track telemetry when a course completion is processed`() {
    val project = NDProject.valid(ctx).copy(code = PROJECT_CODE, actualEndDateExclusive = null)
    CommunityPaybackAndDeliusMockServer.setupGetProjectResponse(project)
    CommunityPaybackAndDeliusMockServer.setupGetTeamSupervisorsResponse(
      forProject = project,
      supervisorSummaries = NDSupervisorSummaries(listOf(NDSupervisorSummary.unallocated())),
    )

    val eventEntity = eteCourseCompletionEventEntityRepository.save(
      EteCourseCompletionEventEntity.valid(ctx).copy(),
    )

    val resolution = CourseCompletionResolutionDto.valid(ctx).copy(
      type = CourseCompletionResolutionTypeDto.CREDIT_TIME,
      crn = CRN,
      creditTimeDetails = CourseCompletionCreditTimeDetailsDto.valid(ctx).copy(
        date = LocalDate.of(2021, 1, 30),
        deliusEventNumber = EVENT_NUMBER,
        appointmentIdToUpdate = null,
        projectCode = PROJECT_CODE,
        minutesToCredit = 90,
        notes = "Some notes",
      ),
    )

    val appointmentId = UUID.randomUUID()
    doReturn(appointmentId).whenever(appointmentIdGenerator).generateId(any())
    CommunityPaybackAndDeliusMockServer.setupDeleteAppointmentResponse(appointmentId)

    CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForCreateAppointment(
      crn = CRN,
      eventNumber = EVENT_NUMBER,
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

    val events = mockTelemetryService.getEventsWithName("CourseCompletionEvent")
    assertThat(events).hasSize(1)
    val properties = events[0].properties
    assertThat(properties["crn"]).isEqualTo(CRN)
    assertThat(properties["resolutionType"]).isEqualTo(resolution.type.name)
    assertThat(properties["triggeredAt"]).isNotNull
    assertThat(properties["triggeredBy"]).isEqualTo("theusername")
    assertThat(properties["eventType"]).isEqualTo("PROCESSED")
  }

  @Test
  fun `should track telemetry when an appointment task is created`() {
    CommunityPaybackAndDeliusMockServer.Aggregates.setupGetDataMocksForUpdateAppointment(
      existingAppointment = NDAppointment.validNoOutcome(ctx).copy(
        id = 1234L,
        project = NDProjectAndLocation.valid().copy(code = "proj123"),
        date = LocalDate.now(),
        event = NDEvent.valid().copy(number = EVENT_NUMBER),
        case = NDCaseSummary.valid().copy(crn = CRN),
        minutesCredited = 100,
      ),
      username = "theusername",
      project = NDProject.valid(ctx).copy(
        code = "proj123",
        type = NDProjectType.valid().copy(code = GROUP_PLACEMENT_NATIONAL_PROJECT_CODE),
        actualEndDateExclusive = null,
      ),
    )

    CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(
      crn = CRN,
      case = NDCaseSummary.valid(),
      unpaidWorkDetails = listOf(
        NDUpwDetails.valid().copy(
          eventNumber = EVENT_NUMBER,
          sentenceDate = LocalDate.now().minusYears(10),
          requiredMinutes = 1000,
          completedMinutes = 0,
          adjustments = 0,
        ),
      ),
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
          notes = "Some notes",
        ),
      )
      .exchange()
      .expectStatus()
      .isOk()

    val events = mockTelemetryService.getEventsWithName("AppointmentTaskEvent")
    assertThat(events).hasSize(1)
    val properties = events[0].properties
    assertThat(properties["crn"]).isEqualTo(CRN)
    assertThat(properties["deliusAppointmentId"]).isEqualTo("1234")
    assertThat(properties["taskType"]).isEqualTo(AppointmentTaskType.ADJUSTMENT_TRAVEL_TIME.name)
    assertThat(properties["triggeredAt"]).isNotNull()
    assertThat(properties["triggeredBy"]).isEqualTo("theusername")
    assertThat(properties["eventType"]).isEqualTo("CREATED")
  }

  @Test
  fun `should track telemetry when an appointment task is updated`() {
    val task = AppointmentTaskEntity.validPending().copy(
      appointment = AppointmentEntity.valid().copy(crn = CRN, deliusId = 1234L).persist(ctx),
    ).persist(ctx)

    webTestClient.put()
      .uri("/admin/appointment-tasks/${task.id}/complete")
      .addAdminUiAuthHeader("theusername")
      .exchange()
      .expectStatus()
      .isOk

    val events = mockTelemetryService.getEventsWithName("AppointmentTaskEvent")
    assertThat(events).hasSize(1)
    val properties = events[0].properties
    assertThat(properties["crn"]).isEqualTo(CRN)
    assertThat(properties["deliusAppointmentId"]).isEqualTo("1234")
    assertThat(properties["taskType"]).isEqualTo(AppointmentTaskType.ADJUSTMENT_TRAVEL_TIME.name)
    assertThat(properties["taskStatus"]).isEqualTo(AppointmentTaskStatus.COMPLETE.name)
    assertThat(properties["triggeredAt"]).isNotNull()
    assertThat(properties["triggeredBy"]).isEqualTo("theusername")
    assertThat(properties["eventType"]).isEqualTo("UPDATED")
  }
}
