package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import org.slf4j.LoggerFactory
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClientResponseException
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validated
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.DeliusAppointmentIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentOutcomeResultDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentOutcomeResultType
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentsOutcomesResultDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.BadRequestException
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.SentryService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.TelemetryService

/**
 * Applies all valid updates in a request to Delius using a single bulk call, instead of
 * one call per appointment.
 *
 * Delius applies the bulk call atomically. If it rejects it with a client error (4xx) none of
 * the updates were applied, and as Delius doesn't say which update was at fault, the same
 * result is reported for every update that was sent. Stale versions are therefore best caught
 * before sending.
 */
@Service
class AppointmentBulkUpdateV2Service(
  private val appointmentRetrievalService: AppointmentRetrievalService,
  private val appointmentUpdateService: AppointmentUpdateService,
  private val sentryService: SentryService,
  private val telemetryService: TelemetryService,
) {

  private companion object {
    const val BULK_UPDATE_REJECTED_EVENT = "CommunityPaybackBulkUpdateRejected"
  }

  private val log = LoggerFactory.getLogger(this::class.java)

  fun updateAppointments(
    projectCode: String,
    request: UpdateAppointmentsDto,
    trigger: AppointmentEventTrigger,
  ): UpdateAppointmentsOutcomesResultDto {
    val duplicateIds = request.updates.groupBy { it.deliusId }.filterValues { it.size > 1 }.keys
    if (duplicateIds.isNotEmpty()) {
      throw BadRequestException("Duplicate appointment IDs in request: ${duplicateIds.joinToString()}")
    }

    val results = mutableMapOf<Long, UpdateAppointmentOutcomeResultDto>()
    val prepared = mutableListOf<PreparedAppointmentUpdate>()
    val pendingCredits = PendingCredits()

    request.updates.forEach { update ->
      when (val outcome = prepare(projectCode, update, trigger, pendingCredits)) {
        is Preparation.Ready -> prepared.add(outcome.update)
        is Preparation.Done -> results[update.deliusId] = outcome.result
      }
    }

    if (prepared.isNotEmpty()) {
      results.putAll(applyToDelius(projectCode, prepared))
    }

    return UpdateAppointmentsOutcomesResultDto(results = request.updates.map { results.getValue(it.deliusId) })
  }

  @SuppressWarnings("TooGenericExceptionCaught")
  private fun prepare(
    projectCode: String,
    update: UpdateAppointmentDto,
    trigger: AppointmentEventTrigger,
    pendingCredits: PendingCredits,
  ): Preparation {
    val id = DeliusAppointmentIdDto(projectCode, update.deliusId)

    return try {
      val existingAppointment = appointmentRetrievalService.getAppointment(id)
        ?: return Preparation.Done(result(update, UpdateAppointmentOutcomeResultType.NOT_FOUND))

      when (val validated = appointmentUpdateService.prepareUpdate(existingAppointment, update, trigger, pendingCredits)) {
        is Validated.Failed -> {
          val item = (validated.result.errors + validated.result.warnings).first()
          val exception = validationErrorForAppointmentUpdateCreate(item)
          Preparation.Done(result(update, UpdateAppointmentOutcomeResultType.VALIDATION_ERROR, exception.message))
        }
        is Validated.Passed -> {
          val prepared = validated.value
          when {
            prepared == null -> Preparation.Done(result(update, UpdateAppointmentOutcomeResultType.SUCCESS))
            // Delius rejects the whole bulk call for a stale version, so catch it here rather than sending it
            existingAppointment.version != update.deliusVersionToUpdate ->
              Preparation.Done(result(update, UpdateAppointmentOutcomeResultType.VERSION_CONFLICT))
            else -> {
              pendingCredits.record(prepared)
              Preparation.Ready(prepared)
            }
          }
        }
      }
    } catch (e: BadRequestException) {
      log.info("Bulk update validation failed for ${id.projectCode}/${id.deliusAppointmentId}: ${e.message}")
      Preparation.Done(result(update, UpdateAppointmentOutcomeResultType.VALIDATION_ERROR, e.message))
    } catch (t: Throwable) {
      log.info("Bulk update preparation failed for ${id.projectCode}/${id.deliusAppointmentId}", t)
      sentryService.captureException(t)
      Preparation.Done(result(update, UpdateAppointmentOutcomeResultType.SERVER_ERROR, t.message))
    }
  }

  @SuppressWarnings("TooGenericExceptionCaught")
  private fun applyToDelius(
    projectCode: String,
    prepared: List<PreparedAppointmentUpdate>,
  ): Map<Long, UpdateAppointmentOutcomeResultDto> {
    val updates = prepared.map { it.event.updateDto }
    return try {
      appointmentUpdateService.applyPreparedUpdates(projectCode, prepared)
      updates.associate { it.deliusId to result(it, UpdateAppointmentOutcomeResultType.SUCCESS) }
    } catch (e: WebClientResponseException) {
      if (e.statusCode.is4xxClientError) {
        rejectedByDelius(projectCode, updates, e)
      } else {
        serverError(updates, e)
      }
    } catch (t: Throwable) {
      serverError(updates, t)
    }
  }

  /**
   * Delius applies a bulk update atomically and doesn't identify which update was at fault, so
   * none of the updates were applied and the same result is reported for each of them
   */
  private fun rejectedByDelius(
    projectCode: String,
    updates: List<UpdateAppointmentDto>,
    e: WebClientResponseException,
  ): Map<Long, UpdateAppointmentOutcomeResultDto> {
    log.info("Delius rejected bulk update of ${updates.size} appointments for project $projectCode with ${e.statusCode}: ${e.responseBodyAsString}")
    telemetryService.trackEvent(
      name = BULK_UPDATE_REJECTED_EVENT,
      properties = mapOf("projectCode" to projectCode, "upstreamStatus" to e.statusCode.value().toString()),
      metrics = mapOf("appointmentCount" to updates.size.toDouble()),
    )
    val type = when (e.statusCode) {
      HttpStatus.CONFLICT -> UpdateAppointmentOutcomeResultType.VERSION_CONFLICT
      HttpStatus.NOT_FOUND -> UpdateAppointmentOutcomeResultType.NOT_FOUND
      else -> UpdateAppointmentOutcomeResultType.SERVER_ERROR
    }
    val message = "Delius rejected the bulk update so none of the appointments in the request were updated: ${e.responseBodyAsString}"
    return updates.associate { it.deliusId to result(it, type, message) }
  }

  private fun serverError(updates: List<UpdateAppointmentDto>, t: Throwable): Map<Long, UpdateAppointmentOutcomeResultDto> {
    log.warn("Bulk update failed for ${updates.size} appointments", t)
    sentryService.captureException(t)
    return updates.associate { it.deliusId to result(it, UpdateAppointmentOutcomeResultType.SERVER_ERROR, t.message) }
  }

  private fun result(
    update: UpdateAppointmentDto,
    type: UpdateAppointmentOutcomeResultType,
    message: String? = null,
  ) = UpdateAppointmentOutcomeResultDto(update.deliusId, type, message)

  private sealed interface Preparation {
    data class Ready(val update: PreparedAppointmentUpdate) : Preparation
    data class Done(val result: UpdateAppointmentOutcomeResultDto) : Preparation
  }
}
