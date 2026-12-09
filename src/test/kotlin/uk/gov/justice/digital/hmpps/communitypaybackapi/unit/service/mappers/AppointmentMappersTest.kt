package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service.mappers

import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAddress
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAdjustment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointmentBehaviour
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointmentPickUp
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointmentSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointmentSupervisor
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAppointmentWorkQuality
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCaseSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCodeDescription
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDContactOutcome
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCreatedAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDEnforcementAction
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDName
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDPickUpLocation
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProjectAndLocation
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProjectAppointmentSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProjectType
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDProvider
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDRequirementProgress
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDTeam
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.HourMinuteDuration
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentBehaviourDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentWorkQualityDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AttendanceDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.OffenderDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PickUpDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEventEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.Behaviour
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EnforcementActionEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EnforcementActionEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ProjectTypeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.WorkQuality
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.validCreateAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.validFull
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.validUpdateAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.random
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.randomDuration
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.ValidatedAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.AppointmentMappers
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.ToAppointmentEntity.toAppointmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.fromDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toAppointmentUpdatedDomainEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toNDCreateAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toNDUpdateAppointment
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID

@ExtendWith(MockKExtension::class)
class AppointmentMappersTest {

  @MockK(relaxed = true)
  private lateinit var contactOutcomeEntityRepository: ContactOutcomeEntityRepository

  @MockK(relaxed = true)
  private lateinit var enforcementActionEntityRepository: EnforcementActionEntityRepository

  @InjectMockKs
  private lateinit var service: AppointmentMappers

  @Nested
  inner class CreateAppointmentDtoToNDCreateAppointment {

    @Test
    fun success() {
      val appointmentId = UUID.randomUUID()

      val dto = CreateAppointmentDto.valid().copy(
        crn = "CRN123",
        deliusEventNumber = 5,
        date = LocalDate.of(2028, 7, 6),
        startTime = LocalTime.of(3, 2, 1),
        endTime = LocalTime.of(12, 11, 10),
        pickUpLocationCode = "PICKUP10",
        pickUpTime = LocalTime.of(13, 14, 15),
        attendanceData = AttendanceDataDto.valid().copy(
          penaltyMinutes = 105,
          workQuality = AppointmentWorkQualityDto.NOT_APPLICABLE,
          behaviour = AppointmentBehaviourDto.UNSATISFACTORY,
        ),
        supervisorOfficerCode = "WO3736",
        notes = "The notes",
        alertActive = false,
        sensitive = true,
      )
      val minutesToCredit = Duration.ofMinutes(35)
      val contactOutcome = ContactOutcomeEntity.valid().copy(code = "COE1")

      val result = dto.toNDCreateAppointment(appointmentId, contactOutcome.code, minutesToCredit)

      assertThat(result.reference).isEqualTo(appointmentId)
      assertThat(result.crn).isEqualTo("CRN123")
      assertThat(result.eventNumber).isEqualTo(5)
      assertThat(result.date).isEqualTo(LocalDate.of(2028, 7, 6))
      assertThat(result.startTime).isEqualTo(LocalTime.of(3, 2, 1))
      assertThat(result.endTime).isEqualTo(LocalTime.of(12, 11, 10))
      assertThat(result.outcome?.code).isEqualTo("COE1")
      assertThat(result.supervisor?.code).isEqualTo("WO3736")
      assertThat(result.notes).isEqualTo("The notes")
      assertThat(result.hiVisWorn).isNull()
      assertThat(result.workedIntensively).isNull()
      assertThat(result.penaltyMinutes).isEqualTo(105)
      assertThat(result.minutesCredited).isEqualTo(35)
      assertThat(result.workQuality).isEqualTo(NDAppointmentWorkQuality.NOT_APPLICABLE)
      assertThat(result.behaviour).isEqualTo(NDAppointmentBehaviour.UNSATISFACTORY)
      assertThat(result.alertActive).isFalse
      assertThat(result.sensitive).isTrue
      assertThat(result.pickUp?.location?.code).isEqualTo("PICKUP10")
      assertThat(result.pickUp?.time).isEqualTo(LocalTime.of(13, 14, 15))
    }

    @Test
    fun `success only mandatory fields`() {
      val appointmentId = UUID.randomUUID()

      val dto = CreateAppointmentDto.valid().copy(
        crn = "CRN123",
        deliusEventNumber = 5,
        date = LocalDate.of(2028, 7, 6),
        startTime = LocalTime.of(3, 2, 1),
        endTime = LocalTime.of(12, 11, 10),
        pickUpLocationCode = null,
        pickUpTime = null,
        attendanceData = null,
        supervisorOfficerCode = null,
        notes = null,
        alertActive = null,
        sensitive = null,
      )

      val result = dto.toNDCreateAppointment(appointmentId, null, null)

      assertThat(result.reference).isEqualTo(appointmentId)
      assertThat(result.crn).isEqualTo("CRN123")
      assertThat(result.eventNumber).isEqualTo(5)
      assertThat(result.date).isEqualTo(LocalDate.of(2028, 7, 6))
      assertThat(result.startTime).isEqualTo(LocalTime.of(3, 2, 1))
      assertThat(result.endTime).isEqualTo(LocalTime.of(12, 11, 10))
      assertThat(result.outcome).isNull()
      assertThat(result.supervisor).isNull()
      assertThat(result.notes).isNull()
      assertThat(result.hiVisWorn).isNull()
      assertThat(result.workedIntensively).isNull()
      assertThat(result.penaltyMinutes).isNull()
      assertThat(result.minutesCredited).isNull()
      assertThat(result.workQuality).isNull()
      assertThat(result.behaviour).isNull()
      assertThat(result.alertActive).isNull()
      assertThat(result.sensitive).isNull()
      assertThat(result.pickUp?.location).isNull()
      assertThat(result.pickUp?.time).isNull()
    }
  }

  @Nested
  inner class ValidatedCreateAppointmentDtoToNDCreateAppointment {

    @Test
    fun success() {
      val appointmentId = UUID.randomUUID()

      val dto = ValidatedAppointment.validCreateAppointment().copy(
        dto = CreateAppointmentDto.valid().copy(
          crn = "CRN123",
          deliusEventNumber = 5,
          date = LocalDate.of(2028, 7, 6),
          startTime = LocalTime.of(3, 2, 1),
          endTime = LocalTime.of(12, 11, 10),
          pickUpLocationCode = "PICKUP10",
          pickUpTime = LocalTime.of(13, 14, 15),
          attendanceData = AttendanceDataDto.valid().copy(
            penaltyMinutes = 105,
            workQuality = AppointmentWorkQualityDto.NOT_APPLICABLE,
            behaviour = AppointmentBehaviourDto.UNSATISFACTORY,
          ),
          supervisorOfficerCode = "WO3736",
          notes = "The notes",
          alertActive = false,
          sensitive = true,
        ),
        minutesToCredit = Duration.ofMinutes(35),
        contactOutcome = ContactOutcomeEntity.valid().copy(code = "COE1"),
      )

      val result = dto.toNDCreateAppointment(appointmentId)

      assertThat(result.reference).isEqualTo(appointmentId)
      assertThat(result.crn).isEqualTo("CRN123")
      assertThat(result.eventNumber).isEqualTo(5)
      assertThat(result.date).isEqualTo(LocalDate.of(2028, 7, 6))
      assertThat(result.startTime).isEqualTo(LocalTime.of(3, 2, 1))
      assertThat(result.endTime).isEqualTo(LocalTime.of(12, 11, 10))
      assertThat(result.outcome?.code).isEqualTo("COE1")
      assertThat(result.supervisor?.code).isEqualTo("WO3736")
      assertThat(result.notes).isEqualTo("The notes")
      assertThat(result.hiVisWorn).isNull()
      assertThat(result.workedIntensively).isNull()
      assertThat(result.penaltyMinutes).isEqualTo(105)
      assertThat(result.minutesCredited).isEqualTo(35)
      assertThat(result.workQuality).isEqualTo(NDAppointmentWorkQuality.NOT_APPLICABLE)
      assertThat(result.behaviour).isEqualTo(NDAppointmentBehaviour.UNSATISFACTORY)
      assertThat(result.alertActive).isFalse
      assertThat(result.sensitive).isTrue
      assertThat(result.pickUp?.location?.code).isEqualTo("PICKUP10")
      assertThat(result.pickUp?.time).isEqualTo(LocalTime.of(13, 14, 15))
    }

    @Test
    fun `success only mandatory fields`() {
      val appointmentId = UUID.randomUUID()

      val dto = ValidatedAppointment.validCreateAppointment().copy(
        dto = CreateAppointmentDto.valid().copy(
          crn = "CRN123",
          deliusEventNumber = 5,
          date = LocalDate.of(2028, 7, 6),
          startTime = LocalTime.of(3, 2, 1),
          endTime = LocalTime.of(12, 11, 10),
          pickUpLocationCode = null,
          pickUpTime = null,
          attendanceData = null,
          supervisorOfficerCode = null,
          notes = null,
          alertActive = null,
          sensitive = null,
        ),
        minutesToCredit = null,
        contactOutcome = null,
        project = ProjectDto.valid(),
      )

      val result = dto.toNDCreateAppointment(appointmentId)

      assertThat(result.reference).isEqualTo(appointmentId)
      assertThat(result.crn).isEqualTo("CRN123")
      assertThat(result.eventNumber).isEqualTo(5)
      assertThat(result.date).isEqualTo(LocalDate.of(2028, 7, 6))
      assertThat(result.startTime).isEqualTo(LocalTime.of(3, 2, 1))
      assertThat(result.endTime).isEqualTo(LocalTime.of(12, 11, 10))
      assertThat(result.outcome).isNull()
      assertThat(result.supervisor).isNull()
      assertThat(result.notes).isNull()
      assertThat(result.hiVisWorn).isNull()
      assertThat(result.workedIntensively).isNull()
      assertThat(result.penaltyMinutes).isNull()
      assertThat(result.minutesCredited).isNull()
      assertThat(result.workQuality).isNull()
      assertThat(result.behaviour).isNull()
      assertThat(result.alertActive).isNull()
      assertThat(result.sensitive).isNull()
      assertThat(result.pickUp?.location).isNull()
      assertThat(result.pickUp?.time).isNull()
    }
  }

  @Nested
  inner class UpdateAppointmentDtoToNDUpdateAppointment {

    @Test
    fun `success with all fields updated`() {
      val priorDeliusVersion = UUID.randomUUID()

      val existingAppointment = AppointmentDto.valid().copy(
        projectCode = "PROJECT1",
        supervisingTeamCode = "TEAM1",
        date = LocalDate.of(2020, 1, 2),
        startTime = LocalTime.of(2, 2, 1),
        endTime = LocalTime.of(11, 11, 10),
        pickUpData = PickUpDataDto.valid().copy(
          time = LocalTime.of(1, 0, 0),
          locationCode = "PICKUP1",
        ),
      )

      val dto = UpdateAppointmentDto.valid().copy(
        contactOutcomeCode = "OUTCOME2",
        deliusId = 101L,
        deliusVersionToUpdate = priorDeliusVersion,
        date = LocalDate.of(2018, 12, 9),
        startTime = LocalTime.of(3, 2, 1),
        endTime = LocalTime.of(12, 11, 10),
        attendanceData = AttendanceDataDto.valid().copy(
          penaltyMinutes = 105,
          workQuality = AppointmentWorkQualityDto.NOT_APPLICABLE,
          behaviour = AppointmentBehaviourDto.UNSATISFACTORY,
        ),
        supervisorOfficerCode = "WO3736",
        supervisorTeamCode = "TEAM2",
        projectCode = "PROJECT2",
        notes = "The notes",
        alertActive = false,
        sensitive = true,
      )

      val result = dto.toNDUpdateAppointment(
        existingAppointment,
        "COE1",
        Duration.ofMinutes(35),
      )

      assertThat(result.version).isEqualTo(priorDeliusVersion)
      assertThat(result.date).isEqualTo(LocalDate.of(2018, 12, 9))
      assertThat(result.startTime).isEqualTo(LocalTime.of(3, 2, 1))
      assertThat(result.endTime).isEqualTo(LocalTime.of(12, 11, 10))
      assertThat(result.outcome!!.code).isEqualTo("COE1")
      assertThat(result.supervisor.code).isEqualTo("WO3736")
      assertThat(result.supervisorTeam.code).isEqualTo("TEAM2")
      assertThat(result.project.code).isEqualTo("PROJECT2")
      assertThat(result.notes).isEqualTo(
        """
          |Appointment Date changed from 02/01/2020 to 09/12/2018
          |Appointment Start Time changed from 02:02 to 03:02
          |Appointment End Time changed from 11:11 to 12:11
          |The notes
        """.trimMargin(),
      )
      assertThat(result.hiVisWorn).isNull()
      assertThat(result.workedIntensively).isNull()
      assertThat(result.penaltyMinutes).isEqualTo(105)
      assertThat(result.minutesCredited).isEqualTo(35)
      assertThat(result.workQuality).isEqualTo(NDAppointmentWorkQuality.NOT_APPLICABLE)
      assertThat(result.behaviour).isEqualTo(NDAppointmentBehaviour.UNSATISFACTORY)
      assertThat(result.alertActive).isFalse
      assertThat(result.sensitive).isTrue
      assertThat(result.pickUp?.time).isEqualTo(LocalTime.of(1, 0, 0))
      assertThat(result.pickUp?.location?.code).isEqualTo("PICKUP1")
    }

    @Test
    fun `success with only mandatory fields`() {
      val priorDeliusVersion = UUID.randomUUID()

      val existingAppointment = AppointmentDto.valid().copy(
        projectCode = "PROJECT1",
        supervisingTeamCode = "TEAM1",
        date = LocalDate.of(2020, 1, 2),
        startTime = LocalTime.of(3, 2, 1),
        endTime = LocalTime.of(12, 11, 10),
        pickUpData = null,
      )

      val dto = UpdateAppointmentDto.valid().copy(
        deliusId = 101L,
        deliusVersionToUpdate = priorDeliusVersion,
        date = LocalDate.of(2020, 1, 2),
        startTime = LocalTime.of(3, 2, 1),
        endTime = LocalTime.of(12, 11, 10),
        attendanceData = null,
        supervisorOfficerCode = "WO3736",
        supervisorTeamCode = "TEAM2",
        projectCode = "PROJECT2",
        notes = null,
        alertActive = null,
        sensitive = null,
      )

      val result = dto.toNDUpdateAppointment(existingAppointment, null, null)

      assertThat(result.version).isEqualTo(priorDeliusVersion)
      assertThat(result.date).isEqualTo(LocalDate.of(2020, 1, 2))
      assertThat(result.startTime).isEqualTo(LocalTime.of(3, 2, 1))
      assertThat(result.endTime).isEqualTo(LocalTime.of(12, 11, 10))
      assertThat(result.outcome).isNull()
      assertThat(result.supervisor.code).isEqualTo("WO3736")
      assertThat(result.supervisorTeam.code).isEqualTo("TEAM2")
      assertThat(result.project.code).isEqualTo("PROJECT2")
      assertThat(result.notes).isNull()
      assertThat(result.hiVisWorn).isNull()
      assertThat(result.workedIntensively).isNull()
      assertThat(result.penaltyMinutes).isNull()
      assertThat(result.minutesCredited).isNull()
      assertThat(result.workQuality).isNull()
      assertThat(result.behaviour).isNull()
      assertThat(result.alertActive).isNull()
      assertThat(result.sensitive).isNull()
      assertThat(result.pickUp).isNull()
    }

    @Test
    fun `if date changes add to note before user provided note`() {
      val existingAppointment = AppointmentDto.valid().copy(
        date = LocalDate.of(2021, 2, 3),
        startTime = LocalTime.of(0, 1),
        endTime = LocalTime.of(12, 45),
      )

      val dto = UpdateAppointmentDto.valid().copy(
        date = LocalDate.of(2020, 1, 2),
        startTime = LocalTime.of(0, 1),
        endTime = LocalTime.of(12, 45),
        notes = "The user provided notes",
      )

      val result = dto.toNDUpdateAppointment(
        existingAppointment,
        String.random(4),
        randomDuration(),
      )

      assertThat(result.notes).isEqualTo(
        """
          |Appointment Date changed from 03/02/2021 to 02/01/2020
          |The user provided notes
        """.trimMargin(),
      )
    }

    @Test
    fun `if start time changes add to note before user provided note`() {
      val existingAppointment = AppointmentDto.valid().copy(
        date = LocalDate.of(2021, 2, 3),
        startTime = LocalTime.of(1, 2),
        endTime = LocalTime.of(12, 45),
      )

      val dto = UpdateAppointmentDto.valid().copy(
        date = LocalDate.of(2021, 2, 3),
        startTime = LocalTime.of(0, 1),
        endTime = LocalTime.of(12, 45),
        notes = "The user provided notes",
      )

      val result = dto.toNDUpdateAppointment(
        existingAppointment,
        String.random(4),
        randomDuration(),
      )

      assertThat(result.notes).isEqualTo(
        """
          |Appointment Start Time changed from 01:02 to 00:01
          |The user provided notes
        """.trimMargin(),
      )
    }

    @Test
    fun `if end time changes add to note before user provided note`() {
      val existingAppointment = AppointmentDto.valid().copy(
        date = LocalDate.of(2021, 2, 3),
        startTime = LocalTime.of(1, 2),
        endTime = LocalTime.of(12, 45),
      )

      val dto = UpdateAppointmentDto.valid().copy(
        date = LocalDate.of(2021, 2, 3),
        startTime = LocalTime.of(1, 2),
        endTime = LocalTime.of(13, 50),
        notes = "The user provided notes",
      )

      val result = dto.toNDUpdateAppointment(
        existingAppointment,
        String.random(4),
        randomDuration(),
      )

      assertThat(result.notes).isEqualTo(
        """
          |Appointment End Time changed from 12:45 to 13:50
          |The user provided notes
        """.trimMargin(),
      )
    }

    @Test
    fun `all date time fields change without user provided note`() {
      val existingAppointment = AppointmentDto.valid().copy(
        date = LocalDate.of(2020, 1, 2),
        startTime = LocalTime.of(2, 2, 1),
        endTime = LocalTime.of(11, 11, 10),
      )

      val dto = UpdateAppointmentDto.valid().copy(
        date = LocalDate.of(2018, 12, 9),
        startTime = LocalTime.of(3, 2, 1),
        endTime = LocalTime.of(12, 11, 10),
        notes = " ",
      )

      val result = dto.toNDUpdateAppointment(
        existingAppointment,
        String.random(4),
        randomDuration(),
      )

      assertThat(result.notes).isEqualTo(
        """
          |Appointment Date changed from 02/01/2020 to 09/12/2018
          |Appointment Start Time changed from 02:02 to 03:02
          |Appointment End Time changed from 11:11 to 12:11
        """.trimMargin(),
      )
    }
  }

  @Nested
  inner class ValidatedUpdateAppointmentDtoToNDUpdateAppointment {

    @Test
    fun `success with all fields updated`() {
      val priorDeliusVersion = UUID.randomUUID()

      val existingAppointment = AppointmentDto.valid().copy(
        projectCode = "PROJECT1",
        supervisingTeamCode = "TEAM1",
        date = LocalDate.of(2020, 1, 2),
        startTime = LocalTime.of(2, 2, 1),
        endTime = LocalTime.of(11, 11, 10),
        pickUpData = PickUpDataDto.valid().copy(
          time = LocalTime.of(1, 0, 0),
          locationCode = "PICKUP1",
        ),
      )

      val dto = ValidatedAppointment.validUpdateAppointment().copy(
        dto = UpdateAppointmentDto.valid().copy(
          contactOutcomeCode = "OUTCOME2",
          deliusId = 101L,
          deliusVersionToUpdate = priorDeliusVersion,
          date = LocalDate.of(2018, 12, 9),
          startTime = LocalTime.of(3, 2, 1),
          endTime = LocalTime.of(12, 11, 10),
          attendanceData = AttendanceDataDto.valid().copy(
            penaltyMinutes = 105,
            workQuality = AppointmentWorkQualityDto.NOT_APPLICABLE,
            behaviour = AppointmentBehaviourDto.UNSATISFACTORY,
          ),
          supervisorOfficerCode = "WO3736",
          supervisorTeamCode = "TEAM2",
          projectCode = "PROJECT2",
          notes = "The notes",
          alertActive = false,
          sensitive = true,
        ),
        minutesToCredit = Duration.ofMinutes(35),
        contactOutcome = ContactOutcomeEntity.valid().copy(code = "COE1"),
      )

      val result = dto.toNDUpdateAppointment(existingAppointment)

      assertThat(result.version).isEqualTo(priorDeliusVersion)
      assertThat(result.date).isEqualTo(LocalDate.of(2018, 12, 9))
      assertThat(result.startTime).isEqualTo(LocalTime.of(3, 2, 1))
      assertThat(result.endTime).isEqualTo(LocalTime.of(12, 11, 10))
      assertThat(result.outcome!!.code).isEqualTo("COE1")
      assertThat(result.supervisor.code).isEqualTo("WO3736")
      assertThat(result.supervisorTeam.code).isEqualTo("TEAM2")
      assertThat(result.project.code).isEqualTo("PROJECT2")
      assertThat(result.notes).isEqualTo(
        """
          |Appointment Date changed from 02/01/2020 to 09/12/2018
          |Appointment Start Time changed from 02:02 to 03:02
          |Appointment End Time changed from 11:11 to 12:11
          |The notes
        """.trimMargin(),
      )
      assertThat(result.hiVisWorn).isNull()
      assertThat(result.workedIntensively).isNull()
      assertThat(result.penaltyMinutes).isEqualTo(105)
      assertThat(result.minutesCredited).isEqualTo(35)
      assertThat(result.workQuality).isEqualTo(NDAppointmentWorkQuality.NOT_APPLICABLE)
      assertThat(result.behaviour).isEqualTo(NDAppointmentBehaviour.UNSATISFACTORY)
      assertThat(result.alertActive).isFalse
      assertThat(result.sensitive).isTrue
      assertThat(result.pickUp?.time).isEqualTo(LocalTime.of(1, 0, 0))
      assertThat(result.pickUp?.location?.code).isEqualTo("PICKUP1")
    }

    @Test
    fun `success with only mandatory fields`() {
      val priorDeliusVersion = UUID.randomUUID()

      val existingAppointment = AppointmentDto.valid().copy(
        projectCode = "PROJECT1",
        supervisingTeamCode = "TEAM1",
        date = LocalDate.of(2020, 1, 2),
        startTime = LocalTime.of(3, 2, 1),
        endTime = LocalTime.of(12, 11, 10),
        pickUpData = null,
      )

      val dto = ValidatedAppointment.validUpdateAppointment().copy(
        dto = UpdateAppointmentDto.valid().copy(
          deliusId = 101L,
          deliusVersionToUpdate = priorDeliusVersion,
          date = LocalDate.of(2020, 1, 2),
          startTime = LocalTime.of(3, 2, 1),
          endTime = LocalTime.of(12, 11, 10),
          attendanceData = null,
          supervisorOfficerCode = "WO3736",
          supervisorTeamCode = "TEAM2",
          projectCode = "PROJECT2",
          notes = null,
          alertActive = null,
          sensitive = null,
        ),
        minutesToCredit = null,
        contactOutcome = null,
      )

      val result = dto.toNDUpdateAppointment(existingAppointment)

      assertThat(result.version).isEqualTo(priorDeliusVersion)
      assertThat(result.date).isEqualTo(LocalDate.of(2020, 1, 2))
      assertThat(result.startTime).isEqualTo(LocalTime.of(3, 2, 1))
      assertThat(result.endTime).isEqualTo(LocalTime.of(12, 11, 10))
      assertThat(result.outcome).isNull()
      assertThat(result.supervisor.code).isEqualTo("WO3736")
      assertThat(result.supervisorTeam.code).isEqualTo("TEAM2")
      assertThat(result.project.code).isEqualTo("PROJECT2")
      assertThat(result.notes).isNull()
      assertThat(result.hiVisWorn).isNull()
      assertThat(result.workedIntensively).isNull()
      assertThat(result.penaltyMinutes).isNull()
      assertThat(result.minutesCredited).isNull()
      assertThat(result.workQuality).isNull()
      assertThat(result.behaviour).isNull()
      assertThat(result.alertActive).isNull()
      assertThat(result.sensitive).isNull()
      assertThat(result.pickUp).isNull()
    }

    @Test
    fun `if date changes add to note before user provided note`() {
      val existingAppointment = AppointmentDto.valid().copy(
        date = LocalDate.of(2021, 2, 3),
        startTime = LocalTime.of(0, 1),
        endTime = LocalTime.of(12, 45),
      )

      val dto = ValidatedAppointment.validUpdateAppointment().copy(
        dto = UpdateAppointmentDto.valid().copy(
          date = LocalDate.of(2020, 1, 2),
          startTime = LocalTime.of(0, 1),
          endTime = LocalTime.of(12, 45),
          notes = "The user provided notes",
        ),
      )

      val result = dto.toNDUpdateAppointment(existingAppointment)

      assertThat(result.notes).isEqualTo(
        """
          |Appointment Date changed from 03/02/2021 to 02/01/2020
          |The user provided notes
        """.trimMargin(),
      )
    }

    @Test
    fun `if start time changes add to note before user provided note`() {
      val existingAppointment = AppointmentDto.valid().copy(
        date = LocalDate.of(2021, 2, 3),
        startTime = LocalTime.of(1, 2),
        endTime = LocalTime.of(12, 45),
      )

      val dto = ValidatedAppointment.validUpdateAppointment().copy(
        dto = UpdateAppointmentDto.valid().copy(
          date = LocalDate.of(2021, 2, 3),
          startTime = LocalTime.of(0, 1),
          endTime = LocalTime.of(12, 45),
          notes = "The user provided notes",
        ),
      )

      val result = dto.toNDUpdateAppointment(existingAppointment)

      assertThat(result.notes).isEqualTo(
        """
          |Appointment Start Time changed from 01:02 to 00:01
          |The user provided notes
        """.trimMargin(),
      )
    }

    @Test
    fun `if end time changes add to note before user provided note`() {
      val existingAppointment = AppointmentDto.valid().copy(
        date = LocalDate.of(2021, 2, 3),
        startTime = LocalTime.of(1, 2),
        endTime = LocalTime.of(12, 45),
      )

      val dto = ValidatedAppointment.validUpdateAppointment().copy(
        dto = UpdateAppointmentDto.valid().copy(
          date = LocalDate.of(2021, 2, 3),
          startTime = LocalTime.of(1, 2),
          endTime = LocalTime.of(13, 50),
          notes = "The user provided notes",
        ),
      )

      val result = dto.toNDUpdateAppointment(existingAppointment)

      assertThat(result.notes).isEqualTo(
        """
          |Appointment End Time changed from 12:45 to 13:50
          |The user provided notes
        """.trimMargin(),
      )
    }

    @Test
    fun `all date time fields change without user provided note`() {
      val existingAppointment = AppointmentDto.valid().copy(
        date = LocalDate.of(2020, 1, 2),
        startTime = LocalTime.of(2, 2, 1),
        endTime = LocalTime.of(11, 11, 10),
      )

      val dto = ValidatedAppointment.validUpdateAppointment().copy(
        dto = UpdateAppointmentDto.valid().copy(
          date = LocalDate.of(2018, 12, 9),
          startTime = LocalTime.of(3, 2, 1),
          endTime = LocalTime.of(12, 11, 10),
          notes = " ",
        ),
      )

      val result = dto.toNDUpdateAppointment(existingAppointment)

      assertThat(result.notes).isEqualTo(
        """
          |Appointment Date changed from 02/01/2020 to 09/12/2018
          |Appointment Start Time changed from 02:02 to 03:02
          |Appointment End Time changed from 11:11 to 12:11
        """.trimMargin(),
      )
    }
  }

  @Nested
  inner class AppointmentEventEntityToUpdateDomainEventDetail {

    @Test
    fun success() {
      val appointmentEvent = AppointmentEventEntity.valid().copy(
        id = UUID.randomUUID(),
        appointment = AppointmentEntity.valid().copy(
          crn = "CRN123",
          deliusId = 101L,
          deliusEventNumber = 52,
        ),
        startTime = LocalTime.of(3, 2, 1),
        endTime = LocalTime.of(12, 11, 10),
        contactOutcome = ContactOutcomeEntity.valid().copy(code = "COE1"),
        supervisorOfficerCode = "WO3736",
        notes = "The notes",
        hiVisWorn = true,
        workedIntensively = false,
        penaltyMinutes = 105,
        minutesCredited = 55,
        workQuality = WorkQuality.NOT_APPLICABLE,
        behaviour = Behaviour.UNSATISFACTORY,
      )

      val result = appointmentEvent.toAppointmentUpdatedDomainEvent()

      val detail = result.appointment
      assertThat(detail.id).isEqualTo(appointmentEvent.id)
      assertThat(detail.crn).isEqualTo("CRN123")
      assertThat(detail.deliusEventNumber).isEqualTo(52)
      assertThat(detail.appointmentDeliusId).isEqualTo(101L)
      assertThat(detail.startTime).isEqualTo(LocalTime.of(3, 2, 1))
      assertThat(detail.endTime).isEqualTo(LocalTime.of(12, 11, 10))
      assertThat(detail.contactOutcomeCode).isEqualTo("COE1")
      assertThat(detail.supervisorOfficerCode).isEqualTo("WO3736")
      assertThat(detail.notes).isEqualTo("The notes")
      assertThat(detail.hiVisWorn).isTrue
      assertThat(detail.workedIntensively).isFalse
      assertThat(detail.penaltyMinutes).isEqualTo(105)
      assertThat(detail.minutesCredited).isEqualTo(55)
      assertThat(detail.workQuality).isEqualTo(AppointmentWorkQualityDto.NOT_APPLICABLE)
      assertThat(detail.behaviour).isEqualTo(AppointmentBehaviourDto.UNSATISFACTORY)
    }
  }

  @Nested
  inner class AppointmentToDtoMapper {
    @Test
    fun `should map ProjectAppointment to DTO correctly`() {
      val id = 101L
      val communityPaybackId = UUID.randomUUID()
      val version = UUID.randomUUID()
      val projectName = "Community Garden Maintenance"
      val projectCode = "CGM101"
      val projectTypeName = "MAINTENANCE"
      val projectTypeCode = "MAINT"
      val crn = "CRN1"
      val eventNumber = 98
      val contactOutcomeCode = "OUTCOME1"
      val enforcementActionName = "Enforcement action"
      val enforcementActionId = UUID.fromString("123e4567-e89b-12d3-a456-426614174001")
      val supervisingTeam = "Team Lincoln"
      val supervisingTeamCode = "TL01"
      val providerCode = "PC01"
      val pickUpLocationCode = "PICKUP01"
      val pickUpBuildingName = "Building 1"
      val pickUpBuildingNumber = "2"
      val pickUpStreetName = "Street 3"
      val pickUpTownCity = "Town 4"
      val pickUpCounty = "County 5"
      val pickUpPostCode = "NN11 8UU"
      val pickUpTime = LocalTime.of(12, 25)
      val date = LocalDate.of(2025, 9, 1)
      val startTime = LocalTime.of(9, 0)
      val endTime = LocalTime.of(17, 0)
      val penaltyTime = HourMinuteDuration(Duration.ofMinutes(92))
      val supervisorOfficerName = "Supervisor Officer"
      val supervisorOfficerCode = "CRN1"
      val respondBy = LocalDate.of(2025, 10, 1)
      val hiVisWorn = true
      val workedIntensively = false
      val workQuality = NDAppointmentWorkQuality.SATISFACTORY
      val behaviour = NDAppointmentBehaviour.SATISFACTORY
      val notes = "This is a test note"

      val deliusAppointment = NDAppointment(
        lastUpdatedBy = "test-user",
        id = id,
        reference = communityPaybackId,
        version = version,
        project = NDProjectAndLocation(
          name = projectName,
          code = projectCode,
          location = NDAddress.valid(),
        ),
        projectType = NDProjectType(
          name = projectTypeName,
          code = projectTypeCode,
        ),
        case = NDCaseSummary.valid().copy(
          crn = crn,
          currentExclusion = true,
        ),
        event = NDEvent.valid().copy(
          number = eventNumber,
        ),
        team = NDTeam(
          name = supervisingTeam,
          code = supervisingTeamCode,
        ),
        provider = NDProvider(
          name = "not mapped",
          code = providerCode,
        ),
        pickUpData = NDAppointmentPickUp(
          location = NDPickUpLocation(
            code = pickUpLocationCode,
            description = "Pickup location description",
            buildingName = pickUpBuildingName,
            addressNumber = pickUpBuildingNumber,
            streetName = pickUpStreetName,
            townCity = pickUpTownCity,
            county = pickUpCounty,
            postCode = pickUpPostCode,
          ),
          time = pickUpTime,
        ),
        date = date,
        startTime = startTime,
        endTime = endTime,
        penaltyHours = penaltyTime,
        minutesCredited = 25L,
        supervisor = NDAppointmentSupervisor(
          code = supervisorOfficerCode,
          name = NDName.valid().copy(forename = "Supervisor", surname = "Officer"),
        ),
        outcome = NDContactOutcome.valid().copy(code = "OUTCOME1"),
        enforcementAction = NDEnforcementAction.valid().copy(
          code = "ENFORCE1",
          respondBy = respondBy,
        ),
        hiVisWorn = hiVisWorn,
        workedIntensively = workedIntensively,
        workQuality = workQuality,
        behaviour = behaviour,
        notes = notes,
        sensitive = false,
        alertActive = true,
      )

      val appointmentEntity = AppointmentEntity.valid()

      every { contactOutcomeEntityRepository.findByCode("OUTCOME1") } returns ContactOutcomeEntity.valid().copy(code = contactOutcomeCode, attended = true)
      every { enforcementActionEntityRepository.findByCode("ENFORCE1") } returns EnforcementActionEntity.valid().copy(id = enforcementActionId, name = enforcementActionName)

      val result = service.toDto(deliusAppointment, appointmentEntity, ProjectTypeEntity.valid(), emptyList())

      assertThat(result.id).isEqualTo(id)
      assertThat(result.lastUpdatedBy).isEqualTo(deliusAppointment.lastUpdatedBy)
      assertThat(result.communityPaybackId).isEqualTo(communityPaybackId)
      assertThat(result.version).isEqualTo(version)
      assertThat(result.projectName).isEqualTo(projectName)
      assertThat(result.projectCode).isEqualTo(projectCode)
      assertThat(result.date).isEqualTo(date)
      assertThat(result.minutesCredited).isEqualTo(25L)
      assertThat(result.supervisingTeam).isEqualTo(supervisingTeam)
      assertThat(result.supervisingTeamCode).isEqualTo(supervisingTeamCode)
      assertThat(result.providerCode).isEqualTo(providerCode)

      val pickUpData = result.pickUpData!!
      assertThat(pickUpData.location!!.buildingName).isEqualTo(pickUpBuildingName)
      assertThat(pickUpData.location.buildingNumber).isEqualTo(pickUpBuildingNumber)
      assertThat(pickUpData.location.streetName).isEqualTo(pickUpStreetName)
      assertThat(pickUpData.location.townCity).isEqualTo(pickUpTownCity)
      assertThat(pickUpData.location.county).isEqualTo(pickUpCounty)
      assertThat(pickUpData.location.postCode).isEqualTo(pickUpPostCode)
      assertThat(pickUpData.locationCode).isEqualTo(pickUpLocationCode)
      assertThat(pickUpData.locationDescription).isEqualTo("Pickup location description")
      assertThat(pickUpData.time).isEqualTo(pickUpTime)

      assertThat(result.contactOutcomeCode).isEqualTo(contactOutcomeCode)

      assertThat(result.attendanceData?.penaltyTime).isEqualTo(HourMinuteDuration(Duration.ofMinutes(92)))
      assertThat(result.attendanceData?.penaltyMinutes).isEqualTo(92)
      assertThat(result.attendanceData?.behaviour).isEqualTo(AppointmentBehaviourDto.SATISFACTORY)
      assertThat(result.attendanceData?.workQuality).isEqualTo(AppointmentWorkQualityDto.SATISFACTORY)
      assertThat(result.attendanceData?.hiVisWorn).isEqualTo(hiVisWorn)
      assertThat(result.enforcementData?.enforcementActionName).isEqualTo(enforcementActionName)
      assertThat(result.enforcementData?.enforcementActionId).isEqualTo(enforcementActionId)
      assertThat(result.enforcementData?.respondBy).isEqualTo(respondBy)

      assertThat(result.supervisorOfficerName).isEqualTo(supervisorOfficerName)
      assertThat(result.supervisorOfficerCode).isEqualTo(supervisorOfficerCode)
      assertThat(result.notes).isEqualTo(notes)

      assertThat(result.offender.crn).isEqualTo(crn)
      assertThat(result.offender).isInstanceOf(OffenderDto.OffenderLimitedDto::class.java)

      assertThat(result.deliusEventNumber).isEqualTo(98)

      assertThat(result.sensitive).isFalse
      assertThat(result.alertActive).isTrue
    }

    @Test
    fun `Populate attendance data if corresponding outcome is for attendance`() {
      val projectAppointment = NDAppointment.valid().copy(
        outcome = NDContactOutcome.valid().copy(code = "OUTCOME1"),
        enforcementAction = NDEnforcementAction.valid().copy(code = "ENFORCE1"),
      )

      every { contactOutcomeEntityRepository.findByCode("OUTCOME1") } returns ContactOutcomeEntity.valid().copy(attended = true)
      every { enforcementActionEntityRepository.findByCode("ENFORCE1") } returns EnforcementActionEntity.valid()

      val result = service.toDto(projectAppointment, AppointmentEntity.valid(), ProjectTypeEntity.valid(), emptyList())

      assertThat(result.attendanceData).isNotNull()
    }

    @Test
    fun `Don't populate attendance data if corresponding outcome is not for attendance`() {
      val projectAppointment = NDAppointment.valid().copy(
        outcome = NDContactOutcome.valid().copy(code = "OUTCOME1"),
        enforcementAction = NDEnforcementAction.valid().copy(code = "ENFORCE1"),
      )

      every { contactOutcomeEntityRepository.findByCode("OUTCOME1") } returns ContactOutcomeEntity.valid().copy(attended = false)
      every { enforcementActionEntityRepository.findByCode("ENFORCE1") } returns EnforcementActionEntity.valid()

      val result = service.toDto(projectAppointment, AppointmentEntity.valid(), ProjectTypeEntity.valid(), emptyList())

      assertThat(result.attendanceData).isNull()
    }

    @Test
    fun `should gracefully handle unknown outcome codes`() {
      val projectAppointment = NDAppointment.valid().copy(
        outcome = NDContactOutcome.valid().copy(code = "UNKNOWN"),
        enforcementAction = NDEnforcementAction.valid().copy(code = "ENFORCE1"),
      )

      every { contactOutcomeEntityRepository.findByCode("UNKNOWN") } returns null
      every { enforcementActionEntityRepository.findByCode("ENFORCE1") } returns EnforcementActionEntity.valid()

      val result = service.toDto(projectAppointment, AppointmentEntity.valid(), ProjectTypeEntity.valid(), emptyList())

      assertThat(result.contactOutcomeCode).isEqualTo("UNKNOWN")
      assertThat(result.attendanceData).isNull()
    }

    @Test
    fun `Community Payback ID should use Delius reference when available`() {
      val expectedCommunityPaybackId = UUID.randomUUID()
      val deliusAppointment = NDAppointment.valid().copy(reference = expectedCommunityPaybackId)
      val appointmentEntity = AppointmentEntity.valid().copy(id = UUID.randomUUID())

      val result = service.toDto(deliusAppointment, appointmentEntity, ProjectTypeEntity.valid(), emptyList())

      assertThat(result.communityPaybackId).isEqualTo(expectedCommunityPaybackId)
    }

    @Test
    fun `Community Payback ID should fallback to appointment entity ID if Delius appointment does not have a reference`() {
      val expectedCommunityPaybackId = UUID.randomUUID()
      val deliusAppointment = NDAppointment.valid().copy(reference = null)
      val appointmentEntity = AppointmentEntity.valid().copy(id = expectedCommunityPaybackId)

      val result = service.toDto(deliusAppointment, appointmentEntity, ProjectTypeEntity.valid(), emptyList())

      assertThat(result.communityPaybackId).isEqualTo(expectedCommunityPaybackId)
    }

    @Test
    fun `Community Payback ID should be null if Delius appointment does not have a reference and appointment entity is null`() {
      val deliusAppointment = NDAppointment.valid().copy(reference = null)

      val result = service.toDto(deliusAppointment, null, ProjectTypeEntity.valid(), emptyList())

      assertThat(result.communityPaybackId).isNull()
    }

    @Test
    fun `Maps adjustments when provided`() {
      val deliusAppointment = NDAppointment.valid()
      val adjustmentId = UUID.randomUUID()
      val adjustments = listOf(
        NDAdjustment.valid().copy(reference = adjustmentId),
      )

      val result = service.toDto(deliusAppointment, null, ProjectTypeEntity.valid(), adjustments)

      assertThat(result.adjustments).hasSize(1)
      assertThat(result.adjustments[0].id).isEqualTo(adjustmentId)
    }
  }

  @Nested
  inner class ProjectAppointmentSummaryToDto {

    @Test
    fun success() {
      every { contactOutcomeEntityRepository.findByCode("OUTCOME1") } returns ContactOutcomeEntity.valid().copy(name = "The outcome", displayName = null)

      val result = service.toSummaryDto(
        appointmentSummary = NDAppointmentSummary(
          lastUpdatedBy = "test-user",
          id = 1L,
          case = NDCaseSummary.valid().copy(crn = "CRN1"),
          outcome = NDContactOutcome.valid().copy(code = "OUTCOME1"),
          requirementProgress = NDRequirementProgress(
            requiredMinutes = 520,
            adjustments = 40,
            completedMinutes = 30,
          ),
          date = LocalDate.of(2025, 9, 1),
          startTime = LocalTime.of(10, 0),
          endTime = LocalTime.of(11, 0),
          minutesCredited = 576,
          daysOverdue = 0,
          project = NDProjectAppointmentSummary(
            name = "PROJ1",
            code = "P1",
            NDCodeDescription(description = "PROJECTYPE1", code = "PT1"),
          ),
          notes = "The notes",
          eventNumber = 1,
        ),
        adjustments = emptyList(),
      )

      assertThat(result.lastUpdatedBy).isEqualTo("test-user")
      assertThat(result.id).isEqualTo(1L)
      assertThat(result.contactOutcome?.name).isEqualTo("The outcome")
      assertThat(result.offender).isNotNull
      assertThat(result.requirementMinutes).isEqualTo(520)
      assertThat(result.adjustmentMinutes).isEqualTo(40)
      assertThat(result.completedMinutes).isEqualTo(30)
      assertThat(result.date).isEqualTo(LocalDate.of(2025, 9, 1))
      assertThat(result.startTime).isEqualTo(LocalTime.of(10, 0))
      assertThat(result.endTime).isEqualTo(LocalTime.of(11, 0))
      assertThat(result.minutesCredited).isEqualTo(576)
      assertThat(result.projectName).isEqualTo("PROJ1")
      assertThat(result.projectCode).isEqualTo("P1")
      assertThat(result.projectTypeName).isEqualTo("PROJECTYPE1")
      assertThat(result.projectTypeCode).isEqualTo("PT1")
      assertThat(result.notes).isEqualTo("The notes")
    }

    @Test
    fun `should gracefully handle unknown outcome codes`() {
      val projectAppointment = NDAppointmentSummary.valid().copy(
        outcome = NDContactOutcome.valid().copy(code = "UNKNOWN"),
      )

      every { contactOutcomeEntityRepository.findByCode("UNKNOWN") } returns null

      val result = service.toSummaryDto(projectAppointment, emptyList())

      assertThat(result.contactOutcome).isNotNull
      assertThat(result.contactOutcome!!.id).isEqualTo(UUID(0L, 0L))
      assertThat(result.contactOutcome.code).isEqualTo("UNKNOWN")
    }

    @Test
    fun `Maps adjustments when provided`() {
      val deliusAppointment = NDAppointmentSummary.valid()
      val adjustmentId = UUID.randomUUID()
      val adjustments = listOf(
        NDAdjustment.valid().copy(reference = adjustmentId),
      )

      val result = service.toSummaryDto(deliusAppointment, adjustments)

      assertThat(result.adjustments).hasSize(1)
      assertThat(result.adjustments[0].id).isEqualTo(adjustmentId)
    }
  }

  @Nested
  inner class CreateAppointmentDtoToAppointmentEntity {

    @Test
    fun success() {
      val communityPaybackId = UUID.randomUUID()
      val projectType = ProjectTypeEntity.valid()
      val result = CreateAppointmentDto.valid().copy(
        crn = "CRN777",
        deliusEventNumber = 90,
        date = LocalDate.of(2009, 8, 7),
      ).toAppointmentEntity(
        id = communityPaybackId,
        deliusAppointmentId = 91283,
        providerCode = "PROV1",
        firstName = "Some",
        lastName = "Name",
        projectType = projectType,
      )

      assertThat(result.id).isEqualTo(communityPaybackId)
      assertThat(result.deliusId).isEqualTo(91283)
      assertThat(result.crn).isEqualTo("CRN777")
      assertThat(result.deliusEventNumber).isEqualTo(90)
      assertThat(result.createdByCommunityPayback).isEqualTo(true)
      assertThat(result.date).isEqualTo(LocalDate.of(2009, 8, 7))
      assertThat(result.providerCode).isEqualTo("PROV1")
      assertThat(result.firstName).isEqualTo("Some")
      assertThat(result.lastName).isEqualTo("Name")
      assertThat(result.projectType).isEqualTo(projectType)
    }
  }

  @Nested
  inner class AppointmentDtoToAppointmentEntity {

    @Test
    fun `was created in NDelius`() {
      val result = AppointmentDto.valid().copy(
        id = 9090,
        communityPaybackId = null,
        offender = OffenderDto.validFull().copy(crn = "CRN777"),
        deliusEventNumber = 90,
        date = LocalDate.of(2009, 8, 7),
        providerCode = "PROV1",
      ).toAppointmentEntity(null, null, null)

      assertThat(result.id).isNotNull
      assertThat(result.deliusId).isEqualTo(9090)
      assertThat(result.crn).isEqualTo("CRN777")
      assertThat(result.deliusEventNumber).isEqualTo(90)
      assertThat(result.createdByCommunityPayback).isEqualTo(false)
      assertThat(result.date).isEqualTo(LocalDate.of(2009, 8, 7))
      assertThat(result.providerCode).isEqualTo("PROV1")
    }

    @Test
    fun `was created in Community Payback`() {
      val communityPaybackId = UUID.randomUUID()
      val result = AppointmentDto.valid().copy(
        id = 9090,
        communityPaybackId = communityPaybackId,
        offender = OffenderDto.validFull().copy(crn = "CRN777"),
        deliusEventNumber = 90,
        date = LocalDate.of(2009, 8, 7),
        providerCode = "PROV1",
      ).toAppointmentEntity(null, null, null)

      assertThat(result.id).isEqualTo(communityPaybackId)
      assertThat(result.deliusId).isEqualTo(9090)
      assertThat(result.crn).isEqualTo("CRN777")
      assertThat(result.deliusEventNumber).isEqualTo(90)
      assertThat(result.createdByCommunityPayback).isEqualTo(true)
      assertThat(result.date).isEqualTo(LocalDate.of(2009, 8, 7))
      assertThat(result.providerCode).isEqualTo("PROV1")
    }

    @Test
    fun `includes provided first name, last name, and project type`() {
      val firstName = String.random(8)
      val lastName = String.random(8)
      val projectType = ProjectTypeEntity.valid()
      val result = AppointmentDto.valid().toAppointmentEntity(firstName, lastName, projectType)

      assertThat(result.firstName).isEqualTo(firstName)
      assertThat(result.lastName).isEqualTo(lastName)
      assertThat(result.projectType).isEqualTo(projectType)
    }
  }

  @Nested
  inner class WorkQualityFromDto {
    @ParameterizedTest
    @CsvSource(
      "EXCELLENT,EXCELLENT",
      "GOOD,GOOD",
      "NOT_APPLICABLE,NOT_APPLICABLE",
      "POOR,POOR",
      "SATISFACTORY,SATISFACTORY",
      "UNSATISFACTORY,UNSATISFACTORY",
    )
    fun `all values mapped correctly`(
      sourceValue: AppointmentWorkQualityDto,
      expectedValue: WorkQuality,
    ) {
      assertThat(WorkQuality.fromDto(sourceValue)).isEqualTo(expectedValue)
    }
  }

  @Nested
  inner class BehaviourFromDto {
    @ParameterizedTest
    @CsvSource(
      "EXCELLENT,EXCELLENT",
      "GOOD,GOOD",
      "NOT_APPLICABLE,NOT_APPLICABLE",
      "POOR,POOR",
      "SATISFACTORY,SATISFACTORY",
      "UNSATISFACTORY,UNSATISFACTORY",
    )
    fun `all values mapped correctly`(
      sourceValue: AppointmentBehaviourDto,
      expectedValue: Behaviour,
    ) {
      assertThat(Behaviour.fromDto(sourceValue)).isEqualTo(expectedValue)
    }
  }

  @Nested
  inner class NDCreatedAppointmentToDto {
    @Test
    fun success() {
      val createdAppointment = NDCreatedAppointment.valid()

      val result = createdAppointment.toDto()

      assertThat(result.id).isEqualTo(createdAppointment.reference)
      assertThat(result.deliusId).isEqualTo(createdAppointment.id)
    }
  }
}
