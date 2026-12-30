package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service

import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validated
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResultItem
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.DeliusAppointmentIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentOutcomeResultType
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.BadRequestException
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.ConflictException
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentBulkUpdateService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventTrigger
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentRetrievalService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentUpdateService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.SentryService

@ExtendWith(MockKExtension::class)
class AppointmentBulkUpdateServiceTest {

  @MockK(relaxed = true)
  private lateinit var appointmentRetrievalService: AppointmentRetrievalService

  @MockK(relaxed = true)
  private lateinit var appointmentUpdateService: AppointmentUpdateService

  @MockK(relaxed = true)
  private lateinit var sentryService: SentryService

  @InjectMockKs
  private lateinit var service: AppointmentBulkUpdateService

  private companion object {
    const val PROJECT_CODE = "PROJ123"
    val TRIGGER: AppointmentEventTrigger = AppointmentEventTrigger.valid()
  }

  @Nested
  inner class UpdateAppointmentOutcomes {

    @Test
    fun `travel time warning belongs only to the affected successful update`() {
      val first = UpdateAppointmentDto.valid().copy(deliusId = 1L)
      val second = UpdateAppointmentDto.valid().copy(deliusId = 2L)
      val warning = ValidationResultItem("", "AUTOMATED_TRAVEL_TIME_FAILED", emptyMap())
      every { appointmentRetrievalService.getAppointment(any()) } returns AppointmentDto.valid()
      every { appointmentUpdateService.updateAppointment(any(), first, TRIGGER) } returns Validated.Passed(Unit, ValidationResult(emptyList(), listOf(warning)))
      every { appointmentUpdateService.updateAppointment(any(), second, TRIGGER) } returns Validated.Passed(Unit, ValidationResult.success())

      val results = service.updateAppointments(PROJECT_CODE, UpdateAppointmentsDto(listOf(first, second)), TRIGGER).results

      assertThat(results.map { it.result }).containsOnly(UpdateAppointmentOutcomeResultType.SUCCESS)
      assertThat(results.first().warningCodes).containsExactly(warning.code)
      assertThat(results.last().warningCodes).isEmpty()
    }

    @Test
    fun `validation failure returned as VALIDATION_ERROR`() {
      val appointment1Dto = AppointmentDto.valid()
      val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)

      val appointment2Dto = AppointmentDto.valid()
      val update2 = UpdateAppointmentDto.valid().copy(deliusId = 2L)

      every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, update1.deliusId)) } returns appointment1Dto
      every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, update2.deliusId)) } returns appointment2Dto
      every { appointmentUpdateService.updateAppointment(appointment1Dto, update1, TRIGGER) } returns Validated.Passed(Unit, ValidationResult.success())
      every { appointmentUpdateService.updateAppointment(appointment2Dto, update2, TRIGGER) } throws BadRequestException("oh dear")

      val result = service.updateAppointments(
        projectCode = PROJECT_CODE,
        request = UpdateAppointmentsDto(listOf(update1, update2)),
        trigger = TRIGGER,
      )

      assertThat(result.results).hasSize(2)
      assertThat(result.results[0].deliusId).isEqualTo(1L)
      assertThat(result.results[0].result).isEqualTo(UpdateAppointmentOutcomeResultType.SUCCESS)
      assertThat(result.results[0].errorMessage).isNull()
      assertThat(result.results[1].deliusId).isEqualTo(2L)
      assertThat(result.results[1].result).isEqualTo(UpdateAppointmentOutcomeResultType.VALIDATION_ERROR)
      assertThat(result.results[1].errorMessage).isEqualTo("oh dear")

      verify(exactly = 1) { appointmentUpdateService.updateAppointment(appointment1Dto, update1, TRIGGER) }
      verify(exactly = 1) { appointmentUpdateService.updateAppointment(appointment2Dto, update2, TRIGGER) }
    }

    @Test
    fun `not found returned as NOT_FOUND`() {
      val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)

      every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, update1.deliusId)) } returns null

      val result = service.updateAppointments(
        projectCode = PROJECT_CODE,
        request = UpdateAppointmentsDto(listOf(update1)),
        trigger = TRIGGER,
      )

      assertThat(result.results).hasSize(1)
      assertThat(result.results[0].deliusId).isEqualTo(1L)
      assertThat(result.results[0].result).isEqualTo(UpdateAppointmentOutcomeResultType.NOT_FOUND)
    }

    @Test
    fun `version conflict returned as VERSION_CONFLICT`() {
      val appointment1Dto = AppointmentDto.valid()
      val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)

      every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, update1.deliusId)) } returns appointment1Dto
      every { appointmentUpdateService.updateAppointment(appointment1Dto, update1, TRIGGER) } throws ConflictException("oh no")

      val result = service.updateAppointments(
        projectCode = PROJECT_CODE,
        request = UpdateAppointmentsDto(listOf(update1)),
        trigger = TRIGGER,
      )

      assertThat(result.results).hasSize(1)
      assertThat(result.results[0].deliusId).isEqualTo(1L)
      assertThat(result.results[0].result).isEqualTo(UpdateAppointmentOutcomeResultType.VERSION_CONFLICT)
    }

    @Test
    fun `general exception returns SERVER_ERROR and raises sentry alert`() {
      val appointment1Dto = AppointmentDto.valid()
      val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)

      every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, update1.deliusId)) } returns appointment1Dto

      val exceptionReturned = IllegalStateException("oh no")
      every { appointmentUpdateService.updateAppointment(appointment1Dto, update1, TRIGGER) } throws exceptionReturned

      val result = service.updateAppointments(
        projectCode = PROJECT_CODE,
        request = UpdateAppointmentsDto(listOf(update1)),
        trigger = TRIGGER,
      )

      assertThat(result.results).hasSize(1)
      assertThat(result.results[0].deliusId).isEqualTo(1L)
      assertThat(result.results[0].result).isEqualTo(UpdateAppointmentOutcomeResultType.SERVER_ERROR)
      assertThat(result.results[0].errorMessage).isEqualTo("oh no")

      verify { sentryService.captureException(exceptionReturned) }
    }

    @Test
    fun `success returned as SUCCESS`() {
      val appointment1Dto = AppointmentDto.valid()
      val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)

      every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, update1.deliusId)) } returns appointment1Dto
      every { appointmentUpdateService.updateAppointment(appointment1Dto, update1, TRIGGER) } returns Validated.Passed(Unit, ValidationResult.success())

      val result = service.updateAppointments(
        projectCode = PROJECT_CODE,
        request = UpdateAppointmentsDto(listOf(update1)),
        trigger = TRIGGER,
      )

      assertThat(result.results).hasSize(1)
      assertThat(result.results[0].deliusId).isEqualTo(1L)
      assertThat(result.results[0].result).isEqualTo(UpdateAppointmentOutcomeResultType.SUCCESS)

      verify { appointmentUpdateService.updateAppointment(appointment1Dto, update1, TRIGGER) }
    }

    @Test
    fun `mix of all outcomes`() {
      val existing2 = AppointmentDto.valid()
      val existing3 = AppointmentDto.valid()
      val existing4 = AppointmentDto.valid()
      val existing5 = AppointmentDto.valid()

      val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)
      val update2 = UpdateAppointmentDto.valid().copy(deliusId = 2L)
      val update3 = UpdateAppointmentDto.valid().copy(deliusId = 3L)
      val update4 = UpdateAppointmentDto.valid().copy(deliusId = 4L)
      val update5 = UpdateAppointmentDto.valid().copy(deliusId = 5L)

      every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, update1.deliusId)) } returns null
      every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, update2.deliusId)) } returns existing2
      every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, update3.deliusId)) } returns existing3
      every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, update4.deliusId)) } returns existing4
      every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, update5.deliusId)) } returns existing5

      every { appointmentUpdateService.updateAppointment(existing2, update2, TRIGGER) } throws ConflictException("oh no")
      every { appointmentUpdateService.updateAppointment(existing3, update3, TRIGGER) } throws BadRequestException("validation failed")
      every { appointmentUpdateService.updateAppointment(existing4, update4, TRIGGER) } throws IllegalStateException("oh no")
      every { appointmentUpdateService.updateAppointment(existing5, update5, TRIGGER) } returns Validated.Passed(Unit, ValidationResult.success())

      val result = service.updateAppointments(
        projectCode = PROJECT_CODE,
        request = UpdateAppointmentsDto(listOf(update1, update2, update3, update4, update5)),
        trigger = TRIGGER,
      )

      assertThat(result.results).hasSize(5)
      assertThat(result.results[0].deliusId).isEqualTo(1L)
      assertThat(result.results[0].result).isEqualTo(UpdateAppointmentOutcomeResultType.NOT_FOUND)
      assertThat(result.results[1].deliusId).isEqualTo(2L)
      assertThat(result.results[1].result).isEqualTo(UpdateAppointmentOutcomeResultType.VERSION_CONFLICT)
      assertThat(result.results[2].deliusId).isEqualTo(3L)
      assertThat(result.results[2].result).isEqualTo(UpdateAppointmentOutcomeResultType.VALIDATION_ERROR)
      assertThat(result.results[2].errorMessage).isEqualTo("validation failed")
      assertThat(result.results[3].deliusId).isEqualTo(4L)
      assertThat(result.results[3].result).isEqualTo(UpdateAppointmentOutcomeResultType.SERVER_ERROR)
      assertThat(result.results[4].deliusId).isEqualTo(5L)
      assertThat(result.results[4].result).isEqualTo(UpdateAppointmentOutcomeResultType.SUCCESS)
    }
  }
}
