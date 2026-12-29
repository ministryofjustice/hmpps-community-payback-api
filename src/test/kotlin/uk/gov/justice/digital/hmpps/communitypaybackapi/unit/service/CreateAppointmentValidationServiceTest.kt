package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service

import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.FindResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.HourMinuteDuration
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationBehaviour
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationBehaviour.RuleChecking
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationBehaviour.WarningTreatment
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResultItem
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AttendanceDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PickUpLocationDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectAvailabilityDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectTypeGroupDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.SchedulingDayOfWeekDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentValidationService.AppointmentValidationContext
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.CreateAppointmentValidationService
import uk.gov.justice.digital.hmpps.communitypaybackapi.unit.common.validation.hasErrors
import uk.gov.justice.digital.hmpps.communitypaybackapi.unit.common.validation.hasNoErrors
import uk.gov.justice.digital.hmpps.communitypaybackapi.unit.common.validation.hasNoWarnings
import uk.gov.justice.digital.hmpps.communitypaybackapi.unit.common.validation.hasWarnings
import java.time.DayOfWeek
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime

@ExtendWith(MockKExtension::class)
class CreateAppointmentValidationServiceTest {

  @MockK
  lateinit var validationBehaviour: ValidationBehaviour

  @InjectMockKs
  lateinit var service: CreateAppointmentValidationService

  companion object {
    const val CRN = "CRN123"
    const val EVENT_NUMBER = 1234321
    const val OUTCOME_CODE = "OUTCOME1"
    const val PICK_UP_LOCATION_CODE = "PICKUP1"
    const val PROJECT_CODE = "PROJ123"
    const val PROVIDER_CODE = "PROV1"
    const val TEAM_CODE = "TEAM1"
  }

  val baselineCreate = CreateAppointmentDto.valid().copy(
    crn = CRN,
    date = LocalDate.of(2025, 1, 1),
    deliusEventNumber = EVENT_NUMBER,
    projectCode = PROJECT_CODE,
    contactOutcomeCode = OUTCOME_CODE,
    startTime = LocalTime.MIN,
    endTime = LocalTime.MAX,
    pickUpLocationCode = PICK_UP_LOCATION_CODE,
  )
  val baselineOutcome = ContactOutcomeEntity.valid().copy(code = OUTCOME_CODE)
  val baselinePickUpLocation = PickUpLocationDto.valid()
  val baselineProject = ProjectDto.valid().copy(
    actualEndDateExclusive = null,
    availability = SchedulingDayOfWeekDto.entries.map { dayOfWeek ->
      ProjectAvailabilityDto.valid().copy(dayOfWeek = dayOfWeek)
    },
    projectType = ProjectTypeDto.valid().copy(group = ProjectTypeGroupDto.INDIVIDUAL),
    providerCode = PROVIDER_CODE,
    teamCode = TEAM_CODE,
  )
  val baselineUnpaidWorkDetails = UnpaidWorkDetailsDto.valid().copy(
    eventNumber = EVENT_NUMBER,
    sentenceDate = baselineCreate.date,
    requiredMinutes = 3600,
    completedMinutes = 1200,
    completedEteMinutes = 1200,
    adjustments = 0,
  )
  val baselineCtx = AppointmentValidationContext.Create(
    project = baselineProject,
    contactOutcome = FindResult.Found(baselineOutcome),
    pickUpLocation = FindResult.Found(baselinePickUpLocation),
    unpaidWorkDetails = baselineUnpaidWorkDetails,
    timeToCredit = Duration.ofMinutes(60),
  )

  @BeforeEach
  fun setupBaselineMockResponses() {
    every { validationBehaviour.ruleChecking } returns RuleChecking.CheckAllRules
    every { validationBehaviour.warningTreatment } returns WarningTreatment.TreatAsSuccess
  }

  @Nested
  inner class Success {
    @Test
    fun `baseline request passes`() {
      val result = service.validate(baselineCreate, baselineCtx)

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }
  }

  @Nested
  inner class Date {

    @Test
    fun `ok if date is before project end date`() {
      val result = service.validate(
        baselineCreate.copy(
          date = LocalDate.of(2030, 5, 3),
        ),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `has error if date is on project end date`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          "$.date",
          "APPOINTMENT_DATE_IS_NOT_BEFORE_END_OF_PROJECT",
          mapOf(
            "date" to LocalDate.of(2030, 5, 4),
            "projectEndDateExclusive" to LocalDate.of(2030, 5, 4),
          ),
        ),
      )

      val result = service.validate(
        baselineCreate.copy(
          date = LocalDate.of(2030, 5, 4),
        ),
        baselineCtx.copy(
          project = baselineProject.copy(
            actualEndDateExclusive = LocalDate.of(2030, 5, 4),
          ),
        ),
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `has error if date is after project end date`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          "$.date",
          "APPOINTMENT_DATE_IS_NOT_BEFORE_END_OF_PROJECT",
          mapOf(
            "date" to LocalDate.of(2030, 5, 5),
            "projectEndDateExclusive" to LocalDate.of(2030, 5, 4),
          ),
        ),
      )

      val result = service.validate(
        baselineCreate.copy(
          date = LocalDate.of(2030, 5, 5),
        ),
        baselineCtx.copy(
          project = baselineProject.copy(
            actualEndDateExclusive = LocalDate.of(2030, 5, 4),
          ),
        ),
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `has error if date is before sentencing date`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          "$.date",
          "APPOINTMENT_DATE_IS_BEFORE_SENTENCE_DATE",
          mapOf(
            "date" to LocalDate.of(2025, 1, 1),
            "sentenceDate" to LocalDate.of(2025, 1, 2),
          ),
        ),
      )

      val result = service.validate(
        baselineCreate.copy(
          date = LocalDate.of(2025, 1, 1),
        ),
        baselineCtx.copy(
          unpaidWorkDetails = baselineUnpaidWorkDetails.copy(
            sentenceDate = LocalDate.of(2025, 1, 2),
          ),
        ),
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }
  }

  @Nested
  inner class Availability {

    @Test
    fun `has error if project isn't available on requested day of week`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          "$.date",
          "PROJECT_NOT_AVAILABLE_ON_REQUESTED_DAY_OF_WEEK",
          mapOf(
            "requestedDayOfWeek" to DayOfWeek.WEDNESDAY,
            "availableDays" to listOf(DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.THURSDAY, DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY),
          ),
        ),
      )

      val result = service.validate(
        baselineCreate.copy(
          // Wednesday
          date = LocalDate.of(2026, 2, 25),
        ),
        baselineCtx.copy(
          project = baselineProject.copy(
            availability = SchedulingDayOfWeekDto.entries.filter { it != SchedulingDayOfWeekDto.WEDNESDAY }.map { dayOfWeek ->
              ProjectAvailabilityDto.valid().copy(dayOfWeek = dayOfWeek)
            },
          ),
        ),
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }
  }

  @Nested
  inner class ContactOutcome {

    @Test
    fun `has error when contact outcome not found`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          "$.contactOutcomeCode",
          "UNKNOWN_CONTACT_OUTCOME",
          mapOf(
            "code" to OUTCOME_CODE,
          ),
        ),
      )

      val result = service.validate(
        baselineCreate,
        baselineCtx.copy(
          contactOutcome = FindResult.Unknown(),
        ),
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if appointment ended in the past, an outcome is mandatory`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          "$.contactOutcomeCode",
          "PAST_APPOINTMENT_REQUIRES_CONTACT_OUTCOME",
          mapOf(),
        ),
      )

      val result = service.validate(
        baselineCreate.copy(
          date = LocalDate.now(),
          startTime = LocalTime.now().minusMinutes(2),
          endTime = LocalTime.now().minusMinutes(1),
          contactOutcomeCode = null,
        ),
        baselineCtx.copy(
          contactOutcome = FindResult.None(),
        ),
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if appointment is current or in the past, attendance outcome can be recorded`() {
      val result = service.validate(
        baselineCreate.copy(
          date = LocalDate.now(),
          startTime = LocalTime.now().minusMinutes(1),
        ),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if appointment is current or in the past, enforceable outcome can be recorded`() {
      val result = service.validate(
        baselineCreate.copy(
          date = LocalDate.now(),
          startTime = LocalTime.now().minusMinutes(1),
        ),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if appointment is current or in the past, non enforceable outcome can be recorded`() {
      val result = service.validate(
        baselineCreate.copy(
          date = LocalDate.now(),
          startTime = LocalTime.now().minusMinutes(1),
        ),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if appointment is in future, attendance outcome can't be recorded`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          "$.contactOutcomeCode",
          "FUTURE_APPOINTMENT_ONLY_ALLOWS_ACCEPTABLE_ABSENCE_OUTCOMES",
          mapOf(),
        ),
      )

      val result = service.validate(
        baselineCreate.copy(
          date = LocalDate.now().plusDays(1),
          startTime = LocalTime.NOON,
        ),
        baselineCtx.copy(
          contactOutcome = FindResult.Found(baselineOutcome.copy(attended = true, enforceable = false)),
        ),
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if appointment is in future, enforceable outcome can't be recorded`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          "$.contactOutcomeCode",
          "FUTURE_APPOINTMENT_ONLY_ALLOWS_ACCEPTABLE_ABSENCE_OUTCOMES",
          mapOf(),
        ),
      )

      val result = service.validate(
        baselineCreate.copy(
          date = LocalDate.now().plusDays(1),
          startTime = LocalTime.NOON,
        ),
        baselineCtx.copy(
          contactOutcome = FindResult.Found(baselineOutcome.copy(attended = false, enforceable = true)),
        ),
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if appointment is in future, non-enforceable absence can be recorded`() {
      val result = service.validate(
        baselineCreate.copy(
          date = LocalDate.now().plusDays(1),
          startTime = LocalTime.NOON,
        ),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if outcome attended is false, attendance data isn't required`() {
      val result = service.validate(
        baselineCreate.copy(date = LocalDate.now()),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if outcome attended is true and attendance data isn't provided, has error`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          "$.attendanceData",
          "ATTENDED_CONTACT_OUTCOME_REQUIRES_ATTENDANCE_DATA",
          mapOf(),
        ),
      )

      val result = service.validate(
        baselineCreate.copy(
          date = LocalDate.now(),
          attendanceData = null,
        ),
        baselineCtx.copy(
          contactOutcome = FindResult.Found(baselineOutcome.copy(attended = true, enforceable = false)),
        ),
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if outcome attended is true and attendance data is provided, is success`() {
      val result = service.validate(
        baselineCreate.copy(
          date = LocalDate.now(),
          attendanceData = AttendanceDataDto.valid(),
        ),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }
  }

  @Nested
  inner class StartAndEndTime {

    @Test
    fun `if end time same as start time, has error`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          "$.endTime",
          "END_TIME_NOT_AFTER_START_TIME",
          mapOf(
            "startTime" to LocalTime.of(10, 0),
            "endTime" to LocalTime.of(10, 0),
          ),
        ),
      )

      val result = service.validate(
        baselineCreate.copy(
          startTime = LocalTime.of(10, 0),
          endTime = LocalTime.of(10, 0),
        ),
        baselineCtx,
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if end time after start time, do nothing`() {
      val result = service.validate(
        baselineCreate.copy(
          startTime = LocalTime.of(10, 0),
          endTime = LocalTime.of(10, 1),
        ),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if end time before start time, has error`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          "$.endTime",
          "END_TIME_NOT_AFTER_START_TIME",
          mapOf(
            "startTime" to LocalTime.of(10, 1),
            "endTime" to LocalTime.of(10, 0),
          ),
        ),
      )

      val result = service.validate(
        baselineCreate.copy(
          startTime = LocalTime.of(10, 1),
          endTime = LocalTime.of(10, 0),
        ),
        baselineCtx,
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }
  }

  @Nested
  inner class PenaltyMinutesDuration {

    @Test
    fun `if no penalty minutes, do nothing`() {
      val result = service.validate(
        baselineCreate.copy(
          attendanceData = AttendanceDataDto.valid().copy(
            penaltyMinutes = null,
            penaltyTime = null,
          ),
        ),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if penalty time is less than duration, do nothing`() {
      val result = service.validate(
        baselineCreate.copy(
          startTime = LocalTime.of(10, 0),
          endTime = LocalTime.of(16, 35),
          attendanceData = AttendanceDataDto.valid().copy(
            penaltyMinutes = null,
            penaltyTime = HourMinuteDuration(Duration.ofHours(6).plusMinutes(30)),
          ),
        ),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if penalty minutes is less than duration, do nothing`() {
      val result = service.validate(
        baselineCreate.copy(
          startTime = LocalTime.of(10, 0),
          endTime = LocalTime.of(16, 35),
          attendanceData = AttendanceDataDto.valid().copy(
            penaltyMinutes = 390,
            penaltyTime = null,
          ),
        ),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if penalty time is same as duration, do nothing`() {
      val result = service.validate(
        baselineCreate.copy(
          startTime = LocalTime.of(10, 0),
          endTime = LocalTime.of(16, 35),
          attendanceData = AttendanceDataDto.valid().copy(
            penaltyMinutes = null,
            penaltyTime = HourMinuteDuration(Duration.ofHours(6).plusMinutes(35)),
          ),
        ),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if penalty minutes is same as duration, do nothing`() {
      val result = service.validate(
        baselineCreate.copy(
          startTime = LocalTime.of(10, 0),
          endTime = LocalTime.of(16, 35),
          attendanceData = AttendanceDataDto.valid().copy(
            penaltyMinutes = 395,
            penaltyTime = HourMinuteDuration(Duration.ofHours(6).plusMinutes(35)),
          ),
        ),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if penalty time is greater than as duration, has error`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          "$.penaltyMinutes",
          "PENALTY_DURATION_EXCEEDS_APPOINTMENT_DURATION",
          mapOf(
            "penaltyDuration" to Duration.ofHours(6).plusMinutes(36),
            "appointmentDuration" to Duration.ofHours(6).plusMinutes(35),
          ),
        ),
      )

      val result = service.validate(
        baselineCreate.copy(
          startTime = LocalTime.of(10, 0),
          endTime = LocalTime.of(16, 35),
          attendanceData = AttendanceDataDto.valid().copy(
            penaltyMinutes = null,
            penaltyTime = HourMinuteDuration(Duration.ofHours(6).plusMinutes(36)),
          ),
        ),
        baselineCtx,
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `if penalty minutes is greater than as duration, has error`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          "$.penaltyMinutes",
          "PENALTY_DURATION_EXCEEDS_APPOINTMENT_DURATION",
          mapOf(
            "penaltyDuration" to Duration.ofHours(6).plusMinutes(36),
            "appointmentDuration" to Duration.ofHours(6).plusMinutes(35),
          ),
        ),
      )

      val result = service.validate(
        baselineCreate.copy(
          startTime = LocalTime.of(10, 0),
          endTime = LocalTime.of(16, 35),
          attendanceData = AttendanceDataDto.valid().copy(
            penaltyMinutes = 396,
            penaltyTime = HourMinuteDuration(Duration.ofMinutes(5)),
          ),
        ),
        baselineCtx,
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }
  }

  @Nested
  inner class Notes {

    @Test
    fun `null notes is accepted`() {
      val result = service.validate(
        baselineCreate.copy(notes = null),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `empty notes is accepted`() {
      val result = service.validate(
        baselineCreate.copy(notes = ""),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `notes length 4000 is accepted`() {
      val notes = "a".repeat(4000)
      val result = service.validate(
        baselineCreate.copy(notes = notes),
        baselineCtx,
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `notes length 4001 has error`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          "$.notes",
          "NOTES_TOO_LONG",
          mapOf(
            "length" to 4001,
            "maxLength" to 4000,
          ),
        ),
      )

      val notes = "a".repeat(4001)
      val result = service.validate(
        baselineCreate.copy(notes = notes),
        baselineCtx,
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }
  }

  @Nested
  inner class EteAllowanceRemaining {

    val eteProject = baselineProject.copy(
      projectType = ProjectTypeDto.valid().copy(
        group = ProjectTypeGroupDto.ETE,
      ),
    )

    val notEteProject = baselineProject.copy(
      projectType = ProjectTypeDto.valid().copy(
        group = ProjectTypeGroupDto.INDIVIDUAL,
      ),
    )

    @Test
    fun `Not ETE project, ignore remaining ETE allowance`() {
      val result = service.validate(
        baselineCreate,
        baselineCtx.copy(
          project = notEteProject,
        ),
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `ETE project with sufficient remaining ETE allowance for appointment`() {
      val result = service.validate(
        baselineCreate,
        baselineCtx.copy(
          project = eteProject,
          unpaidWorkDetails = baselineUnpaidWorkDetails.copy(
            remainingEteMinutes = 60,
          ),
        ),
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasNoWarnings()
    }

    @Test
    fun `ETE project with insufficient remaining ETE allowance for appointment, has error`() {
      val expectedErrors = listOf(
        ValidationResultItem(
          """$..["startTime", "endTime", "penaltyMinutes"]""",
          "CREDITED_ETE_TIME_EXCEEDS_REMAINING_ETE_TIME",
          mapOf(
            "timeToCredit" to Duration.ofMinutes(61),
            "remainingEteTime" to Duration.ofMinutes(60),
          ),
        ),
      )

      val result = service.validate(
        baselineCreate,
        baselineCtx.copy(
          project = eteProject,
          unpaidWorkDetails = baselineUnpaidWorkDetails.copy(
            remainingEteMinutes = 60,
          ),
          timeToCredit = Duration.ofMinutes(61),
        ),
      )

      assertThat(result).hasErrors(expectedErrors)
      assertThat(result).hasNoWarnings()
    }
  }

  @Nested
  inner class MinutesToCredit {
    @Test
    fun `has warning when time credited is more than total required time`() {
      val expectedWarnings = listOf(
        ValidationResultItem(
          """$..["startTime", "endTime", "penaltyMinutes"]""",
          "CREDITED_TIME_EXCEEDS_REMAINING_REQUIREMENT_TIME",
          mapOf(
            "timeToCredit" to Duration.ofMinutes(61),
            "remainingRequirementTime" to Duration.ofMinutes(60),
          ),
        ),
      )

      val result = service.validate(
        baselineCreate,
        baselineCtx.copy(
          unpaidWorkDetails = baselineUnpaidWorkDetails.copy(
            requiredMinutes = 60,
            completedMinutes = 0,
            completedEteMinutes = 0,
            adjustments = 0,
          ),
          timeToCredit = Duration.ofMinutes(61),
        ),
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasWarnings(expectedWarnings)
    }

    @Test
    fun `has warning when time credited is more than remaining required time`() {
      val expectedWarnings = listOf(
        ValidationResultItem(
          """$..["startTime", "endTime", "penaltyMinutes"]""",
          "CREDITED_TIME_EXCEEDS_REMAINING_REQUIREMENT_TIME",
          mapOf(
            "timeToCredit" to Duration.ofMinutes(61),
            "remainingRequirementTime" to Duration.ofMinutes(60),
          ),
        ),
      )

      val result = service.validate(
        baselineCreate,
        baselineCtx.copy(
          unpaidWorkDetails = baselineUnpaidWorkDetails.copy(
            requiredMinutes = 120,
            completedMinutes = 60,
            completedEteMinutes = 0,
            adjustments = 0,
          ),
          timeToCredit = Duration.ofMinutes(61),
        ),
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasWarnings(expectedWarnings)
    }

    @Test
    fun `has warning when time credited is more than remaining required time (including adjustments)`() {
      val expectedWarnings = listOf(
        ValidationResultItem(
          """$..["startTime", "endTime", "penaltyMinutes"]""",
          "CREDITED_TIME_EXCEEDS_REMAINING_REQUIREMENT_TIME",
          mapOf(
            "timeToCredit" to Duration.ofMinutes(61),
            "remainingRequirementTime" to Duration.ofMinutes(60),
          ),
        ),
      )

      val result = service.validate(
        baselineCreate,
        baselineCtx.copy(
          unpaidWorkDetails = baselineUnpaidWorkDetails.copy(
            requiredMinutes = 180,
            completedMinutes = 60,
            completedEteMinutes = 0,
            adjustments = -60,
          ),
          timeToCredit = Duration.ofMinutes(61),
        ),
      )

      assertThat(result).hasNoErrors()
      assertThat(result).hasWarnings(expectedWarnings)
    }
  }
}
