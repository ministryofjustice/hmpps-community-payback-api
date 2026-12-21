package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service

import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.reactive.function.client.WebClientResponseException
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validated
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResultItem
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.DeliusAppointmentIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectTypeGroupDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentOutcomeResultType
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.BadRequestException
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentBulkUpdateV2Service
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventTrigger
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentRetrievalService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentUpdateService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.PendingCredits
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.PreparedAppointmentUpdate
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.SentryService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.TelemetryService
import java.time.Duration

@ExtendWith(MockKExtension::class)
class AppointmentBulkUpdateV2ServiceTest {

  @MockK(relaxed = true)
  private lateinit var appointmentRetrievalService: AppointmentRetrievalService

  @MockK(relaxed = true)
  private lateinit var appointmentUpdateService: AppointmentUpdateService

  @MockK(relaxed = true)
  private lateinit var sentryService: SentryService

  @MockK(relaxed = true)
  private lateinit var telemetryService: TelemetryService

  @InjectMockKs
  private lateinit var service: AppointmentBulkUpdateV2Service

  private companion object {
    const val PROJECT_CODE = "PROJ123"
    val TRIGGER: AppointmentEventTrigger = AppointmentEventTrigger.valid()
  }

  private fun prepared(update: UpdateAppointmentDto) = PreparedAppointmentUpdate(
    existingAppointment = AppointmentDto.valid(),
    deliusUpdate = mockk(),
    event = mockk(relaxed = true) { every { updateDto } returns update },
  )

  private fun givenPrepared(update: UpdateAppointmentDto): PreparedAppointmentUpdate {
    val existing = AppointmentDto.valid().copy(version = update.deliusVersionToUpdate)
    val prepared = prepared(update)
    every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, update.deliusId)) } returns existing
    every { appointmentUpdateService.prepareUpdate(existing, update, TRIGGER, any()) } returns Validated.Passed(prepared, ValidationResult.success())
    return prepared
  }

  private fun run(vararg updates: UpdateAppointmentDto) = service.updateAppointments(PROJECT_CODE, UpdateAppointmentsDto(updates.toList()), TRIGGER)

  @Test
  fun `all valid updates are applied in a single Delius call`() {
    val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)
    val update2 = UpdateAppointmentDto.valid().copy(deliusId = 2L)
    val prepared1 = givenPrepared(update1)
    val prepared2 = givenPrepared(update2)

    val result = run(update1, update2)

    assertThat(result.results.map { it.result }).containsOnly(UpdateAppointmentOutcomeResultType.SUCCESS)
    verify(exactly = 1) { appointmentUpdateService.applyPreparedUpdates(PROJECT_CODE, listOf(prepared1, prepared2)) }
  }

  @Test
  fun `only appointments that passed preparation are sent to Delius and results keep request order`() {
    val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)
    val update2 = UpdateAppointmentDto.valid().copy(deliusId = 2L)
    val update3 = UpdateAppointmentDto.valid().copy(deliusId = 3L)
    val prepared1 = givenPrepared(update1)
    every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, 2L)) } returns null
    val existing3 = AppointmentDto.valid()
    every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, 3L)) } returns existing3
    every { appointmentUpdateService.prepareUpdate(existing3, update3, TRIGGER, any()) } throws BadRequestException("bad")

    val result = run(update1, update2, update3)

    assertThat(result.results.map { it.deliusId to it.result }).containsExactly(
      1L to UpdateAppointmentOutcomeResultType.SUCCESS,
      2L to UpdateAppointmentOutcomeResultType.NOT_FOUND,
      3L to UpdateAppointmentOutcomeResultType.VALIDATION_ERROR,
    )
    verify(exactly = 1) { appointmentUpdateService.applyPreparedUpdates(PROJECT_CODE, listOf(prepared1)) }
  }

  @Test
  fun `validation errors are reported as VALIDATION_ERROR and excluded from the Delius call`() {
    val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)
    val update2 = UpdateAppointmentDto.valid().copy(deliusId = 2L)
    val prepared1 = givenPrepared(update1)
    val existing2 = AppointmentDto.valid()
    every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, 2L)) } returns existing2
    val error = ValidationResultItem("$.contactOutcomeCode", "PAST_APPOINTMENT_REQUIRES_CONTACT_OUTCOME", emptyMap())
    every { appointmentUpdateService.prepareUpdate(existing2, update2, TRIGGER, any()) } returns
      Validated.Failed(ValidationResult(errors = listOf(error), warnings = emptyList()))

    val result = run(update1, update2)

    assertThat(result.results.map { it.deliusId to it.result }).containsExactly(
      1L to UpdateAppointmentOutcomeResultType.SUCCESS,
      2L to UpdateAppointmentOutcomeResultType.VALIDATION_ERROR,
    )
    assertThat(result.results[1].errorMessage).isEqualTo("As the appointment is now complete a contact outcome is required")
    verify(exactly = 1) { appointmentUpdateService.applyPreparedUpdates(PROJECT_CODE, listOf(prepared1)) }
  }

  @Test
  fun `warning-only validation failures are reported as VALIDATION_ERROR and excluded from the Delius call`() {
    val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)
    val update2 = UpdateAppointmentDto.valid().copy(deliusId = 2L)
    val prepared1 = givenPrepared(update1)
    val existing2 = AppointmentDto.valid()
    every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, 2L)) } returns existing2
    val warning = ValidationResultItem(
      "$.startTime",
      "CREDITED_TIME_EXCEEDS_REMAINING_REQUIREMENT_TIME",
      mapOf("timeToCredit" to Duration.ofMinutes(90), "remainingRequirementTime" to Duration.ofMinutes(30)),
    )
    every { appointmentUpdateService.prepareUpdate(existing2, update2, TRIGGER, any()) } returns
      Validated.Failed(ValidationResult(errors = emptyList(), warnings = listOf(warning)))

    val result = run(update1, update2)

    assertThat(result.results.map { it.deliusId to it.result }).containsExactly(
      1L to UpdateAppointmentOutcomeResultType.SUCCESS,
      2L to UpdateAppointmentOutcomeResultType.VALIDATION_ERROR,
    )
    assertThat(result.results[1].errorMessage).startsWith("Credited minutes of")
    verify(exactly = 1) { appointmentUpdateService.applyPreparedUpdates(PROJECT_CODE, listOf(prepared1)) }
  }

  @Test
  fun `failure fetching an appointment is reported for that appointment without stopping the others`() {
    val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)
    val update2 = UpdateAppointmentDto.valid().copy(deliusId = 2L)
    val prepared1 = givenPrepared(update1)
    every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, 2L)) } throws
      WebClientResponseException.create(HttpStatus.INTERNAL_SERVER_ERROR.value(), "boom", HttpHeaders.EMPTY, ByteArray(0), null)

    val result = run(update1, update2)

    assertThat(result.results.map { it.result }).containsExactly(
      UpdateAppointmentOutcomeResultType.SUCCESS,
      UpdateAppointmentOutcomeResultType.SERVER_ERROR,
    )
    verify(exactly = 1) { appointmentUpdateService.applyPreparedUpdates(PROJECT_CODE, listOf(prepared1)) }
    verify(exactly = 1) { sentryService.captureException(any()) }
  }

  @Test
  fun `credit from earlier updates in the batch is applied when validating later updates`() {
    val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)
    val update2 = UpdateAppointmentDto.valid().copy(deliusId = 2L)
    val prepared1 = PreparedAppointmentUpdate(
      existingAppointment = AppointmentDto.valid().copy(minutesCredited = 0, version = update1.deliusVersionToUpdate),
      deliusUpdate = mockk(),
      event = mockk(relaxed = true) {
        every { updateDto } returns update1
        every { minutesToCredit } returns Duration.ofMinutes(60)
        every { project } returns ProjectDto.valid().copy(projectType = ProjectTypeDto.valid().copy(group = ProjectTypeGroupDto.ETE))
      },
    )
    val existing1 = prepared1.existingAppointment
    every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, 1L)) } returns existing1
    every { appointmentUpdateService.prepareUpdate(existing1, update1, TRIGGER, any()) } returns Validated.Passed(prepared1, ValidationResult.success())
    val existing2 = AppointmentDto.valid()
    every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, 2L)) } returns existing2
    val pendingSeen = slot<PendingCredits>()
    every { appointmentUpdateService.prepareUpdate(existing2, update2, TRIGGER, capture(pendingSeen)) } returns Validated.Passed(prepared(update2), ValidationResult.success())

    run(update1, update2)

    val details = UnpaidWorkDetailsDto.valid().copy(completedMinutes = 100, completedEteMinutes = 20, remainingEteMinutes = 60)
    val adjusted = pendingSeen.captured.applyTo(UnpaidWorkDetailsIdDto(existing1.offender.crn, existing1.deliusEventNumber), details)
    assertThat(adjusted.completedMinutes).isEqualTo(160)
    assertThat(adjusted.completedEteMinutes).isEqualTo(80)
    assertThat(adjusted.remainingEteMinutes).isZero()
  }

  @Test
  fun `stale version is reported as VERSION_CONFLICT without being sent to Delius`() {
    val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)
    val update2 = UpdateAppointmentDto.valid().copy(deliusId = 2L)
    val prepared1 = givenPrepared(update1)
    val staleExisting = AppointmentDto.valid().copy(version = java.util.UUID.randomUUID())
    every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, 2L)) } returns staleExisting
    every { appointmentUpdateService.prepareUpdate(staleExisting, update2, TRIGGER, any()) } returns Validated.Passed(prepared(update2), ValidationResult.success())

    val result = run(update1, update2)

    assertThat(result.results.map { it.result }).containsExactly(
      UpdateAppointmentOutcomeResultType.SUCCESS,
      UpdateAppointmentOutcomeResultType.VERSION_CONFLICT,
    )
    verify(exactly = 1) { appointmentUpdateService.applyPreparedUpdates(PROJECT_CODE, listOf(prepared1)) }
  }

  @Test
  fun `no-op updates are reported as success and not sent to Delius`() {
    val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)
    val existing = AppointmentDto.valid()
    every { appointmentRetrievalService.getAppointment(DeliusAppointmentIdDto(PROJECT_CODE, 1L)) } returns existing
    every { appointmentUpdateService.prepareUpdate(existing, update1, TRIGGER, any()) } returns Validated.Passed(null, ValidationResult.success())

    val result = run(update1)

    assertThat(result.results.single().result).isEqualTo(UpdateAppointmentOutcomeResultType.SUCCESS)
    verify(exactly = 0) { appointmentUpdateService.applyPreparedUpdates(any(), any()) }
  }

  @Test
  fun `conflict from Delius is reported for every sent appointment without retrying individually`() {
    val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)
    val update2 = UpdateAppointmentDto.valid().copy(deliusId = 2L)
    val prepared1 = givenPrepared(update1)
    val prepared2 = givenPrepared(update2)
    every { appointmentUpdateService.applyPreparedUpdates(PROJECT_CODE, listOf(prepared1, prepared2)) } throws
      WebClientResponseException.create(HttpStatus.CONFLICT.value(), "conflict", HttpHeaders.EMPTY, ByteArray(0), null)

    val result = run(update1, update2)

    assertThat(result.results.map { it.result }).containsOnly(UpdateAppointmentOutcomeResultType.VERSION_CONFLICT)
    assertThat(result.results.map { it.deliusId }).containsExactly(1L, 2L)
    verify(exactly = 0) { appointmentUpdateService.updateAppointment(any(), any(), any()) }
    verify(exactly = 0) { sentryService.captureException(any()) }
    verify(exactly = 1) { telemetryService.trackEvent("CommunityPaybackBulkUpdateRejected", any(), any()) }
  }

  @Test
  fun `bad request from Delius is reported as SERVER_ERROR for every sent appointment`() {
    val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)
    val prepared1 = givenPrepared(update1)
    every { appointmentUpdateService.applyPreparedUpdates(PROJECT_CODE, listOf(prepared1)) } throws
      WebClientResponseException.create(HttpStatus.BAD_REQUEST.value(), "bad request", HttpHeaders.EMPTY, "oh no".toByteArray(), null)

    val result = run(update1)

    assertThat(result.results.single().result).isEqualTo(UpdateAppointmentOutcomeResultType.SERVER_ERROR)
    assertThat(result.results.single().errorMessage).contains("oh no")
  }

  @Test
  fun `server error from Delius is returned for every sent appointment without retrying`() {
    val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)
    val prepared1 = givenPrepared(update1)
    every { appointmentUpdateService.applyPreparedUpdates(PROJECT_CODE, listOf(prepared1)) } throws
      WebClientResponseException.create(HttpStatus.BAD_GATEWAY.value(), "bad gateway", HttpHeaders.EMPTY, ByteArray(0), null)

    val result = run(update1)

    assertThat(result.results.single().result).isEqualTo(UpdateAppointmentOutcomeResultType.SERVER_ERROR)
    verify(exactly = 1) { sentryService.captureException(any()) }
    verify(exactly = 0) { appointmentUpdateService.updateAppointment(any(), any(), any()) }
  }

  @Test
  fun `duplicate appointment ids are rejected before anything is processed`() {
    val update1 = UpdateAppointmentDto.valid().copy(deliusId = 1L)

    assertThrows<BadRequestException> { run(update1, update1) }

    verify(exactly = 0) { appointmentUpdateService.applyPreparedUpdates(any(), any()) }
  }
}
