package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import jakarta.transaction.Transactional
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.data.domain.Page
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.Pageable
import org.springframework.data.domain.Sort
import org.springframework.data.jpa.support.PageableUtils
import org.springframework.data.repository.findByIdOrNull
import org.springframework.http.HttpStatus
import org.springframework.retry.annotation.Retryable
import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClientResponseException
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.CommunityPaybackAndDeliusClient
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAdjustment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAdjustmentReferenceRequest
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDAdjustmentType
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.IdGenerator
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validated
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.map
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.validate
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AdjustmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AdjustmentFilterTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAdjustmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.BadRequestException
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.ConflictException
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventTriggerType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentEventType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentReasonEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AdjustmentIdGenerator.AutomatedAdjustmentProperties
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AdjustmentIdGenerator.DeleteAdjustmentProperties
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AdjustmentIdGenerator.ManualAdjustmentProperties
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AdjustmentValidationService.AdjustmentValidationContext
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.AdjustmentCreatedEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.AdjustmentDeletedEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.SpringEventPublisher
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toNDAdjustmentRequest
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.UUID

@Service
class AdjustmentService(
  private val adjustmentValidationService: AdjustmentValidationService,
  private val communityPaybackAndDeliusClient: CommunityPaybackAndDeliusClient,
  private val clock: Clock,
  private val springEventPublisher: SpringEventPublisher,
  private val adjustmentIdGenerator: AdjustmentIdGenerator,
  private val adjustmentEntityRepository: AdjustmentEntityRepository,
  private val adjustmentEventEntityRepository: AdjustmentEventEntityRepository,
  private val adjustmentReasonEntityRepository: AdjustmentReasonEntityRepository,
  private val appointmentEntityRepository: AppointmentEntityRepository,
  private val offenderService: OffenderService,
) {
  private val logger = LoggerFactory.getLogger(AdjustmentService::class.java)

  fun getAdjustment(adjustmentId: UUID): AdjustmentDto? = try {
    communityPaybackAndDeliusClient.getAdjustment(adjustmentId).toDto()
  } catch (_: WebClientResponseException.NotFound) {
    null
  }

  fun getAdjustments(crn: String, eventNumber: Int) = communityPaybackAndDeliusClient.getAdjustments(crn, eventNumber).adjustments.map { it.toDto() }

  fun getAdjustments(crn: String, eventNumber: Int, pageable: Pageable, type: AdjustmentFilterTypeDto? = null): Page<AdjustmentDto> {
    val allAdjustments = communityPaybackAndDeliusClient.getAdjustments(crn, eventNumber).adjustments.filter {
      when (type) {
        AdjustmentFilterTypeDto.TRAVEL_TIME -> it.reason.code == "TTX"
        AdjustmentFilterTypeDto.OTHER -> it.reason.code != "TTX"
        null -> true
      }
    }

    val offset = PageableUtils.getOffsetAsInteger(pageable)

    val comparator = pageable.sort.mapNotNull { order ->
      when (order.property) {
        "type" -> Comparator.comparing<NDAdjustment, NDAdjustmentType> { it.type }
        "date" -> Comparator.comparing<NDAdjustment, LocalDate> { it.date }
        "reason" -> Comparator.comparing<NDAdjustment, String> { it.reason.name }
        "minutes" -> Comparator.comparing<NDAdjustment, Int> { it.minutes }
        else -> null
      }?.let {
        when (order.direction) {
          Sort.Direction.ASC -> it
          Sort.Direction.DESC -> it.reversed()
        }
      }
    }.reduce { acc, comparator -> acc.then(comparator) }

    val adjustments = allAdjustments.sortedWith(comparator).drop(offset).take(pageable.pageSize).map { it.toDto() }

    return PageImpl(adjustments, pageable, allAdjustments.size.toLong())
  }

  @Retryable(retryFor = [DataIntegrityViolationException::class], maxAttempts = 3)
  @Transactional
  fun importAdjustment(upwDetailsId: UnpaidWorkDetailsIdDto, deliusAdjustmentId: Long): AdjustmentDto? {
    adjustmentEntityRepository.findByDeliusId(deliusAdjustmentId)?.let { existing ->
      return existing.takeIf { it.belongsTo(upwDetailsId) }?.toDto()
    }

    val createEvent = adjustmentEventEntityRepository.findByDeliusAdjustmentIdAndEventType(deliusAdjustmentId, AdjustmentEventType.CREATE)
    val deliusAdjustment = findDeliusAdjustment(upwDetailsId, deliusAdjustmentId) ?: return null
    val adjustment = persistDeliusAdjustment(upwDetailsId, deliusAdjustment, createEvent)
    if (!adjustment.belongsTo(upwDetailsId)) return null

    when {
      deliusAdjustment.reference != null && deliusAdjustment.reference != adjustment.id ->
        throw ConflictException("Delius adjustment $deliusAdjustmentId already has a different reference")
      deliusAdjustment.reference == null -> linkDeliusAdjustment(adjustment)
    }
    return adjustment.toDto()
  }

  private fun AdjustmentEntity.belongsTo(upwDetailsId: UnpaidWorkDetailsIdDto) = crn == upwDetailsId.crn && deliusEventNumber == upwDetailsId.deliusEventNumber

  private fun findDeliusAdjustment(upwDetailsId: UnpaidWorkDetailsIdDto, deliusAdjustmentId: Long): NDAdjustment? = try {
    communityPaybackAndDeliusClient.getAdjustments(upwDetailsId.crn, upwDetailsId.deliusEventNumber).adjustments
      .firstOrNull { it.id == deliusAdjustmentId }
  } catch (_: WebClientResponseException.NotFound) {
    null
  }

  private fun persistDeliusAdjustment(
    upwDetailsId: UnpaidWorkDetailsIdDto,
    adjustment: NDAdjustment,
    createEvent: AdjustmentEventEntity?,
  ): AdjustmentEntity {
    val reference = createEvent?.id ?: adjustment.reference ?: UUID.randomUUID()
    adjustmentEntityRepository.findByIdOrNull(reference)?.let { existing ->
      if (existing.deliusId != adjustment.id) {
        throw ConflictException("Community Payback reference $reference belongs to a different Delius adjustment")
      }
      return existing
    }

    val reason = adjustmentReasonEntityRepository.findByDeliusCode(adjustment.reason.code)
      ?: throw BadRequestException("Unknown Delius adjustment reason '${adjustment.reason.code}'")

    return adjustmentEntityRepository.saveAndFlush(
      AdjustmentEntity(
        id = reference,
        deliusId = adjustment.id,
        crn = upwDetailsId.crn,
        deliusEventNumber = upwDetailsId.deliusEventNumber,
        type = AdjustmentType.valueOf(adjustment.type.name),
        minutes = adjustment.minutes,
        date = adjustment.date,
        reason = reason,
        appointment = createEvent?.appointment,
      ),
    )
  }

  private fun linkDeliusAdjustment(adjustment: AdjustmentEntity) {
    try {
      communityPaybackAndDeliusClient.setAdjustmentReference(adjustment.deliusId, NDAdjustmentReferenceRequest(adjustment.id))
    } catch (_: WebClientResponseException.Conflict) {
      throw ConflictException("Could not link Delius adjustment ${adjustment.deliusId} to reference ${adjustment.id}")
    }
  }

  @Transactional
  fun createManualAdjustment(
    upwDetailsId: UnpaidWorkDetailsIdDto,
    createAdjustment: CreateAdjustmentDto,
    username: String,
    idempotencyKey: String,
  ): Validated<AdjustmentDto> {
    if (idempotencyKey.isBlank()) throw BadRequestException("Idempotency-Key must not be blank")
    val adjustmentId = adjustmentIdGenerator.generateId(ManualAdjustmentProperties(upwDetailsId, createAdjustment, idempotencyKey))
    adjustmentEntityRepository.findByIdOrNull(adjustmentId)?.let { return Validated.Passed(it.toDto(), ValidationResult.success()) }
    // An orphan can affect Delius totals, so remove it before validating the remaining time.
    deleteOrphanedAdjustmentIfExists(adjustmentId)
    return createAdjustment(upwDetailsId, createAdjustment, username, AdjustmentEventTriggerType.APPOINTMENT_TASK, adjustmentId)
  }

  @Transactional
  fun createAdjustment(
    upwDetailsId: UnpaidWorkDetailsIdDto,
    createAdjustment: CreateAdjustmentDto,
    username: String,
    adjustmentEventTriggerType: AdjustmentEventTriggerType,
    manualAdjustmentId: UUID? = null,
    enforceRemainingRequirement: Boolean = true,
    skipIfExceedsRemainingRequirement: Boolean = false,
  ): Validated<AdjustmentDto> {
    val validationContext = createContext(createAdjustment, upwDetailsId, username, adjustmentEventTriggerType, enforceRemainingRequirement)

    // The adjustment is not created, and nothing is reported to the caller
    if (skipIfExceedsRemainingRequirement && validationContext.exceedsRemainingAllowance(createAdjustment)) {
      logger.info("Skipping adjustment for ${upwDetailsId.crn} because it exceeds the remaining requirement time")
      return Validated.Passed(null, ValidationResult.success())
    }

    val validationResult = createAdjustment.validate(adjustmentValidationService, validationContext)

    return validationResult.map {
      val adjustmentId = when (adjustmentEventTriggerType) {
        AdjustmentEventTriggerType.APPOINTMENT_TASK -> requireNotNull(manualAdjustmentId) { "Manual adjustments require a submission reference" }
        AdjustmentEventTriggerType.AUTOMATED_TRAVEL_TIME -> generateAutomatedAdjustmentId(validationContext, adjustmentEventTriggerType)
      }

      if (adjustmentEventTriggerType == AdjustmentEventTriggerType.AUTOMATED_TRAVEL_TIME) {
        deleteOrphanedAdjustmentIfExists(adjustmentId)
      }

      val (crn, deliusEventNumber) = upwDetailsId
      val reason = requireNotNull(validationContext.reason)
      val request = createAdjustment.toNDAdjustmentRequest(
        crn = crn,
        deliusEventNumber = deliusEventNumber,
        reason = reason,
        reference = adjustmentId,
        dateOfAdjustment = createAdjustment.adjustmentDate ?: LocalDate.now(clock),
      )
      val deliusAdjustmentId = communityPaybackAndDeliusClient.postAdjustments(username, listOf(request)).single().id

      val adjustment = adjustmentEntityRepository.save(
        AdjustmentEntity(
          id = adjustmentId,
          deliusId = deliusAdjustmentId,
          crn = crn,
          deliusEventNumber = deliusEventNumber,
          type = when (request.type) {
            NDAdjustmentType.POSITIVE -> AdjustmentType.POSITIVE
            NDAdjustmentType.NEGATIVE -> AdjustmentType.NEGATIVE
          },
          minutes = request.minutes,
          date = request.date,
          reason = reason,
          appointment = validationContext.appointment,
        ),
      )

      springEventPublisher.publishEvent(
        AdjustmentCreatedEvent(
          adjustmentEntity = adjustment,
          trigger = AdjustmentEventTrigger(
            triggeredAt = OffsetDateTime.now(clock),
            triggerType = adjustmentEventTriggerType,
            triggeredBy = validationContext.appointment?.id.toString(),
          ),
        ),
      )

      communityPaybackAndDeliusClient.getAdjustment(adjustment.id).toDto()
    }
  }

  private fun AdjustmentValidationContext.exceedsRemainingAllowance(createAdjustment: CreateAdjustmentDto) = remainingMinutesAllowance?.let { Duration.ofMinutes(createAdjustment.minutes.toLong()) > it } == true

  private fun createContext(
    value: CreateAdjustmentDto,
    upwDetailsId: UnpaidWorkDetailsIdDto,
    username: String,
    adjustmentEventTriggerType: AdjustmentEventTriggerType,
    enforceRemainingRequirement: Boolean,
  ): AdjustmentValidationContext {
    val reason = adjustmentReasonEntityRepository.findByIdOrNull(value.adjustmentReasonId)
    val appointment = value.appointmentId?.let { appointmentEntityRepository.findByIdOrNull(it) }
    val unpaidWorkDetails = offenderService.ensureUnpaidWorkDetailsExist(upwDetailsId, username)

    val remainingMinutesAllowance = unpaidWorkDetails?.takeIf { enforceRemainingRequirement }?.let {
      val requiredTime = Duration.ofMinutes(it.requiredMinutes + it.adjustments)
      val completedTime = Duration.ofMinutes(it.completedMinutes)

      requiredTime - completedTime
    }

    return AdjustmentValidationContext(
      upwDetailsId = upwDetailsId,
      username = username,
      reason = reason,
      appointment = appointment,
      unpaidWorkDetails = unpaidWorkDetails,
      remainingMinutesAllowance = remainingMinutesAllowance,
      automatedTravelTime = adjustmentEventTriggerType == AdjustmentEventTriggerType.AUTOMATED_TRAVEL_TIME,
    )
  }

  @Transactional
  fun deleteAdjustment(
    adjustmentId: UUID,
    username: String,
  ): DeleteAdjustmentResult = deleteAdjustment(adjustmentId, username, AdjustmentEventTriggerType.APPOINTMENT_TASK)

  @Transactional
  fun deleteAdjustment(
    adjustmentId: UUID,
    username: String,
    adjustmentEventTriggerType: AdjustmentEventTriggerType,
  ): DeleteAdjustmentResult {
    val eventId = adjustmentIdGenerator.generateId(DeleteAdjustmentProperties(adjustmentId))

    val eventToDelete = adjustmentEventEntityRepository.findByIdOrNull(adjustmentId)
    val adjustment = adjustmentEntityRepository.findByIdOrNull(adjustmentId) ?: eventToDelete?.adjustment
    if (adjustment == null && eventToDelete == null) {
      logger.warn("Could not find an adjustment or adjustment CREATE event with ID {}", adjustmentId)
      return DeleteAdjustmentResult.NotFound
    }

    try {
      communityPaybackAndDeliusClient.deleteAdjustment(adjustmentId)
    } catch (_: WebClientResponseException.NotFound) {
      logger.warn("Could not delete adjustment with reference {} from NDelius", adjustmentId)
      return DeleteAdjustmentResult.NotFound
    } catch (e: WebClientResponseException) {
      return DeleteAdjustmentResult.Failed(e)
    }

    springEventPublisher.publishEvent(
      AdjustmentDeletedEvent(
        id = eventId,
        eventToDelete = eventToDelete,
        adjustment = adjustment,
        trigger = AdjustmentEventTrigger(
          triggeredAt = OffsetDateTime.now(clock),
          triggerType = adjustmentEventTriggerType,
          triggeredBy = username,
        ),
      ),
    )

    return DeleteAdjustmentResult.Success
  }

  @EventListener
  fun rollbackAdjustment(
    rollbackEvent: CommunityPaybackSpringEvent.NDeliusRollbackRequired,
  ) {
    val event = rollbackEvent.event
    // A committed local record may belong to a successful retry and must be preserved.
    if (event is AdjustmentCreatedEvent && !adjustmentEntityRepository.existsById(event.adjustmentEntity.id)) {
      communityPaybackAndDeliusClient.deleteAdjustment(event.adjustmentEntity.id)
    }
  }

  /**
   * Automated adjustments can be deleted and re-created for the same appointment, so their ID can't
   * be derived from the request alone (it would clash with the previous adjustment's history).
   *
   * Instead, the ID is derived from the appointment's NDelius ID and the number of automated adjustments
   * previously created for it. The NDelius ID is used rather than our appointment ID because the latter
   * is randomly generated when we first record an appointment, and would differ on retry if that first
   * attempt is rolled back. A failed attempt is rolled back without recording a CREATE event, so a retry produces
   * the same ID (allowing [deleteOrphanedAdjustmentIfExists] to clean up anything left in NDelius), whilst
   * each successful creation moves the next ID on.
   */
  private fun generateAutomatedAdjustmentId(
    validationContext: AdjustmentValidationContext,
    triggerType: AdjustmentEventTriggerType,
  ): UUID {
    val appointment = requireNotNull(validationContext.appointment) { "Automated adjustments must be linked to an appointment" }
    return adjustmentIdGenerator.generateId(
      AutomatedAdjustmentProperties(
        appointmentDeliusId = appointment.deliusId,
        triggerType = triggerType.name,
        previousCreations = adjustmentEventEntityRepository.countByAppointmentAndEventTypeAndTriggerType(
          appointment = appointment,
          eventType = AdjustmentEventType.CREATE,
          triggerType = triggerType,
        ),
      ),
    )
  }

  private fun deleteOrphanedAdjustmentIfExists(reference: UUID) {
    try {
      communityPaybackAndDeliusClient.deleteAdjustment(reference)
    } catch (e: WebClientResponseException) {
      if (e.statusCode != HttpStatus.NOT_FOUND) {
        throw e
      }
    }
  }
}

sealed interface DeleteAdjustmentResult {
  object NotFound : DeleteAdjustmentResult
  data class Failed(val exception: WebClientResponseException) : DeleteAdjustmentResult
  object Success : DeleteAdjustmentResult
}

interface AdjustmentIdGenerator {
  fun generateId(manualAdjustment: ManualAdjustmentProperties): UUID
  fun generateId(deleteAdjustment: DeleteAdjustmentProperties): UUID
  fun generateId(automatedAdjustment: AutomatedAdjustmentProperties): UUID
  data class DeleteAdjustmentProperties(val id: UUID)

  data class ManualAdjustmentProperties(
    val upwDetailsId: UnpaidWorkDetailsIdDto,
    val request: CreateAdjustmentDto,
    val idempotencyKey: String,
  )

  data class AutomatedAdjustmentProperties(
    val appointmentDeliusId: Long,
    val triggerType: String,
    val previousCreations: Long,
  )
}

@Service
class DefaultAdjustmentIdGenerator : AdjustmentIdGenerator {
  override fun generateId(manualAdjustment: ManualAdjustmentProperties): UUID {
    val (upwDetailsId, request, idempotencyKey) = manualAdjustment
    // Scope keys to the sentence and body, matching the filter's changed-body behaviour.
    // Length prefixes keep arbitrary key contents unambiguous.
    val properties = listOf(
      upwDetailsId.crn,
      upwDetailsId.deliusEventNumber,
      request.taskId,
      request.type,
      request.minutes,
      request.adjustmentReasonId,
      request.adjustmentDate,
      request.appointmentId,
      idempotencyKey,
    ).joinToString("") { value -> value?.toString().orEmpty().let { "${it.length}:$it" } }
    return UUID.nameUUIDFromBytes("community-payback:manual-adjustment:v1:$properties".toByteArray(Charsets.UTF_8))
  }
  override fun generateId(deleteAdjustment: AdjustmentIdGenerator.DeleteAdjustmentProperties) = IdGenerator(AdjustmentIdGenerator.DeleteAdjustmentProperties::class).generateId(deleteAdjustment)
  override fun generateId(automatedAdjustment: AdjustmentIdGenerator.AutomatedAdjustmentProperties): UUID {
    val name = "community-payback:automated-adjustment:v1:" +
      "${automatedAdjustment.appointmentDeliusId}:${automatedAdjustment.previousCreations}:${automatedAdjustment.triggerType}"
    return UUID.nameUUIDFromBytes(name.toByteArray(Charsets.UTF_8))
  }
}
