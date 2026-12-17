package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service

import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.junit5.MockKExtension
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationBehaviour
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResultItem
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAdjustmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentReasonEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AdjustmentValidationService
import uk.gov.justice.digital.hmpps.communitypaybackapi.unit.common.validation.hasError
import uk.gov.justice.digital.hmpps.communitypaybackapi.unit.common.validation.hasNoErrors
import uk.gov.justice.digital.hmpps.communitypaybackapi.unit.common.validation.hasNoWarnings
import uk.gov.justice.digital.hmpps.communitypaybackapi.unit.common.validation.hasWarning
import java.time.Duration
import java.time.LocalDate
import java.util.UUID

@ExtendWith(MockKExtension::class)
class AdjustmentValidationServiceTest {

  @RelaxedMockK
  private lateinit var validationBehaviour: ValidationBehaviour

  @InjectMockKs
  private lateinit var service: AdjustmentValidationService

  companion object {
    const val CRN: String = "CRN123"
    const val EVENT_NUMBER: Int = 68
    val UNPAID_WORK_DETAILS: UnpaidWorkDetailsIdDto = UnpaidWorkDetailsIdDto(CRN, EVENT_NUMBER)
    const val USERNAME = "username"
    val REASON_ID: UUID = UUID.randomUUID()
    val APPOINTMENT_ID: UUID = UUID.randomUUID()
    val REMAINING_MINUTES: Duration = Duration.ofMinutes(120)
  }

  private val reason = AdjustmentReasonEntity.valid().copy(id = REASON_ID, needsLinkToAppointment = true)
  private val baselineRequest = CreateAdjustmentDto.valid().copy(
    adjustmentReasonId = reason.id,
    minutes = 50,
    appointmentId = APPOINTMENT_ID,
  )

  @Test
  fun `If adjustment reason not found return error`() {
    val expectedError = ValidationResultItem(
      "$.adjustmentReasonId",
      "UNKNOWN_ADJUSTMENT_REASON",
      mapOf("id" to REASON_ID),
    )

    val result = service.validate(
      baselineRequest,
      AdjustmentValidationService.AdjustmentValidationContext(
        UNPAID_WORK_DETAILS,
        USERNAME,
        null,
        AppointmentEntity.valid(),
        UnpaidWorkDetailsDto.valid(),
        REMAINING_MINUTES,
      ),
    )

    assertThat(result).hasError(expectedError)
    assertThat(result).hasNoWarnings()
  }

  @Test
  fun `If adjustment reason needs an appointment and appointment not found return error`() {
    val expectedError = ValidationResultItem(
      "$.appointmentId",
      "UNKNOWN_APPOINTMENT",
      mapOf("id" to APPOINTMENT_ID),
    )

    val result = service.validate(
      baselineRequest,
      AdjustmentValidationService.AdjustmentValidationContext(
        UNPAID_WORK_DETAILS,
        USERNAME,
        AdjustmentReasonEntity.valid().copy(needsLinkToAppointment = true),
        null,
        UnpaidWorkDetailsDto.valid(),
        REMAINING_MINUTES,
      ),
    )

    assertThat(result).hasError(expectedError)
    assertThat(result).hasNoWarnings()
  }

  @Test
  fun `If adjustment reason needs an appointment and appointment ID is null return error`() {
    val expectedError = ValidationResultItem(
      "$.appointmentId",
      "ADJUSTMENT_REASON_NEEDS_APPOINTMENT_ID",
      mapOf("reasonName" to reason.toDisplayString()),
    )

    val result = service.validate(
      baselineRequest.copy(appointmentId = null),
      AdjustmentValidationService.AdjustmentValidationContext(
        UNPAID_WORK_DETAILS,
        USERNAME,
        reason,
        null,
        UnpaidWorkDetailsDto.valid(),
        REMAINING_MINUTES,
      ),
    )

    assertThat(result).hasError(expectedError)
    assertThat(result).hasNoWarnings()
  }

  @Test
  fun `If adjustment reason does not need an appointment and appointment ID is not null return error`() {
    val expectedError = ValidationResultItem(
      "$.appointmentId",
      "ADJUSTMENT_REASON_DOES_NOT_SUPPORT_APPOINTMENTS",
      mapOf("reasonName" to reason.toDisplayString()),
    )

    val result = service.validate(
      baselineRequest,
      AdjustmentValidationService.AdjustmentValidationContext(
        UNPAID_WORK_DETAILS,
        USERNAME,
        reason.copy(needsLinkToAppointment = false),
        AppointmentEntity.valid(),
        UnpaidWorkDetailsDto.valid(),
        REMAINING_MINUTES,
      ),
    )

    assertThat(result).hasError(expectedError)
    assertThat(result).hasNoWarnings()
  }

  @Test
  fun `If minutes more than remaining time required return warning`() {
    val expectedWarning = ValidationResultItem(
      "$.minutes",
      "EXCEEDS_REMAINING_REQUIREMENT_TIME",
      mapOf(
        "requestedMinutes" to 180.toInt(),
        "remainingMinutes" to 120L,
      ),
    )

    val result = service.validate(
      baselineRequest.copy(
        minutes = 180,
      ),
      AdjustmentValidationService.AdjustmentValidationContext(
        upwDetailsId = UNPAID_WORK_DETAILS,
        username = USERNAME,
        reason,
        AppointmentEntity.valid(),
        UnpaidWorkDetailsDto.valid().copy(
          requiredMinutes = 240,
          completedMinutes = 120,
          adjustments = 0,
        ),
        Duration.ofMinutes(120),
      ),
    )

    assertThat(result).hasNoErrors()
    assertThat(result).hasWarning(expectedWarning)
  }

  @Test
  fun `If adjustment date is in the future then return error`() {
    val expectedError = ValidationResultItem(
      "$.adjustmentDate",
      "ADJUSTMENT_DATE_IS_IN_FUTURE",
      emptyMap(),
    )

    val result = service.validate(
      baselineRequest.copy(
        adjustmentDate = LocalDate.now().plusDays(1),
      ),
      AdjustmentValidationService.AdjustmentValidationContext(
        upwDetailsId = UNPAID_WORK_DETAILS,
        username = USERNAME,
        reason,
        AppointmentEntity.valid(),
        UnpaidWorkDetailsDto.valid().copy(
          requiredMinutes = 100,
          completedMinutes = 0,
          adjustments = 0,
        ),
        REMAINING_MINUTES,
      ),
    )

    assertThat(result).hasError(expectedError)
    assertThat(result).hasNoWarnings()
  }

  @Test
  fun `If adjustment date is before the sentence date then return error`() {
    val expectedError = ValidationResultItem(
      "$.adjustmentDate",
      "ADJUSTMENT_DATE_IS_BEFORE_SENTENCE_DATE",
      emptyMap(),
    )

    val result = service.validate(
      baselineRequest.copy(adjustmentDate = LocalDate.now().minusMonths(1).minusDays(1)),
      AdjustmentValidationService.AdjustmentValidationContext(
        upwDetailsId = UNPAID_WORK_DETAILS,
        username = USERNAME,
        reason,
        AppointmentEntity.valid(),
        UnpaidWorkDetailsDto.valid().copy(
          requiredMinutes = 100,
          completedMinutes = 0,
          adjustments = 0,
          sentenceDate = LocalDate.now().minusMonths(1),
        ),
        REMAINING_MINUTES,
      ),
    )

    assertThat(result).hasError(expectedError)
    assertThat(result).hasNoWarnings()
  }

  @Test
  fun `If unpaid work details not found then return error`() {
    val expectedError = ValidationResultItem(
      "$",
      "COULD_NOT_FIND_UNPAID_WORK_DETAILS",
      mapOf(
        "crn" to UNPAID_WORK_DETAILS.crn,
        "deliusEventNumber" to UNPAID_WORK_DETAILS.deliusEventNumber,
      ),
    )

    val result = service.validate(
      baselineRequest,
      AdjustmentValidationService.AdjustmentValidationContext(
        upwDetailsId = UNPAID_WORK_DETAILS,
        username = USERNAME,
        reason,
        AppointmentEntity.valid(),
        null,
        REMAINING_MINUTES,
      ),
    )

    assertThat(result).hasError(expectedError)
    assertThat(result).hasNoWarnings()
  }

  @Test
  fun success() {
    val result = service.validate(
      baselineRequest,
      AdjustmentValidationService.AdjustmentValidationContext(
        upwDetailsId = UNPAID_WORK_DETAILS,
        username = USERNAME,
        reason,
        AppointmentEntity.valid(),
        UnpaidWorkDetailsDto.valid().copy(
          requiredMinutes = 100,
          completedMinutes = 0,
          adjustments = 0,
        ),
        REMAINING_MINUTES,
      ),
    )

    assertThat(result).hasNoErrors()
    assertThat(result).hasNoWarnings()
  }
}
