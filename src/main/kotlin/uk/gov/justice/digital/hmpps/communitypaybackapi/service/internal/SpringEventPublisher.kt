package uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal

import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResultItem
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionResolutionTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PickUpLocationDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentTaskStatus
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentTaskType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AdjustmentEventTrigger
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventTrigger
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

@Service
class SpringEventPublisher(
  val applicationEventPublisher: ApplicationEventPublisher,
) {

  /**
   * publish a synchronously consumed event
   */
  fun publishEvent(event: CommunityPaybackSpringEvent) {
    applicationEventPublisher.publishEvent(event)
  }
}

sealed interface CommunityPaybackSpringEvent {
  sealed interface DoesNotSupportRollbackEvent : CommunityPaybackSpringEvent

  data class AppointmentCreatedEvent(
    val createDto: CreateAppointmentDto,
    val project: ProjectDto,
    val pickUpLocation: PickUpLocationDto?,
    val contactOutcome: ContactOutcomeEntity?,
    val minutesToCredit: Duration?,
    val appointmentEntity: AppointmentEntity,
    val trigger: AppointmentEventTrigger,
  ) : CommunityPaybackSpringEvent {
    companion object
  }

  data class AdjustmentCreatedEvent(
    val adjustmentEntity: AdjustmentEntity,
    val trigger: AdjustmentEventTrigger,
  ) : CommunityPaybackSpringEvent {
    companion object
  }

  data class AdjustmentDeletedEvent(
    val id: UUID,
    val eventToDelete: AdjustmentEventEntity?,
    val trigger: AdjustmentEventTrigger,
    val adjustment: AdjustmentEntity? = eventToDelete?.adjustment,
  ) : CommunityPaybackSpringEvent {
    init {
      require(adjustment != null || eventToDelete != null)
    }

    val deliusAdjustmentId get() = adjustment?.deliusId ?: requireNotNull(eventToDelete).deliusAdjustmentId
    val appointment get() = adjustment?.appointment ?: eventToDelete?.appointment
    val adjustmentType get() = adjustment?.type ?: requireNotNull(eventToDelete).adjustmentType
    val adjustmentMinutes get() = adjustment?.minutes ?: requireNotNull(eventToDelete).adjustmentMinutes
    val adjustmentDate get() = adjustment?.date ?: requireNotNull(eventToDelete).adjustmentDate
    val adjustmentReason get() = adjustment?.reason ?: requireNotNull(eventToDelete).adjustmentReason

    companion object
  }

  data class AppointmentUpdatedEvent(
    val updateDto: UpdateAppointmentDto,
    val project: ProjectDto,
    val pickUpLocation: PickUpLocationDto?,
    val contactOutcome: ContactOutcomeEntity?,
    val minutesToCredit: Duration?,
    val appointmentEntity: AppointmentEntity,
    val existingAppointment: AppointmentDto,
    val trigger: AppointmentEventTrigger,
  ) : CommunityPaybackSpringEvent {
    /** Errors from side effects of the update. The update itself is still applied, but the caller should be told. */
    val sideEffectErrors = mutableListOf<ValidationResultItem>()

    companion object
  }

  data class CourseCompletionReceivedEvent(
    val attempts: Int?,
    val courseName: String,
    val courseType: String,
    val provider: String,
    val region: String,
    val triggeredAt: OffsetDateTime,
    val triggeredBy: String,
  ) : CommunityPaybackSpringEvent,
    DoesNotSupportRollbackEvent {
    companion object
  }

  data class CourseCompletionProcessedEvent(
    val crn: String?,
    val externalReference: String,
    val resolutionType: CourseCompletionResolutionTypeDto,
    val triggeredAt: OffsetDateTime,
    val triggeredBy: String,
  ) : CommunityPaybackSpringEvent {
    companion object
  }

  data class AppointmentTaskCreatedEvent(
    val crn: String,
    val deliusAppointmentId: Long,
    val taskType: AppointmentTaskType,
    val triggeredAt: OffsetDateTime,
    val triggeredBy: String,
  ) : CommunityPaybackSpringEvent {
    companion object
  }

  data class AppointmentTaskUpdatedEvent(
    val crn: String,
    val deliusAppointmentId: Long,
    val taskType: AppointmentTaskType,
    val taskStatus: AppointmentTaskStatus,
    val decision: String?,
    val triggeredAt: OffsetDateTime,
    val triggeredBy: String,
  ) : CommunityPaybackSpringEvent {
    companion object
  }

  /**
   * Used to indicate that any NDelius entities/changes applied for a
   * prior event should be rolled back. This will typically be raised
   * when the corresponding thread of execution cannot complete
   * (e.g. database transaction fails to commit)
   *
   * The handler function should _not_ be transacted to minimise the
   * chance of failure (and this shouldn't be required anyway if
   * just dealing with NDelius)
   */
  data class NDeliusRollbackRequired(
    val event: CommunityPaybackSpringEvent,
  ) : CommunityPaybackSpringEvent
}
