package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.orThrow
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.DeliusAppointmentIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentOutcomeResultDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentOutcomeResultType
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentsOutcomesResultDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.BadRequestException
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.ConflictException
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.SentryService

@Service
class AppointmentBulkUpdateService(
  private val appointmentRetrievalService: AppointmentRetrievalService,
  private val appointmentUpdateService: AppointmentUpdateService,
  private val sentryService: SentryService,
) {

  private val log = LoggerFactory.getLogger(this::class.java)

  fun updateAppointments(
    projectCode: String,
    request: UpdateAppointmentsDto,
    trigger: AppointmentEventTrigger,
  ): UpdateAppointmentsOutcomesResultDto = UpdateAppointmentsOutcomesResultDto(
    results = request.updates.map { update -> updateAppointment(projectCode, update, trigger) },
  )

  @SuppressWarnings("TooGenericExceptionCaught")
  private fun updateAppointment(
    projectCode: String,
    update: UpdateAppointmentDto,
    trigger: AppointmentEventTrigger,
  ): UpdateAppointmentOutcomeResultDto {
    val id = DeliusAppointmentIdDto(projectCode, update.deliusId)
    val existingAppointment = appointmentRetrievalService.getAppointment(id)
      ?: return result(id, UpdateAppointmentOutcomeResultType.NOT_FOUND)

    return try {
      val saved = appointmentUpdateService.updateAppointment(
        existingAppointment = existingAppointment,
        update = update,
        trigger = trigger,
      ).orThrow {
        val item = (it.errors + it.warnings).first()
        validationErrorForAppointmentUpdateCreate(item)
      }
      UpdateAppointmentOutcomeResultDto(id.deliusAppointmentId, UpdateAppointmentOutcomeResultType.SUCCESS, warningCodes = saved.result.warnings.map { it.code })
    } catch (e: BadRequestException) {
      logUpdateException(id, e)
      result(id, UpdateAppointmentOutcomeResultType.VALIDATION_ERROR, e.message)
    } catch (e: ConflictException) {
      logUpdateException(id, e)
      result(id, UpdateAppointmentOutcomeResultType.VERSION_CONFLICT)
    } catch (t: Throwable) {
      logUpdateException(id, t)
      sentryService.captureException(t)
      result(id, UpdateAppointmentOutcomeResultType.SERVER_ERROR, t.message)
    }
  }

  private fun logUpdateException(id: DeliusAppointmentIdDto, exception: Throwable) {
    log.info(
      "Bulk update failed for project code {} and Delius appointment ID {} with {}: {}",
      id.projectCode,
      id.deliusAppointmentId,
      exception.javaClass.simpleName,
      exception.message,
    )
  }

  private fun result(
    id: DeliusAppointmentIdDto,
    type: UpdateAppointmentOutcomeResultType,
    message: String? = null,
  ) = UpdateAppointmentOutcomeResultDto(id.deliusAppointmentId, type, message)
}
