package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import jakarta.transaction.Transactional
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClientResponseException
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.CommunityPaybackAndDeliusClient
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpdateAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validated
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.map
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.validate
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.ConflictException
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.InternalServerErrorException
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
) {
  private companion object {
    private val log = LoggerFactory.getLogger(this::class.java)
  }

  @Transactional
  fun updateAppointment(
    existingAppointment: AppointmentDto,
    update: UpdateAppointmentDto,
    trigger: AppointmentEventTrigger,
  ): Validated<Unit> = prepareUpdate(existingAppointment, update, trigger).map { prepared ->
    if (prepared != null) {
      updateDelius(prepared)
      springEventPublisher.publishEvent(prepared.event)
    }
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
  ): Validated<PreparedAppointmentUpdate?> = getValidatedUpdate(existingAppointment, update).map { appointmentToUpdate ->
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
  ): Validated<AppointmentToUpdate> {
    val unpaidWorkDetailsWithName = offenderService.getUnpaidWorkDetailsWithName(
      UnpaidWorkDetailsIdDto(existingAppointment.offender.crn, existingAppointment.deliusEventNumber),
    )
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
