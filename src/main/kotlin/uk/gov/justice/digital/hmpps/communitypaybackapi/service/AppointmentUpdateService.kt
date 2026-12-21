package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.reactive.function.client.WebClientResponseException
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.CommunityPaybackAndDeliusClient
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpdateAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validated
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidatedException
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResultItem
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.map
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.validate
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.ConflictException
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.InternalServerErrorException
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEventTriggerType
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentValidationService.AppointmentValidationContext.Update
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.AdjustmentCreatedEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.AppointmentUpdatedEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.SentryService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.SpringEventPublisher
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toNDUpdateAppointment

@Service
class AppointmentUpdateService(
  private val appointmentRetrievalService: AppointmentRetrievalService,
  private val appointmentEventService: AppointmentEventService,
  private val communityPaybackAndDeliusClient: CommunityPaybackAndDeliusClient,
  private val updateAppointmentValidationService: UpdateAppointmentValidationService,
  private val projectService: ProjectService,
  private val offenderService: OffenderService,
  private val springEventPublisher: SpringEventPublisher,
  private val validationContextBuilder: UpdateAppointmentValidationContextBuilder,
  private val transactionTemplate: TransactionTemplate,
  private val automatedTravelTimeService: AutomatedTravelTimeService?,
  private val rollbackService: NDeliusRollbackService,
  private val sentryService: SentryService,
) {
  private val log = LoggerFactory.getLogger(this::class.java)

  fun updateAppointment(
    existingAppointment: AppointmentDto,
    update: UpdateAppointmentDto,
    trigger: AppointmentEventTrigger,
  ): Validated<Unit> {
    // Commit UI updates before starting travel time so an adjustment rollback cannot undo attendance.
    val saved = requireNotNull(
      transactionTemplate.execute {
        saveAppointment(existingAppointment, update, trigger)
      },
    )
    if (saved is Validated.Failed) return Validated.Failed(saved.result)
    val event = saved.value ?: return Validated.Passed(Unit, saved.result)
    val warning = updateTravelTime(event)
    val result = saved.result
    // Supervisors are never told about travel time failures; they are only logged and sent to Sentry
    return if (warning != null && trigger.triggerType == AppointmentEventTriggerType.USER) {
      Validated.Passed(Unit, result.copy(warnings = result.warnings + warning))
    } else {
      Validated.Passed(Unit, result)
    }
  }

  @SuppressWarnings("TooGenericExceptionCaught")
  private fun updateTravelTime(event: AppointmentUpdatedEvent): ValidationResultItem? {
    try {
      automatedTravelTimeService?.onAppointmentUpdated(event)
      return null
    } catch (exception: Exception) {
      if (event.trigger.triggerType !in setOf(AppointmentEventTriggerType.USER, AppointmentEventTriggerType.SUPERVISOR_USER)) throw exception

      if (exception is ValidatedException) {
        exception.validated.result.errors.firstOrNull { it.code == "TRAVEL_TIME_EXCEEDS_REMAINING_REQUIREMENT_TIME" }?.let { return it }
      }
      // A failed read after posting the adjustment can leave an orphan in Delius.
      // Only compensate this appointment's adjustment, including during a bulk request.
      rollbackService.publishEventsForRollback {
        it is AdjustmentCreatedEvent && it.adjustmentEntity.appointment?.id == event.appointmentEntity.id
      }
      log.error("Failed to update automated travel time for Delius appointment ${event.updateDto.deliusId}", exception)
      sentryService.captureException(exception)
      return ValidationResultItem("", "AUTOMATED_TRAVEL_TIME_FAILED", emptyMap())
    }
  }

  private fun saveAppointment(
    existingAppointment: AppointmentDto,
    update: UpdateAppointmentDto,
    trigger: AppointmentEventTrigger,
  ): Validated<AppointmentUpdatedEvent?> = buildUpdate(existingAppointment, update, trigger).map { prepared ->
    if (!prepared!!.alreadySent) {
      updateDelius(prepared)
      prepared.event.appointmentEntity.date = prepared.event.updateDto.date
      springEventPublisher.publishEvent(prepared.event)
    }
    prepared.event
  }

  /**
   * Validates the update and assembles everything required to apply it, without
   * making any changes in Delius. The returned value is null if the update is
   * logically identical to the most recent update and so doesn't need applying
   */
  fun prepareUpdate(
    existingAppointment: AppointmentDto,
    update: UpdateAppointmentDto,
    trigger: AppointmentEventTrigger,
  ): Validated<PreparedAppointmentUpdate?> = buildUpdate(existingAppointment, update, trigger).map { prepared ->
    prepared!!.takeUnless { it.alreadySent }
  }

  private fun buildUpdate(
    existingAppointment: AppointmentDto,
    update: UpdateAppointmentDto,
    trigger: AppointmentEventTrigger,
  ): Validated<PreparedAppointmentUpdate> = getValidatedUpdate(existingAppointment, update).map { appointmentToUpdate ->
    val existingAppointment = existingAppointment.withPickUpClearedIfTeamChanged(appointmentToUpdate!!)
    val appointmentEntity = appointmentRetrievalService.getOrCreateAppointmentEntity(existingAppointment, appointmentToUpdate.unpaidWorkDetailsWithName?.offenderName)

    val updateEventDetails = AppointmentUpdatedEvent(
      updateDto = appointmentToUpdate.dto,
      project = appointmentToUpdate.ctx.project!!,
      pickUpLocation = appointmentToUpdate.ctx.pickUpLocation.value,
      contactOutcome = appointmentToUpdate.ctx.contactOutcome.value,
      minutesToCredit = appointmentToUpdate.ctx.timeToCredit,
      appointmentEntity = appointmentEntity,
      existingAppointment = existingAppointment,
      trigger = trigger,
    )

    val alreadySent = appointmentEventService.hasUpdateAlreadyBeenSent(updateEventDetails)
    if (alreadySent) {
      log.debug("Not applying update for appointment ${appointmentToUpdate.dto.deliusId} because the most recent update is logically identical")
    }

    PreparedAppointmentUpdate(
      existingAppointment = existingAppointment,
      deliusUpdate = appointmentToUpdate.dto.toNDUpdateAppointment(
        existingAppointment,
        appointmentToUpdate.ctx.contactOutcome.value?.code,
        appointmentToUpdate.ctx.timeToCredit,
      ),
      event = updateEventDetails,
      alreadySent = alreadySent,
    )
  }

  private fun AppointmentDto.withPickUpClearedIfTeamChanged(appointmentToUpdate: AppointmentToUpdate): AppointmentDto {
    val newProject = appointmentToUpdate.ctx.project!!
    if (newProject.projectCode == projectCode || pickUpData == null) return this

    val existingTeamCode = projectService.getProject(projectCode)?.teamCode
    return if (existingTeamCode != null && existingTeamCode != newProject.teamCode) {
      copy(
        pickUpData = pickUpData.copy(
          location = null,
          locationCode = null,
          locationDescription = null,
          pickupLocation = null,
        ),
      )
    } else {
      this
    }
  }

  private fun getValidatedUpdate(
    existingAppointment: AppointmentDto,
    update: UpdateAppointmentDto,
  ): Validated<AppointmentToUpdate> {
    val unpaidWorkDetailsWithName = offenderService.getUnpaidWorkDetailsWithName(
      UnpaidWorkDetailsIdDto(existingAppointment.offender.crn, existingAppointment.deliusEventNumber),
    )
    val ctx = validationContextBuilder.createContext(update, existingAppointment, unpaidWorkDetailsWithName?.unpaidWorkDetails)

    return update.validate(updateAppointmentValidationService, ctx).map { AppointmentToUpdate(it!!, ctx, unpaidWorkDetailsWithName) }
  }

  @SuppressWarnings("detekt:SwallowedException")
  private fun updateDelius(prepared: PreparedAppointmentUpdate) {
    val update = prepared.event.updateDto
    try {
      communityPaybackAndDeliusClient.updateAppointment(
        projectCode = prepared.existingAppointment.projectCode,
        appointmentId = update.deliusId,
        updateAppointment = prepared.deliusUpdate,
      )
    } catch (_: WebClientResponseException.Conflict) {
      throw ConflictException("A newer version of the appointment exists. Stale version is '${update.deliusVersionToUpdate}'")
    } catch (badRequest: WebClientResponseException.BadRequest) {
      throw InternalServerErrorException("Bad request returned updating an appointment. Upstream response is '${badRequest.responseBodyAsString}'")
    }
  }

  private data class AppointmentToUpdate(val dto: UpdateAppointmentDto, val ctx: Update, val unpaidWorkDetailsWithName: UnpaidWorkDetailsWithName?)
}

class PreparedAppointmentUpdate(
  val existingAppointment: AppointmentDto,
  val deliusUpdate: NDUpdateAppointment,
  val event: AppointmentUpdatedEvent,
  val alreadySent: Boolean = false,
)
