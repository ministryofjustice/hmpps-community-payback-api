package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import jakarta.transaction.Transactional
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClientResponseException
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.CommunityPaybackAndDeliusClient
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpdateAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpdateAppointmentItem
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpdateAppointments
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validated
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
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.AppointmentUpdatedEvent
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
  private val appointmentEntityRepository: AppointmentEntityRepository,
) {
  private companion object {
    private val log = LoggerFactory.getLogger(this::class.java)
  }

  @Transactional
  fun updateAppointment(
    existingAppointment: AppointmentDto,
    update: UpdateAppointmentDto,
    trigger: AppointmentEventTrigger,
  ): Validated<Unit> = prepareUpdate(existingAppointment, update, trigger, PendingCredits()).map { prepared ->
    if (prepared != null) {
      updateDelius(prepared)
      springEventPublisher.publishEvent(prepared.event)
    }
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
  ): Validated<PreparedAppointmentUpdate?> = getValidatedUpdate(existingAppointment, update, pendingCredits).map { appointmentToUpdate ->
    val existingAppointment = existingAppointment.withPickUpClearedIfTeamChanged(appointmentToUpdate!!)
    val appointmentEntity = appointmentRetrievalService.getOrCreateAppointmentEntity(existingAppointment, appointmentToUpdate.ctx.offenderName)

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

    if (appointmentEventService.hasUpdateAlreadyBeenSent(updateEventDetails)) {
      log.debug("Not applying update for appointment ${appointmentToUpdate.dto.deliusId} because the most recent update is logically identical")
      null
    } else {
      PreparedAppointmentUpdate(
        existingAppointment = existingAppointment,
        deliusUpdate = appointmentToUpdate.dto.toNDUpdateAppointment(
          existingAppointment,
          appointmentToUpdate.ctx.contactOutcome.value?.code,
          appointmentToUpdate.ctx.timeToCredit,
        ),
        event = updateEventDetails,
      )
    }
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
    val ctx = AppointmentValidationService.AppointmentValidationContext.Update(existingAppointment, unpaidWorkDetailsWithName)

    return update.validate(updateAppointmentValidationService, ctx).map { AppointmentToUpdate(it!!, ctx) }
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

  private data class AppointmentToUpdate(val dto: UpdateAppointmentDto, val ctx: AppointmentValidationService.AppointmentValidationContext.Update)
}

class PreparedAppointmentUpdate(
  val existingAppointment: AppointmentDto,
  val deliusUpdate: NDUpdateAppointment,
  val event: AppointmentUpdatedEvent,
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
