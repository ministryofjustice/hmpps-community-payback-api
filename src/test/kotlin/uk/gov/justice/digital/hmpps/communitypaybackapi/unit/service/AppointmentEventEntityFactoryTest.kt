package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service

import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.junit5.MockKExtension
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.HourMinuteDuration
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentBehaviourDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentWorkQualityDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AttendanceDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.OffenderDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PickUpDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PickUpLocationDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.SupervisorSummaryDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEventTriggerType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEventType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.Behaviour
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.WorkQuality
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventEntityFactory
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventTrigger
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.ProviderService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.TeamId
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.AppointmentCreatedEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.AppointmentUpdatedEvent
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.util.UUID

@ExtendWith(MockKExtension::class)
class AppointmentEventEntityFactoryTest {

  @RelaxedMockK
  lateinit var providerService: ProviderService

  @InjectMockKs
  lateinit var factory: AppointmentEventEntityFactory

  companion object {
    const val CONTACT_OUTCOME_CODE: String = "CONTACT-1"
    val TRIGGERED_AT: OffsetDateTime = OffsetDateTime.now()
    const val TRIGGERED_BY: String = "User1"
    val ID: UUID = UUID.randomUUID()
    const val PROJECT_CODE: String = "PC01"
    const val PROVIDER_CODE: String = "PRIV1"
    const val TEAM_CODE: String = "TEAM1"
    const val UNALLOCATED_SUPERVISOR_CODE: String = "SUPCODE1"
    const val PICK_UP_LOCATION_CODE: String = "Pickup 1"
    const val PICK_UP_LOCATION_DESCRIPTION: String = "Pickup Desc"
    val PROJECT = ProjectDto.valid().copy(
      projectCode = PROJECT_CODE,
      projectName = "The project name",
      providerCode = PROVIDER_CODE,
      teamCode = TEAM_CODE,
    )
  }

  @Nested
  inner class BuildCreatedEvent {

    @BeforeEach
    fun `setup mocks`() {
      every {
        providerService.getTeamUnallocatedSupervisor(TeamId(PROVIDER_CODE, TEAM_CODE))
      } returns SupervisorSummaryDto.valid().copy(code = UNALLOCATED_SUPERVISOR_CODE)
    }

    @Test
    fun `all fields populated`() {
      val contactOutcomeEntity = ContactOutcomeEntity.valid().copy(
        code = CONTACT_OUTCOME_CODE,
        attended = true,
      )

      val pickUpLocationDto = PickUpLocationDto.valid().copy(
        deliusCode = PICK_UP_LOCATION_CODE,
        description = PICK_UP_LOCATION_DESCRIPTION,
      )

      val result = factory.buildCreatedEvent(
        AppointmentCreatedEvent(
          appointmentEntity = AppointmentEntity.valid().copy(deliusId = 101L, id = ID),
          trigger = AppointmentEventTrigger(
            triggeredAt = TRIGGERED_AT,
            triggerType = AppointmentEventTriggerType.SCHEDULING,
            triggeredBy = TRIGGERED_BY,
          ),
          createDto = CreateAppointmentDto(
            crn = "X12345",
            deliusEventNumber = 48,
            allocationId = 22,
            projectCode = PROJECT_CODE,
            date = LocalDate.of(2014, 6, 7),
            startTime = LocalTime.of(10, 1),
            endTime = LocalTime.of(16, 3),
            pickUpLocationCode = "PICKUPLOC1",
            pickUpTime = LocalTime.of(20, 5),
            contactOutcomeCode = CONTACT_OUTCOME_CODE,
            supervisorOfficerCode = "N45",
            notes = "some notes",
            attendanceData = AttendanceDataDto(
              hiVisWorn = false,
              workedIntensively = true,
              penaltyMinutes = 300,
              penaltyTime = HourMinuteDuration(Duration.ofMinutes(400)),
              workQuality = AppointmentWorkQualityDto.SATISFACTORY,
              behaviour = AppointmentBehaviourDto.UNSATISFACTORY,
            ),
            alertActive = false,
            sensitive = true,
          ),
          minutesToCredit = Duration.ofMinutes(66),
          project = PROJECT,
          contactOutcome = contactOutcomeEntity,
          pickUpLocation = pickUpLocationDto,
        ),
      )

      assertThat(result.id).isNotNull
      assertThat(result.eventType).isEqualTo(AppointmentEventType.CREATE)
      assertThat(result.priorDeliusVersion).isNull()
      assertThat(result.projectCode).isEqualTo(PROJECT_CODE)
      assertThat(result.projectName).isEqualTo("The project name")
      assertThat(result.date).isEqualTo(LocalDate.of(2014, 6, 7))
      assertThat(result.startTime).isEqualTo(LocalTime.of(10, 1))
      assertThat(result.endTime).isEqualTo(LocalTime.of(16, 3))
      assertThat(result.pickupLocationCode).isEqualTo(PICK_UP_LOCATION_CODE)
      assertThat(result.pickupLocationDescription).isEqualTo(PICK_UP_LOCATION_DESCRIPTION)
      assertThat(result.pickupTime).isEqualTo(LocalTime.of(20, 5))
      assertThat(result.contactOutcome).isEqualTo(contactOutcomeEntity)
      assertThat(result.supervisorOfficerCode).isEqualTo("N45")
      assertThat(result.notes).isEqualTo("some notes")
      assertThat(result.hiVisWorn).isEqualTo(false)
      assertThat(result.workedIntensively).isEqualTo(true)
      assertThat(result.penaltyMinutes).isEqualTo(300L)
      assertThat(result.minutesCredited).isEqualTo(66)
      assertThat(result.workQuality).isEqualTo(WorkQuality.SATISFACTORY)
      assertThat(result.behaviour).isEqualTo(Behaviour.UNSATISFACTORY)
      assertThat(result.alertActive).isEqualTo(false)
      assertThat(result.sensitive).isEqualTo(true)
      assertThat(result.deliusAllocationId).isEqualTo(22)
      assertThat(result.triggeredAt).isEqualTo(TRIGGERED_AT)
      assertThat(result.triggerType).isEqualTo(AppointmentEventTriggerType.SCHEDULING)
      assertThat(result.triggeredBy).isEqualTo(TRIGGERED_BY)
    }

    @Test
    fun `mandatory fields only`() {
      val result = factory.buildCreatedEvent(
        AppointmentCreatedEvent(
          appointmentEntity = AppointmentEntity.valid().copy(deliusId = 101L, id = ID),
          trigger = AppointmentEventTrigger(
            triggeredAt = TRIGGERED_AT,
            triggerType = AppointmentEventTriggerType.SCHEDULING,
            triggeredBy = TRIGGERED_BY,
          ),
          createDto = CreateAppointmentDto(
            crn = "X12345",
            deliusEventNumber = 48,
            allocationId = null,
            projectCode = PROJECT_CODE,
            date = LocalDate.of(2014, 6, 7),
            startTime = LocalTime.of(10, 1),
            endTime = LocalTime.of(16, 3),
            pickUpLocationCode = null,
            pickUpTime = null,
            contactOutcomeCode = null,
            supervisorOfficerCode = null,
            notes = null,
            attendanceData = null,
            alertActive = null,
            sensitive = null,
          ),
          minutesToCredit = null,
          project = PROJECT,
          contactOutcome = null,
          pickUpLocation = null,
        ),
      )

      assertThat(result.id).isNotNull
      assertThat(result.eventType).isEqualTo(AppointmentEventType.CREATE)
      assertThat(result.priorDeliusVersion).isNull()
      assertThat(result.projectCode).isEqualTo(PROJECT_CODE)
      assertThat(result.projectName).isEqualTo("The project name")
      assertThat(result.date).isEqualTo(LocalDate.of(2014, 6, 7))
      assertThat(result.startTime).isEqualTo(LocalTime.of(10, 1))
      assertThat(result.endTime).isEqualTo(LocalTime.of(16, 3))
      assertThat(result.pickupLocationCode).isNull()
      assertThat(result.pickupLocationDescription).isNull()
      assertThat(result.pickupTime).isNull()
      assertThat(result.contactOutcome).isNull()
      assertThat(result.supervisorOfficerCode).isEqualTo(UNALLOCATED_SUPERVISOR_CODE)
      assertThat(result.notes).isNull()
      assertThat(result.hiVisWorn).isNull()
      assertThat(result.workedIntensively).isNull()
      assertThat(result.penaltyMinutes).isNull()
      assertThat(result.minutesCredited).isNull()
      assertThat(result.workQuality).isNull()
      assertThat(result.behaviour).isNull()
      assertThat(result.alertActive).isNull()
      assertThat(result.sensitive).isNull()
      assertThat(result.deliusAllocationId).isNull()
      assertThat(result.triggeredAt).isEqualTo(TRIGGERED_AT)
      assertThat(result.triggerType).isEqualTo(AppointmentEventTriggerType.SCHEDULING)
      assertThat(result.triggeredBy).isEqualTo(TRIGGERED_BY)
    }

    @Test
    fun `submitted pickup location code is retained when the location is not found`() {
      val result = factory.buildCreatedEvent(
        AppointmentCreatedEvent(
          appointmentEntity = AppointmentEntity.valid().copy(deliusId = 101L, id = ID),
          trigger = AppointmentEventTrigger(
            triggeredAt = TRIGGERED_AT,
            triggerType = AppointmentEventTriggerType.SCHEDULING,
            triggeredBy = TRIGGERED_BY,
          ),
          createDto = CreateAppointmentDto(
            crn = "X12345",
            deliusEventNumber = 48,
            allocationId = null,
            projectCode = PROJECT_CODE,
            date = LocalDate.of(2014, 6, 7),
            startTime = LocalTime.of(10, 1),
            endTime = LocalTime.of(16, 3),
            pickUpLocationCode = "UNKNOWN1",
            pickUpTime = null,
            contactOutcomeCode = null,
            supervisorOfficerCode = null,
            notes = null,
            attendanceData = null,
            alertActive = null,
            sensitive = null,
          ),
          minutesToCredit = null,
          project = PROJECT,
          contactOutcome = null,
          pickUpLocation = null,
        ),
      )

      assertThat(result.pickupLocationCode).isEqualTo("UNKNOWN1")
      assertThat(result.pickupLocationDescription).isNull()
    }

    @Test
    fun `use penaltyMinutes instead of penaltyTime if defined`() {
      val result = factory.buildCreatedEvent(
        AppointmentCreatedEvent(
          appointmentEntity = AppointmentEntity.valid().copy(deliusId = 101L),
          trigger = AppointmentEventTrigger(
            triggeredAt = TRIGGERED_AT,
            triggerType = AppointmentEventTriggerType.SCHEDULING,
            triggeredBy = TRIGGERED_BY,
          ),
          createDto = CreateAppointmentDto.valid().copy(
            contactOutcomeCode = null,
            attendanceData = AttendanceDataDto.valid().copy(
              penaltyMinutes = 150,
              penaltyTime = HourMinuteDuration(Duration.ofMinutes(300)),
            ),
          ),
          minutesToCredit = null,
          project = PROJECT,
          contactOutcome = null,
          pickUpLocation = null,
        ),
      )

      assertThat(result.penaltyMinutes).isEqualTo(150L)
    }
  }

  @Nested
  inner class BuildUpdatedEvent {

    @Test
    fun `all fields populated`() {
      val communityPaybackId = UUID.randomUUID()
      val deliusVersion = UUID.randomUUID()

      val contactOutcomeEntity = ContactOutcomeEntity.valid().copy(
        code = CONTACT_OUTCOME_CODE,
        attended = true,
      )

      val result = factory.buildUpdatedEvent(
        AppointmentUpdatedEvent(
          updateDto = UpdateAppointmentDto(
            deliusId = 101L,
            deliusVersionToUpdate = deliusVersion,
            startTime = LocalTime.of(10, 1),
            endTime = LocalTime.of(16, 3),
            contactOutcomeCode = CONTACT_OUTCOME_CODE,
            supervisorOfficerCode = "N45",
            notes = "some notes",
            attendanceData = AttendanceDataDto(
              hiVisWorn = false,
              workedIntensively = true,
              penaltyMinutes = 300,
              penaltyTime = HourMinuteDuration(Duration.ofMinutes(400)),
              workQuality = AppointmentWorkQualityDto.SATISFACTORY,
              behaviour = AppointmentBehaviourDto.UNSATISFACTORY,
            ),
            alertActive = false,
            sensitive = true,
            date = LocalDate.of(2014, 6, 7),
          ),
          minutesToCredit = Duration.ofMinutes(334),
          project = PROJECT,
          contactOutcome = contactOutcomeEntity,
          pickUpLocation = null,
          appointmentEntity = AppointmentEntity.valid(),
          existingAppointment = AppointmentDto.valid().copy(
            communityPaybackId = communityPaybackId,
            offender = OffenderDto.OffenderLimitedDto(crn = "X12345"),
            deliusEventNumber = 48,
            projectCode = "PC01",
            projectName = "The project name",
            date = LocalDate.of(2014, 6, 7),
            pickUpData = PickUpDataDto.valid().copy(
              locationCode = "PICKUP99",
              time = LocalTime.of(5, 45),
            ),
          ),
          trigger = AppointmentEventTrigger(
            triggeredAt = TRIGGERED_AT,
            triggerType = AppointmentEventTriggerType.USER,
            triggeredBy = TRIGGERED_BY,
          ),
        ),
      )

      assertThat(result.id).isNotNull
      assertThat(result.eventType).isEqualTo(AppointmentEventType.UPDATE)
      assertThat(result.priorDeliusVersion).isEqualTo(deliusVersion)
      assertThat(result.projectCode).isEqualTo(PROJECT_CODE)
      assertThat(result.projectName).isEqualTo("The project name")
      assertThat(result.date).isEqualTo(LocalDate.of(2014, 6, 7))
      assertThat(result.startTime).isEqualTo(LocalTime.of(10, 1))
      assertThat(result.endTime).isEqualTo(LocalTime.of(16, 3))
      assertThat(result.pickupLocationCode).isEqualTo("PICKUP99")
      assertThat(result.pickupTime).isEqualTo(LocalTime.of(5, 45))
      assertThat(result.contactOutcome).isEqualTo(contactOutcomeEntity)
      assertThat(result.supervisorOfficerCode).isEqualTo("N45")
      assertThat(result.notes).isEqualTo("some notes")
      assertThat(result.hiVisWorn).isEqualTo(false)
      assertThat(result.workedIntensively).isEqualTo(true)
      assertThat(result.penaltyMinutes).isEqualTo(300)
      assertThat(result.minutesCredited).isEqualTo(334)
      assertThat(result.workQuality).isEqualTo(WorkQuality.SATISFACTORY)
      assertThat(result.behaviour).isEqualTo(Behaviour.UNSATISFACTORY)
      assertThat(result.alertActive).isEqualTo(false)
      assertThat(result.sensitive).isEqualTo(true)
      assertThat(result.deliusAllocationId).isNull()
      assertThat(result.triggeredAt).isEqualTo(TRIGGERED_AT)
      assertThat(result.triggerType).isEqualTo(AppointmentEventTriggerType.USER)
      assertThat(result.triggeredBy).isEqualTo(TRIGGERED_BY)
    }

    @Test
    fun `mandatory fields only`() {
      val deliusVersion = UUID.randomUUID()

      val result = factory.buildUpdatedEvent(
        AppointmentUpdatedEvent(
          updateDto = UpdateAppointmentDto(
            deliusId = 101L,
            deliusVersionToUpdate = deliusVersion,
            startTime = LocalTime.of(10, 1, 2),
            endTime = LocalTime.of(16, 3, 4),
            contactOutcomeCode = null,
            supervisorOfficerCode = "N45",
            notes = null,
            attendanceData = null,
            alertActive = null,
            sensitive = null,
            date = LocalDate.of(2014, 6, 7),
          ),
          minutesToCredit = null,
          project = PROJECT,
          contactOutcome = null,
          pickUpLocation = null,
          appointmentEntity = AppointmentEntity.valid(),
          existingAppointment = AppointmentDto.valid().copy(
            offender = OffenderDto.OffenderLimitedDto(crn = "X12345"),
            communityPaybackId = null,
            deliusEventNumber = 48,
            projectCode = "PC01",
            projectName = "The project name",
            date = LocalDate.of(2014, 6, 7),
            pickUpData = null,
          ),
          trigger = AppointmentEventTrigger(
            triggeredAt = TRIGGERED_AT,
            triggerType = AppointmentEventTriggerType.USER,
            triggeredBy = TRIGGERED_BY,
          ),
        ),
      )

      assertThat(result.id).isNotNull
      assertThat(result.eventType).isEqualTo(AppointmentEventType.UPDATE)
      assertThat(result.priorDeliusVersion).isEqualTo(deliusVersion)
      assertThat(result.projectCode).isEqualTo(PROJECT_CODE)
      assertThat(result.projectName).isEqualTo("The project name")
      assertThat(result.date).isEqualTo(LocalDate.of(2014, 6, 7))
      assertThat(result.startTime).isEqualTo(LocalTime.of(10, 1, 2))
      assertThat(result.endTime).isEqualTo(LocalTime.of(16, 3, 4))
      assertThat(result.pickupLocationCode).isNull()
      assertThat(result.pickupTime).isNull()
      assertThat(result.contactOutcome).isNull()
      assertThat(result.supervisorOfficerCode).isEqualTo("N45")
      assertThat(result.notes).isNull()
      assertThat(result.hiVisWorn).isNull()
      assertThat(result.workedIntensively).isNull()
      assertThat(result.penaltyMinutes).isNull()
      assertThat(result.minutesCredited).isNull()
      assertThat(result.workQuality).isNull()
      assertThat(result.behaviour).isNull()
      assertThat(result.alertActive).isNull()
      assertThat(result.sensitive).isNull()
      assertThat(result.deliusAllocationId).isNull()
      assertThat(result.triggeredAt).isEqualTo(TRIGGERED_AT)
      assertThat(result.triggerType).isEqualTo(AppointmentEventTriggerType.USER)
      assertThat(result.triggeredBy).isEqualTo(TRIGGERED_BY)
    }

    @Test
    fun `use penaltyMinutes instead of penaltyTime if defined`() {
      val result = factory.buildUpdatedEvent(
        AppointmentUpdatedEvent(
          updateDto = UpdateAppointmentDto.valid().copy(
            contactOutcomeCode = null,
            attendanceData = AttendanceDataDto.valid().copy(
              penaltyMinutes = 150,
              penaltyTime = HourMinuteDuration(Duration.ofMinutes(300)),
            ),
          ),
          minutesToCredit = null,
          project = PROJECT,
          contactOutcome = null,
          pickUpLocation = null,
          appointmentEntity = AppointmentEntity.valid(),
          existingAppointment = AppointmentDto.valid(),
          trigger = AppointmentEventTrigger(
            triggeredAt = TRIGGERED_AT,
            triggerType = AppointmentEventTriggerType.USER,
            triggeredBy = TRIGGERED_BY,
          ),
        ),
      )

      assertThat(result.penaltyMinutes).isEqualTo(150L)
    }

    @Test
    fun `use legacy penaltyTime if penaltyMinutes not defined`() {
      val result = factory.buildUpdatedEvent(
        AppointmentUpdatedEvent(
          updateDto = UpdateAppointmentDto.valid().copy(
            contactOutcomeCode = null,
            attendanceData = AttendanceDataDto.valid().copy(
              penaltyMinutes = null,
              penaltyTime = HourMinuteDuration(Duration.ofMinutes(300)),
            ),
          ),
          minutesToCredit = null,
          project = PROJECT,
          contactOutcome = null,
          pickUpLocation = null,
          appointmentEntity = AppointmentEntity.valid(),
          existingAppointment = AppointmentDto.valid(),
          trigger = AppointmentEventTrigger(
            triggeredAt = TRIGGERED_AT,
            triggerType = AppointmentEventTriggerType.USER,
            triggeredBy = TRIGGERED_BY,
          ),
        ),
      )

      assertThat(result.penaltyMinutes).isEqualTo(300L)
    }
  }
}
