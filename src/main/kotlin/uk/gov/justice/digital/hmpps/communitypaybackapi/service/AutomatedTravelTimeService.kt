package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import jakarta.transaction.Transactional
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.context.event.EventListener
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validated
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResultItem
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.orThrow
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAdjustmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAdjustmentTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.InternalServerErrorException
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventTriggerType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentReasonEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEventTriggerType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ProjectTypeGroup
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.AppointmentCreatedEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.AppointmentUpdatedEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.SentryService
import java.time.Clock

@Service
@ConditionalOnProperty(name = ["adjustments.automated-travel-time.enabled"], havingValue = "true")
class AutomatedTravelTimeService(
  private val adjustmentService: AdjustmentService,
  @Value("\${adjustments.automated-travel-time.provider-codes:}") private val providerCodes: List<String>,
  private val clock: Clock,
  private val adjustmentEventEntityRepository: AdjustmentEventEntityRepository,
  private val adjustmentReasonEntityRepository: AdjustmentReasonEntityRepository,
  private val sentryService: SentryService,
) {
  companion object {
    const val TRAVEL_TIME_REASON_CODE = "TTX"
    const val TRAVEL_TIME_MINUTES = 60
    private const val TRAVEL_TIME_EXCEEDS_REQUIREMENT_CODE = "TRAVEL_TIME_EXCEEDS_REMAINING_REQUIREMENT_TIME"

    private val log = LoggerFactory.getLogger(AutomatedTravelTimeService::class.java)
  }

  @EventListener
  @Transactional(Transactional.TxType.REQUIRED)
  fun onAppointmentCreated(event: AppointmentCreatedEvent) = processAppointmentAttendance(
    appointment = event.appointmentEntity,
    project = event.project,
    outcome = event.contactOutcome,
    username = event.trigger.triggeredBy,
    triggerType = event.trigger.triggerType,
  )

  @EventListener
  @Transactional(Transactional.TxType.REQUIRED)
  fun onAppointmentUpdated(event: AppointmentUpdatedEvent) = processAppointmentAttendance(
    appointment = event.appointmentEntity.apply { date = event.updateDto.date },
    project = event.project,
    outcome = event.contactOutcome,
    username = event.trigger.triggeredBy,
    triggerType = event.trigger.triggerType,
    errorCollector = event.sideEffectErrors,
  )

  private fun processAppointmentAttendance(
    appointment: AppointmentEntity,
    project: ProjectDto,
    outcome: ContactOutcomeEntity?,
    username: String,
    triggerType: AppointmentEventTriggerType,
    errorCollector: MutableList<ValidationResultItem>? = null,
  ) {
    if (project.providerCode !in providerCodes) return
    if (!project.supportsTravelTime()) return

    val existingCreateEvent = findExistingTravelTimeCreateEvent(appointment)

    if (outcome?.attended == true) {
      if (existingCreateEvent == null) {
        createTravelTimeAdjustment(appointment, username, triggerType, errorCollector)
      }
      return
    }

    if (existingCreateEvent != null) {
      deleteTravelTimeAdjustment(existingCreateEvent, username)
    }
  }

  private fun findExistingTravelTimeCreateEvent(appointment: AppointmentEntity) = adjustmentEventEntityRepository.findNondeletedCreateEvents(
    appointment = appointment,
    triggerType = AdjustmentEventTriggerType.AUTOMATED_TRAVEL_TIME,
  ).firstOrNull()

  @SuppressWarnings("TooGenericExceptionCaught")
  private fun createTravelTimeAdjustment(
    appointment: AppointmentEntity,
    username: String,
    triggerType: AppointmentEventTriggerType,
    errorCollector: MutableList<ValidationResultItem>?,
  ) {
    try {
      val travelTimeReason = adjustmentReasonEntityRepository.findByDeliusCode(TRAVEL_TIME_REASON_CODE)
        ?: error("Could not find adjustment reason with code '$TRAVEL_TIME_REASON_CODE'")

      val result = adjustmentService.createAdjustment(
        upwDetailsId = UnpaidWorkDetailsIdDto(appointment.crn, appointment.deliusEventNumber),
        createAdjustment = CreateAdjustmentDto(
          taskId = null,
          type = CreateAdjustmentTypeDto.Negative,
          minutes = TRAVEL_TIME_MINUTES,
          adjustmentReasonId = travelTimeReason.id,
          adjustmentDate = appointment.date,
          appointmentId = appointment.id,
        ),
        username = username,
        adjustmentEventTriggerType = AdjustmentEventTriggerType.AUTOMATED_TRAVEL_TIME,
        enforceRemainingRequirement = triggerType in setOf(AppointmentEventTriggerType.USER, AppointmentEventTriggerType.SUPERVISOR_USER),
        // Supervisors are not shown an error, the adjustment is just not created
        skipIfExceedsRemainingRequirement = triggerType == AppointmentEventTriggerType.SUPERVISOR_USER,
      )

      // The appointment update is kept, the caller is just told the travel time was not applied
      if (result is Validated.Failed && errorCollector != null && result.result.errors.all { it.code == TRAVEL_TIME_EXCEEDS_REQUIREMENT_CODE }) {
        errorCollector += result.result.errors
        return
      }
      result.orThrow()
    } catch (exception: Exception) {
      val message = "Failed to create automated travel time adjustment for Delius appointment ${appointment.deliusId}"
      log.error(message, exception)
      sentryService.captureException(IllegalStateException(message, exception))
      throw exception
    }
  }

  private fun deleteTravelTimeAdjustment(
    createEvent: AdjustmentEventEntity,
    username: String,
  ) {
    val result = adjustmentService.deleteAdjustment(
      createEvent.id,
      username,
      AdjustmentEventTriggerType.AUTOMATED_TRAVEL_TIME,
    )
    if (result is DeleteAdjustmentResult.Failed) {
      throw InternalServerErrorException(
        "Failed to delete travel time adjustment '${createEvent.id}'. Upstream response is '${result.exception.responseBodyAsString}'",
      )
    }
  }

  private fun ProjectDto.supportsTravelTime() = projectType.group
    ?.let { ProjectTypeGroup.fromDto(it).travelTimeSupported } == true
}
