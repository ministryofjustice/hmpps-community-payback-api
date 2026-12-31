package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import jakarta.transaction.Transactional
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.support.TransactionTemplate
import org.springframework.web.reactive.function.client.WebClientResponseException
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.CommunityPaybackAndDeliusClient
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpdateAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpdateAppointmentItem
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpdateAppointments
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validated
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidatedException
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResultItem
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.map
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.validate
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectTypeGroupDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.ConflictException
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.InternalServerErrorException
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntityRepository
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
  private val appointmentEntityRepository: AppointmentEntityRepository,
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
  ): Validated<AppointmentUpdatedEvent?> = buildUpdate(existingAppointment, update, trigger, PendingCredits()).map { prepared ->
    if (!prepared!!.alreadySent) {
      updateDelius(prepared)
      prepared.event.appointmentEntity.date = prepared.event.updateDto.date
      springEventPublisher.publishEvent(prepared.event)
    }
    prepared.event
  }

  /**
   * Applies previously prepared updates to Delius using a single bulk call, then
   * publishes the update events. No events are published if the Delius call fails.
   *
   * Appointments are prepared outside of this transaction, so their entities are reloaded
   * here to ensure changes made by event listeners are persisted. A failure publishing the
   * events is thrown as a [BulkUpdateEventPublicationException] so it can't be mistaken for
   * Delius rejecting the bulk call
   */
  @Transactional
  @SuppressWarnings("detekt:SwallowedException")
  fun applyPreparedUpdates(projectCode: String, prepared: List<PreparedAppointmentUpdate>) {
    communityPaybackAndDeliusClient.updateAppointments(
      projectCode = projectCode,
      request = NDUpdateAppointments(
        prepared.map { NDUpdateAppointmentItem(it.event.updateDto.deliusId, it.deliusUpdate) },
      ),
    )
    try {
      prepared.forEach { springEventPublisher.publishEvent(it.managedEvent()) }
    } catch (e: WebClientResponseException) {
      throw BulkUpdateEventPublicationException(
        "Appointments were updated in Delius but publishing the update events failed: ${e.message}",
        e,
      )
    }
  }

  private fun PreparedAppointmentUpdate.managedEvent() = event.copy(
    appointmentEntity = appointmentEntityRepository.findByDeliusId(existingAppointment.id) ?: event.appointmentEntity,
  )

  /**
   * Validates the update and assembles everything required to apply it, without
   * making any changes in Delius. The returned value is null if the update is
   * logically identical to the most recent update and so doesn't need applying.
   *
   * When preparing several updates before any are applied, [pendingCredits] must hold the
   * credit from the updates already prepared, so they can't each use the same remaining allowance
   */
  fun prepareUpdate(
    existingAppointment: AppointmentDto,
    update: UpdateAppointmentDto,
    trigger: AppointmentEventTrigger,
    pendingCredits: PendingCredits,
  ): Validated<PreparedAppointmentUpdate?> = buildUpdate(existingAppointment, update, trigger, pendingCredits).map { prepared ->
    prepared!!.takeUnless { it.alreadySent }
  }

  private fun buildUpdate(
    existingAppointment: AppointmentDto,
    update: UpdateAppointmentDto,
    trigger: AppointmentEventTrigger,
    pendingCredits: PendingCredits,
  ): Validated<PreparedAppointmentUpdate> = getValidatedUpdate(existingAppointment, update, pendingCredits).map { appointmentToUpdate ->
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
    pendingCredits: PendingCredits,
  ): Validated<AppointmentToUpdate> {
    val upwDetailsId = UnpaidWorkDetailsIdDto(existingAppointment.offender.crn, existingAppointment.deliusEventNumber)
    val unpaidWorkDetailsWithName = offenderService.getUnpaidWorkDetailsWithName(upwDetailsId)
      ?.let { it.copy(unpaidWorkDetails = it.unpaidWorkDetails?.let { details -> pendingCredits.applyTo(upwDetailsId, details) }) }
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

class BulkUpdateEventPublicationException(message: String, cause: Throwable) : RuntimeException(message, cause)

/**
 * Credit from updates that have been prepared but not yet applied in Delius, keyed by
 * offender and event. Allowances in Delius don't reflect these yet, so they are applied
 * to the unpaid work details used to validate later updates in the same batch
 */
class PendingCredits {
  private val credited = mutableMapOf<UnpaidWorkDetailsIdDto, Long>()
  private val eteCredited = mutableMapOf<UnpaidWorkDetailsIdDto, Long>()

  fun record(prepared: PreparedAppointmentUpdate) {
    val existing = prepared.existingAppointment
    val id = UnpaidWorkDetailsIdDto(existing.offender.crn, existing.deliusEventNumber)
    val newCredit = prepared.event.minutesToCredit?.toMinutes() ?: 0L
    val existingCredit = existing.minutesCredited ?: 0L
    credited.merge(id, newCredit - existingCredit, Long::plus)

    val newEteCredit = if (prepared.event.project.projectType.group == ProjectTypeGroupDto.ETE) newCredit else 0L
    val existingEteCredit = if (existing.projectType?.group == ProjectTypeGroupDto.ETE) existingCredit else 0L
    eteCredited.merge(id, newEteCredit - existingEteCredit, Long::plus)
  }

  fun applyTo(id: UnpaidWorkDetailsIdDto, details: UnpaidWorkDetailsDto): UnpaidWorkDetailsDto {
    val all = credited[id] ?: 0L
    val ete = eteCredited[id] ?: 0L
    return details.copy(
      completedMinutes = details.completedMinutes + all,
      completedEteMinutes = details.completedEteMinutes + ete,
      remainingEteMinutes = details.remainingEteMinutes - ete,
    )
  }
}
