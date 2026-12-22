package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Value
import org.springframework.dao.PessimisticLockingFailureException
import org.springframework.data.domain.Page
import org.springframework.data.domain.Pageable
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.badRequest
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResultItem
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.orThrow
import uk.gov.justice.digital.hmpps.communitypaybackapi.config.CourseCompletionVisibilityConfig
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionCreditTimeDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionDraftResolutionDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionRecommendationDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionResolutionDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionResolutionTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.DeliusAppointmentIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.EteCourseCompletionEventDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.EteCourseCompletionResolutionStatusDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.EteCourseCompletionShowCourseFailuresDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectTypeGroupDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.BadRequestException
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.ConflictException
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEventTriggerType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntityRepository.CourseFailureFilter
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntityRepository.ResolutionStatus
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventResolutionRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.listener.EducationCourseCompletionMessage
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.EteValidationService.CourseCompletionValidationContext
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.CourseCompletionProcessedEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.CourseCompletionReceivedEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.SpringEventPublisher
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.EteMappers
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toDto
import java.time.Duration
import java.time.OffsetDateTime
import java.util.UUID

@Service
class EteService(
  private val eteMapper: EteMappers,
  private val eteCourseCompletionEventEntityRepository: EteCourseCompletionEventEntityRepository,
  private val eteCourseCompletionEventResolutionRepository: EteCourseCompletionEventResolutionRepository,
  private val appointmentService: AppointmentService,
  private val eteValidationService: EteValidationService,
  private val contextService: ContextService,
  private val springEventPublisher: SpringEventPublisher,
  private val courseCompletionAutoResolutionService: CourseCompletionAutoResolutionService,
  private val offenderService: OffenderService,
  private val projectService: ProjectService,
  private val contactOutcomeEntityRepository: ContactOutcomeEntityRepository,

  @Value("\${course.completions.auto-resolution.enabled:false}")
  private val courseCompletionAutoResolutionEnabled: Boolean,
  private val courseCompletionVisibilityConfig: CourseCompletionVisibilityConfig = CourseCompletionVisibilityConfig(),

  /**
   * How long a resolution waits for another resolution of the same course completion to finish.
   * A waiter that times out gets a retryable 409, so this trades waiting time against holding a
   * database connection behind a slow or hung lock holder. See ADR 0008.
   */
  @Value("\${database.lock-timeout:30s}")
  private val lockTimeout: Duration = Duration.ofSeconds(30),
) {
  init {
    // PostgreSQL treats a lock_timeout of zero as no limit
    require(lockTimeout.toMillis() > 0) { "database.lock-timeout must be positive" }
  }

  companion object {
    const val ETE_ALLOWANCE_OF_TOTAL_REQUIREMENT = 0.3
    private val log = LoggerFactory.getLogger(EteService::class.java)
  }

  @Suppress("TooGenericExceptionCaught")
  fun recordCourseCompletionEvent(message: EducationCourseCompletionMessage) {
    val event = eteCourseCompletionEventEntityRepository.save(eteMapper.toCourseCompletionEventEntity(message))

    if (courseCompletionAutoResolutionEnabled) {
      try {
        courseCompletionAutoResolutionService.resolveAndPersistDraft(event)
      } catch (e: Exception) {
        log.warn("Auto-resolution failed for event {} — draft will be empty; user must resolve manually", event.id, e)
      }
    }

    springEventPublisher.publishEvent(
      CourseCompletionReceivedEvent(
        attempts = event.attempts,
        courseName = event.courseName,
        courseType = event.courseType,
        provider = event.provider,
        region = event.region,
        triggeredAt = event.receivedAt,
        triggeredBy = event.externalReference,
      ),
    )
  }

  fun getCourseCompletionEvents(
    providerCode: String,
    pduId: UUID?,
    offices: List<String>?,
    resolutionStatus: EteCourseCompletionResolutionStatusDto?,
    showCourseFailures: EteCourseCompletionShowCourseFailuresDto?,
    externalReference: String?,
    fromDate: OffsetDateTime?,
    toDate: OffsetDateTime?,
    pageable: Pageable,
  ): Page<EteCourseCompletionEventDto> {
    val officesNormalised = offices ?: emptyList()

    val page = eteCourseCompletionEventEntityRepository.findAllWithFilters(
      providerCode,
      pduId,
      officesNormalised.size,
      officesNormalised,
      resolutionStatus = when (resolutionStatus) {
        EteCourseCompletionResolutionStatusDto.Resolved -> ResolutionStatus.RESOLVED
        EteCourseCompletionResolutionStatusDto.Unresolved -> ResolutionStatus.UNRESOLVED
        null -> ResolutionStatus.ANY
      },
      courseFailures = when (showCourseFailures) {
        null, EteCourseCompletionShowCourseFailuresDto.No -> CourseFailureFilter.HIDE
        EteCourseCompletionShowCourseFailuresDto.Yes -> CourseFailureFilter.SHOW_ALL
        EteCourseCompletionShowCourseFailuresDto.OnlyWhenMaxAttemptsReached -> CourseFailureFilter.SHOW_ONLY_WHEN_MAX_ATTEMPTS_REACHED
      },
      externalReference,
      fromDate,
      toDate,
      pageable,
      visibility = courseCompletionVisibilityConfig.takeUnless { it.showAll },
    )

    return page.map { it.toDto() }
  }

  fun getCourseCompletionEvent(id: UUID) = eteCourseCompletionEventEntityRepository.findByIdOrNull(id)?.toDto()

  fun getCourseCompletionBlock(id: UUID, blockSize: Int): List<EteCourseCompletionEventDto> {
    require(blockSize > 0) { "blockSize must be greater than 0" }
    val event = getEventOrError(id)
    val attempts = event.attempts ?: 1

    val startAttempt = ((attempts - 1) / blockSize) * blockSize + 1
    val endAttempt = startAttempt + blockSize - 1

    return eteCourseCompletionEventEntityRepository.findBlock(
      event.pdu.providerCode,
      event.externalReference,
      startAttempt,
      endAttempt,
    ).map { it.toDto() }
  }

  fun getCourseCompletionRecommendation(id: UUID): CourseCompletionRecommendationDto? {
    val courseCompletionEvent = getEventOrError(id)

    val email = courseCompletionEvent.email

    val crn: String? =
      eteCourseCompletionEventResolutionRepository
        .findFirstByEteCourseCompletionEventEmailOrderByCreatedAtDesc(email)
        ?.crn

    return CourseCompletionRecommendationDto(crn)
  }

  fun getCourseCompletionDraftResolution(courseCompletionEventId: UUID): CourseCompletionDraftResolutionDto? = courseCompletionAutoResolutionService.getDraftResolutionForCourseCompletion(courseCompletionEventId)?.toDto()

  /**
   * Serialised per course completion by a row lock, see ADR 0008. This must be the outermost
   * transaction: if the caller has already loaded the course completion in the same persistence
   * context, the load after acquiring the lock returns that cached copy, and a resolution committed
   * while waiting for the lock would not be seen.
   */
  @Transactional
  fun recordCourseCompletionResolution(
    eteCourseCompletionEventId: UUID,
    courseCompletionResolution: CourseCompletionResolutionDto,
  ) {
    val lockedEventId = lockCourseCompletionForResolution(eteCourseCompletionEventId)
    val courseCompletionEvent = getEventOrError(lockedEventId)

    val validationContext = createContext(courseCompletionResolution, courseCompletionEvent)
    val validationResult = eteValidationService.validate(courseCompletionResolution, validationContext)
    if (validationResult.hasErrors) {
      throwValidationError(validationResult.errors[0])
    } else if (validationResult.hasWarnings) {
      return
    }

    when (courseCompletionResolution.type) {
      CourseCompletionResolutionTypeDto.CREDIT_TIME -> creditTime(courseCompletionResolution, courseCompletionEvent, validationContext.contactOutcomeEntity)
      CourseCompletionResolutionTypeDto.DONT_CREDIT_TIME -> dontCreditTime(courseCompletionResolution, courseCompletionEvent)
    }

    springEventPublisher.publishEvent(
      CourseCompletionProcessedEvent(
        crn = courseCompletionResolution.crn,
        externalReference = courseCompletionEvent.externalReference,
        resolutionType = courseCompletionResolution.type,
        triggeredAt = OffsetDateTime.now(),
        triggeredBy = contextService.getUserName(),
      ),
    )
  }

  private fun createContext(value: CourseCompletionResolutionDto, courseCompletionEvent: EteCourseCompletionEventEntity): CourseCompletionValidationContext {
    val contactOutcomeEntity = value.creditTimeDetails?.contactOutcomeCode?.let { contactOutcomeEntityRepository.findByCode(it) }

    val proposedResolutionEntity = when (value.type) {
      CourseCompletionResolutionTypeDto.CREDIT_TIME ->
        eteMapper.toResolutionEntityForCreditTime(
          id = UUID.randomUUID(),
          courseCompletionEvent = courseCompletionEvent,
          courseCompletionResolution = value,
          // setting to 0L is fine here because isLogicallyIdentical() only checks this value when
          // the resolution indicates that an existing appointment is being updated
          deliusAppointmentIds = listOf(value.creditTimeDetails?.appointmentIdToUpdate ?: 0L),
        )
      else -> null
    }

    return CourseCompletionValidationContext(
      courseCompletionEvent = courseCompletionEvent,
      contactOutcomeEntity = contactOutcomeEntity,
      proposedResolutionEntity = proposedResolutionEntity,
    )
  }

  private fun lockCourseCompletionForResolution(eteCourseCompletionEventId: UUID): UUID {
    eteCourseCompletionEventEntityRepository.setLockTimeoutForCurrentTransaction("${lockTimeout.toMillis()}ms")

    val lockedEventId = try {
      eteCourseCompletionEventEntityRepository.findIdForUpdate(eteCourseCompletionEventId)
    } catch (e: PessimisticLockingFailureException) {
      log.warn("Timed out waiting for lock on course completion event {}", eteCourseCompletionEventId, e)
      throw ConflictException("Course completion $eteCourseCompletionEventId is being resolved by another request. Try again shortly.")
    }

    return lockedEventId ?: error("Can't find course completion event $eteCourseCompletionEventId")
  }

  @Suppress("detekt:ThrowsCount")
  private fun throwValidationError(error: ValidationResultItem) {
    when (error.code) {
      "CREDIT_TIME_NEEDS_CRN" -> throw BadRequestException("CRN is required for type ${CourseCompletionResolutionTypeDto.CREDIT_TIME}")
      "CREDIT_TIME_NEEDS_DETAILS" -> throw BadRequestException("Credit Time Details are required for type ${CourseCompletionResolutionTypeDto.CREDIT_TIME}")
      "UNKNOWN_CONTACT_OUTCOME" -> throw BadRequestException("Cannot find contact outcome with code ${error.data["code"]}")
      "DONT_CREDIT_TIME_NEEDS_DETAILS" -> throw BadRequestException("Don't Credit Time Details are required for type ${CourseCompletionResolutionTypeDto.DONT_CREDIT_TIME}")
      "RESOLUTION_ALREADY_EXISTS" -> throw BadRequestException("A resolution has already been defined for this course completion record")
    }
  }

  @Suppress("TooGenericExceptionCaught")
  private fun creditTime(
    courseCompletionResolution: CourseCompletionResolutionDto,
    courseCompletionEvent: EteCourseCompletionEventEntity,
    contactOutcome: ContactOutcomeEntity?,
  ) {
    val resolutionId = UUID.randomUUID()
    val appointmentEventTrigger = AppointmentEventTrigger(
      triggerType = AppointmentEventTriggerType.ETE_COURSE_COMPLETION_RESOLUTION,
      triggeredBy = resolutionId.toString(),
    )

    val creditTimeDetails = requireNotNull(courseCompletionResolution.creditTimeDetails)
    creditTimeDetails.appointmentIdToUpdate?.let { ensureAppointmentAvailableForResolution(it) }
    val existingAppointment = creditTimeDetails.appointmentIdToUpdate?.let {
      val appointmentId = DeliusAppointmentIdDto(
        projectCode = creditTimeDetails.projectCode,
        deliusAppointmentId = it,
      )
      appointmentService.getAppointment(appointmentId) ?: badRequest("Appointment not found with ID '$appointmentId'")
    }

    val isSplit = creditTimeDetails.minutesToCredit > EteMappers.MAX_APPOINTMENT_MINUTES
    if (isSplit) {
      ensureSplitCreditWithinRequirement(
        crn = requireNotNull(courseCompletionResolution.crn),
        creditTimeDetails = creditTimeDetails,
        contactOutcome = contactOutcome,
      )
    }

    val appointmentResolutions = eteMapper.splitCreditTimeResolution(courseCompletionResolution)
    // when updating, the existing appointment takes the first share
    val appointmentsToCreate = (if (existingAppointment == null) appointmentResolutions else appointmentResolutions.drop(1))
      .map { eteMapper.toCreateAppointmentDto(it, courseCompletionEvent) }

    if (isSplit) {
      // An earlier attempt at this resolution may have created these appointments in NDelius and then failed
      // to commit. Their time is then counted as completed, so remove them before checking the remaining time.
      appointmentService.deleteOrphanedAppointments(appointmentsToCreate)
      ensureSplitCreditFitsRemainingTime(
        crn = requireNotNull(courseCompletionResolution.crn),
        creditTimeDetails = creditTimeDetails,
        contactOutcome = contactOutcome,
        existingAppointment = existingAppointment,
      )
    }

    val createdAppointments = if (appointmentsToCreate.isEmpty()) {
      emptyList()
    } else {
      appointmentService.createAppointmentsForProject(
        CreateAppointmentsDto(
          projectCode = creditTimeDetails.projectCode,
          appointments = appointmentsToCreate,
        ),
        appointmentEventTrigger,
      ).orThrow().value!!
    }

    existingAppointment?.let {
      try {
        appointmentService.updateAppointment(
          existingAppointment = it,
          update = eteMapper.toUpdateAppointmentDto(
            courseCompletionResolution = appointmentResolutions.first(),
            courseCompletionEvent = courseCompletionEvent,
            existingAppointment = it,
          ),
          trigger = appointmentEventTrigger,
        ).orThrow()
      } catch (e: Exception) {
        // the rollback only removes our records, so remove the appointments already created in NDelius (see ADR 0005)
        if (createdAppointments.isNotEmpty()) {
          log.warn(
            "Updating appointment {} failed for course completion resolution {}, deleting {} appointment(s) created in NDelius",
            it.id,
            resolutionId,
            createdAppointments.size,
          )
        }
        appointmentService.deleteCreatedAppointments(createdAppointments)
        throw e
      }
    }

    // the updated appointment (if any) comes first, so it remains the resolution's primary appointment
    val deliusAppointmentIds = listOfNotNull(creditTimeDetails.appointmentIdToUpdate) + createdAppointments.map { it.deliusId }

    eteCourseCompletionEventResolutionRepository.save(
      eteMapper.toResolutionEntityForCreditTime(
        id = resolutionId,
        courseCompletionEvent = courseCompletionEvent,
        courseCompletionResolution = courseCompletionResolution,
        deliusAppointmentIds = deliusAppointmentIds,
      ),
    )
  }

  /**
   * A single course completion can't credit more than the whole requirement. This is checked before splitting,
   * so an unreasonably large value can't produce an unreasonable number of appointments. Unlike the remaining
   * time, the whole requirement isn't affected by appointments left in NDelius by an earlier failed attempt.
   */
  private fun ensureSplitCreditWithinRequirement(
    crn: String,
    creditTimeDetails: CourseCompletionCreditTimeDetailsDto,
    contactOutcome: ContactOutcomeEntity?,
  ) {
    if (contactOutcome?.attended == false) return

    // missing details are reported by the appointment validation
    val unpaidWorkDetails = offenderService.getUnpaidWorkDetails(
      UnpaidWorkDetailsIdDto(crn = crn, deliusEventNumber = creditTimeDetails.deliusEventNumber),
    ) ?: return

    val requirementMinutes = unpaidWorkDetails.requiredMinutes + unpaidWorkDetails.adjustments
    if (creditTimeDetails.minutesToCredit > requirementMinutes) {
      badRequest("Minutes to credit (${creditTimeDetails.minutesToCredit}) exceeds the total requirement time ($requirementMinutes minutes)")
    }
  }

  /**
   * Each appointment is validated on its own when it is created or updated, so the shares of a split
   * course completion could each fit while their total does not. Check the total before the appointments
   * are created or updated, using the same limits as [AppointmentValidationService]. Call this after
   * removing any appointments left by an earlier failed attempt, so their time isn't counted.
   */
  private fun ensureSplitCreditFitsRemainingTime(
    crn: String,
    creditTimeDetails: CourseCompletionCreditTimeDetailsDto,
    contactOutcome: ContactOutcomeEntity?,
    existingAppointment: AppointmentDto?,
  ) {
    if (contactOutcome?.attended == false) return

    // missing details are reported by the appointment validation
    val unpaidWorkDetails = offenderService.getUnpaidWorkDetails(
      UnpaidWorkDetailsIdDto(crn = crn, deliusEventNumber = creditTimeDetails.deliusEventNumber),
    ) ?: return

    val minutesToCredit = creditTimeDetails.minutesToCredit
    // time already credited to the appointment being updated is replaced, so is available again
    val minutesAlreadyCredited = existingAppointment?.let {
      if (it.offender.crn != crn || it.deliusEventNumber != creditTimeDetails.deliusEventNumber) {
        badRequest("Appointment ${it.id} does not belong to CRN '$crn', event ${creditTimeDetails.deliusEventNumber}")
      }
      it.minutesCredited
    } ?: 0L

    val remainingRequirementMinutes = unpaidWorkDetails.requiredMinutes + unpaidWorkDetails.adjustments - unpaidWorkDetails.completedMinutes + minutesAlreadyCredited
    if (minutesToCredit > remainingRequirementMinutes) {
      badRequest("Minutes to credit ($minutesToCredit) exceeds the remaining requirement time ($remainingRequirementMinutes minutes)")
    }

    if (projectService.getProject(creditTimeDetails.projectCode)?.projectType?.group == ProjectTypeGroupDto.ETE) {
      val remainingEteMinutes = unpaidWorkDetails.remainingEteMinutes + minutesAlreadyCredited
      if (minutesToCredit > remainingEteMinutes) {
        badRequest("Minutes to credit ($minutesToCredit) exceeds the remaining ETE time ($remainingEteMinutes minutes)")
      }
    }
  }

  private fun ensureAppointmentAvailableForResolution(appointmentId: Long) {
    if (eteCourseCompletionEventResolutionRepository.existsByDeliusAppointmentId(listOf(appointmentId)).isNotEmpty()) {
      throw ConflictException("Appointment $appointmentId is already linked to a course completion resolution")
    }
  }

  private fun dontCreditTime(
    courseCompletionResolution: CourseCompletionResolutionDto,
    courseCompletionEvent: EteCourseCompletionEventEntity,
  ) {
    eteCourseCompletionEventResolutionRepository.save(
      eteMapper.toResolutionEntityForDontCreditTime(
        id = UUID.randomUUID(),
        courseCompletionEvent = courseCompletionEvent,
        courseCompletionResolution = courseCompletionResolution,
      ),
    )
  }

  private fun getEventOrError(id: UUID) = eteCourseCompletionEventEntityRepository.findByIdOrNull(id) ?: error("Can't find course completion event $id")
}
