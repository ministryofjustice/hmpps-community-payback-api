package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service

import io.mockk.every
import io.mockk.impl.annotations.MockK
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import io.mockk.verifyOrder
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.dao.CannotAcquireLockException
import org.springframework.data.domain.PageImpl
import org.springframework.data.domain.Pageable
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.atFirstSecondOfDay
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.atLastSecondOfDay
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.Validated
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionCreditTimeDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionDontCreditTimeDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionResolutionDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourseCompletionResolutionTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreatedAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.EteCourseCompletionShowCourseFailuresDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.OffenderDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectTypeGroupDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.BadRequestException
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.ConflictException
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEventTriggerType
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionDraftResolutionEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntityRepository.CourseFailureFilter
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntityRepository.ResolutionStatus
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventResolutionEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventResolutionRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.validFull
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.listener.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.listener.EducationCourseCompletionMessage
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.ContextService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.CourseCompletionAutoResolutionService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.EteService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.EteValidationService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.OffenderService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.ProjectService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.SpringEventPublisher
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.EteMappers
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toDto
import java.time.Duration
import java.time.LocalDate
import java.time.OffsetDateTime
import java.util.Optional
import java.util.UUID

@ExtendWith(MockKExtension::class)
class EteServiceTest {

  @RelaxedMockK
  lateinit var eteCourseCompletionEventEntityRepository: EteCourseCompletionEventEntityRepository

  @RelaxedMockK
  lateinit var eteCourseCompletionEventResolutionRepository: EteCourseCompletionEventResolutionRepository

  @RelaxedMockK
  lateinit var appointmentService: AppointmentService

  @RelaxedMockK
  lateinit var eteMappers: EteMappers

  @RelaxedMockK
  lateinit var eteValidationService: EteValidationService

  @RelaxedMockK
  lateinit var contextService: ContextService

  @RelaxedMockK
  lateinit var springEventPublisher: SpringEventPublisher

  @RelaxedMockK
  lateinit var courseCompletionAutoResolutionService: CourseCompletionAutoResolutionService

  @RelaxedMockK
  lateinit var offenderService: OffenderService

  @RelaxedMockK
  lateinit var projectService: ProjectService

  @MockK
  lateinit var contactOutcomeEntityRepository: ContactOutcomeEntityRepository

  private lateinit var eteService: EteService

  @BeforeEach
  fun setUp() {
    eteService = buildEteService()
    every { eteCourseCompletionEventResolutionRepository.save(any<EteCourseCompletionEventResolutionEntity>()) } returnsArgument 0
  }

  private fun buildEteService(eteMappers: EteMappers = this.eteMappers) = EteService(
    eteMappers,
    eteCourseCompletionEventEntityRepository,
    eteCourseCompletionEventResolutionRepository,
    appointmentService,
    eteValidationService,
    contextService,
    springEventPublisher,
    courseCompletionAutoResolutionService,
    offenderService = offenderService,
    projectService = projectService,
    courseCompletionAutoResolutionEnabled = false,
    contactOutcomeEntityRepository = contactOutcomeEntityRepository,
  )

  @Nested
  inner class SplitCourseCompletionResolution {
    private val event = EteCourseCompletionEventEntity.valid()
    private val details = CourseCompletionCreditTimeDetailsDto.valid().copy(
      minutesToCredit = 1500,
      appointmentIdToUpdate = null,
      date = LocalDate.of(2026, 1, 20),
      notes = "User notes",
    )
    private val resolution = CourseCompletionResolutionDto.valid().copy(
      type = CourseCompletionResolutionTypeDto.CREDIT_TIME,
      creditTimeDetails = details,
    )
    private val updateResolution = resolution.copy(creditTimeDetails = details.copy(appointmentIdToUpdate = 123L))
    private val saved = slot<EteCourseCompletionEventResolutionEntity>()

    @BeforeEach
    fun setUpSplitResolution() {
      eteService = buildEteService(EteMappers(contextService, mockk(relaxed = true), mockk(relaxed = true), eteCourseCompletionEventEntityRepository))
      every { eteCourseCompletionEventEntityRepository.findIdForUpdate(event.id) } returns event.id
      every { eteCourseCompletionEventEntityRepository.findById(event.id) } returns Optional.of(event)
      every { eteCourseCompletionEventEntityRepository.findAllWithFilters(any(), any(), any(), any(), any(), any(), any(), any(), any(), any()) } returns PageImpl(listOf(event))
      every { eteValidationService.validate(any(), any()) } returns ValidationResult.success()
      every { eteCourseCompletionEventResolutionRepository.save(capture(saved)) } answers { firstArg() }
      every { contactOutcomeEntityRepository.findByCode(details.contactOutcomeCode) } returns ContactOutcomeEntity.valid().copy(attended = true)
      setUpRemainingTime(remainingRequirementMinutes = 18000, remainingEteMinutes = 5400, projectTypeGroup = ProjectTypeGroupDto.ETE)
    }

    // an appointment for the same person and event as the resolution
    private fun existingAppointment() = AppointmentDto.valid().copy(
      offender = OffenderDto.validFull().copy(crn = resolution.crn!!),
      deliusEventNumber = details.deliusEventNumber,
    )

    private fun setUpRemainingTime(remainingRequirementMinutes: Long, remainingEteMinutes: Long, projectTypeGroup: ProjectTypeGroupDto) {
      every { offenderService.getUnpaidWorkDetails(UnpaidWorkDetailsIdDto(resolution.crn!!, details.deliusEventNumber)) } returns
        UnpaidWorkDetailsDto.valid().copy(
          requiredMinutes = remainingRequirementMinutes + 600,
          adjustments = 0,
          completedMinutes = 600,
          remainingEteMinutes = remainingEteMinutes,
        )
      every { projectService.getProject(details.projectCode) } returns ProjectDto.valid().copy(
        projectType = ProjectTypeDto.valid().copy(group = projectTypeGroup),
      )
    }

    @Test
    fun `credits 25 hours by creating two appointments on the same date`() {
      val batch = slot<CreateAppointmentsDto>()
      every { appointmentService.createAppointmentsForProject(capture(batch), any()) } returns Validated.Passed(
        listOf(
          CreatedAppointmentDto(UUID.randomUUID(), 456L),
          CreatedAppointmentDto(UUID.randomUUID(), 789L),
        ),
        ValidationResult.success(),
      )

      eteService.recordCourseCompletionResolution(event.id, resolution)

      assertThat(batch.captured.appointments).hasSize(2)
      assertThat(batch.captured.appointments.distinct()).hasSize(2)
      assertThat(batch.captured.appointments).allSatisfy {
        assertThat(it.date).isEqualTo(details.date)
        assertThat(Duration.between(it.startTime, it.endTime).toMinutes()).isEqualTo(750L)
      }
      assertThat(batch.captured.appointments[0].notes).contains("User notes").contains("Course completion appointment 1 of 2")
      assertThat(batch.captured.appointments[1].notes).contains("User notes").contains("Course completion appointment 2 of 2")
      verify(exactly = 1) {
        appointmentService.createAppointmentsForProject(
          any(),
          match {
            it.triggerType == AppointmentEventTriggerType.ETE_COURSE_COMPLETION_RESOLUTION && it.triggeredBy == saved.captured.id.toString()
          },
        )
      }
      verify(exactly = 0) { appointmentService.updateAppointment(any(), any(), any()) }
      assertThat(saved.captured.minutesCredited).isEqualTo(1500L)
      assertThat(saved.captured.deliusAppointmentId).isEqualTo(456L)
      assertThat(saved.captured.deliusAppointmentIds).containsExactly(456L, 789L)
      assertThat(saved.captured.deliusAppointmentCreated).isTrue()
      assertThat(saved.captured.notes).isEqualTo(details.notes)
    }

    @Test
    fun `rejects an already linked appointment before creating split appointments or updating Delius`() {
      every { eteCourseCompletionEventResolutionRepository.existsByDeliusAppointmentId(listOf(123L)) } returns listOf(123L)

      val exception = assertThrows<ConflictException> {
        eteService.recordCourseCompletionResolution(event.id, resolution.copy(creditTimeDetails = details.copy(appointmentIdToUpdate = 123L)))
      }

      assertThat(exception.message).contains("Appointment 123 is already linked")
      verify(exactly = 1) {
        eteCourseCompletionEventResolutionRepository.existsByDeliusAppointmentId(listOf(123L))
      }
      verify(exactly = 0) {
        appointmentService.getAppointment(any())
        appointmentService.createAppointmentsForProject(any(), any())
        appointmentService.updateAppointment(any(), any(), any())
        eteCourseCompletionEventResolutionRepository.save(any<EteCourseCompletionEventResolutionEntity>())
      }
    }

    @Test
    fun `credits 25 hours by updating an existing appointment and creating another on the same date`() {
      val existing = existingAppointment()
      every { appointmentService.getAppointment(any()) } returns existing
      val batch = slot<CreateAppointmentsDto>()
      every { appointmentService.createAppointmentsForProject(capture(batch), any()) } returns Validated.Passed(
        listOf(
          CreatedAppointmentDto(UUID.randomUUID(), 456L),
        ),
        ValidationResult.success(),
      )
      every { appointmentService.updateAppointment(any(), any(), any()) } returns Validated.Passed(Unit, ValidationResult.success())

      eteService.recordCourseCompletionResolution(event.id, updateResolution)

      verifyOrder {
        eteCourseCompletionEventResolutionRepository.existsByDeliusAppointmentId(listOf(123L))
        appointmentService.createAppointmentsForProject(any(), any())
        appointmentService.updateAppointment(any(), any(), any())
      }

      verify(exactly = 1) {
        appointmentService.updateAppointment(
          existing,
          match {
            it.date == details.date &&
              Duration.between(it.startTime, it.endTime).toMinutes() == 750L &&
              it.notes!!.contains("User notes") &&
              it.notes!!.contains("Course completion appointment 1 of 2")
          },
          match { it.triggeredBy == saved.captured.id.toString() },
        )
      }
      val createdAppointment = batch.captured.appointments.single()
      assertThat(createdAppointment.date).isEqualTo(details.date)
      assertThat(Duration.between(createdAppointment.startTime, createdAppointment.endTime).toMinutes()).isEqualTo(750L)
      assertThat(createdAppointment.notes).contains("Course completion appointment 2 of 2")
      verify(exactly = 1) {
        appointmentService.createAppointmentsForProject(any(), match { it.triggeredBy == saved.captured.id.toString() })
      }
      verify(exactly = 0) { appointmentService.deleteCreatedAppointments(any()) }
      assertThat(saved.captured.minutesCredited).isEqualTo(1500L)
      assertThat(saved.captured.deliusAppointmentId).isEqualTo(123L)
      assertThat(saved.captured.deliusAppointmentIds).containsExactly(123L, 456L)
      assertThat(saved.captured.deliusAppointmentCreated).isFalse()
      assertThat(saved.captured.notes).isEqualTo(details.notes)
    }

    @Test
    fun `deletes the appointments it created if updating the existing appointment fails`() {
      every { appointmentService.getAppointment(any()) } returns existingAppointment()
      val created = listOf(CreatedAppointmentDto(UUID.randomUUID(), 456L))
      every { appointmentService.createAppointmentsForProject(any(), any()) } returns Validated.Passed(
        created,
        ValidationResult.success(),
      )
      val updateFailure = ConflictException("Appointment has been updated by someone else")
      every { appointmentService.updateAppointment(any(), any(), any()) } throws updateFailure

      assertThatThrownBy { eteService.recordCourseCompletionResolution(event.id, updateResolution) }.isSameAs(updateFailure)

      verifyOrder {
        appointmentService.createAppointmentsForProject(any(), any())
        appointmentService.updateAppointment(any(), any(), any())
        appointmentService.deleteCreatedAppointments(created)
      }
      verify(exactly = 0) { eteCourseCompletionEventResolutionRepository.save(any<EteCourseCompletionEventResolutionEntity>()) }
    }

    @Test
    fun `rejects a split credit that exceeds the remaining requirement time, before creating anything`() {
      setUpRemainingTime(remainingRequirementMinutes = 1499, remainingEteMinutes = 5400, projectTypeGroup = ProjectTypeGroupDto.ETE)

      assertThatThrownBy { eteService.recordCourseCompletionResolution(event.id, resolution) }
        .isInstanceOf(BadRequestException::class.java)
        .hasMessage("Minutes to credit (1500) exceeds the remaining requirement time (1499 minutes)")

      verify(exactly = 1) { appointmentService.deleteOrphanedAppointments(any()) }
      verify(exactly = 0) {
        appointmentService.createAppointmentsForProject(any(), any())
        appointmentService.updateAppointment(any(), any(), any())
      }
    }

    @Test
    fun `rejects a split credit that exceeds the whole requirement, before splitting or writing to NDelius`() {
      every { offenderService.getUnpaidWorkDetails(any()) } returns UnpaidWorkDetailsDto.valid().copy(
        requiredMinutes = 1400,
        adjustments = 99,
        completedMinutes = 0,
        remainingEteMinutes = 5400,
      )

      assertThatThrownBy { eteService.recordCourseCompletionResolution(event.id, resolution) }
        .isInstanceOf(BadRequestException::class.java)
        .hasMessage("Minutes to credit (1500) exceeds the total requirement time (1499 minutes)")

      verify(exactly = 0) {
        appointmentService.deleteOrphanedAppointments(any())
        appointmentService.createAppointmentsForProject(any(), any())
      }
    }

    @Test
    fun `removes appointments left by an earlier failed attempt before checking the remaining time`() {
      // 2,520 minutes remain, but an earlier attempt's 1,500 minutes are still counted in NDelius until removed
      val beforeRemoval = UnpaidWorkDetailsDto.valid().copy(requiredMinutes = 3120, adjustments = 0, completedMinutes = 2100, remainingEteMinutes = 1020)
      val afterRemoval = beforeRemoval.copy(completedMinutes = 600, remainingEteMinutes = 2520)
      every { offenderService.getUnpaidWorkDetails(any()) } returnsMany listOf(beforeRemoval, afterRemoval)
      val orphans = slot<List<CreateAppointmentDto>>()
      every { appointmentService.deleteOrphanedAppointments(capture(orphans)) } returns Unit
      val batch = slot<CreateAppointmentsDto>()
      every { appointmentService.createAppointmentsForProject(capture(batch), any()) } returns Validated.Passed(
        listOf(
          CreatedAppointmentDto(UUID.randomUUID(), 456L),
          CreatedAppointmentDto(UUID.randomUUID(), 789L),
        ),
        ValidationResult.success(),
      )

      eteService.recordCourseCompletionResolution(event.id, resolution)

      verifyOrder {
        offenderService.getUnpaidWorkDetails(any())
        appointmentService.deleteOrphanedAppointments(any())
        offenderService.getUnpaidWorkDetails(any())
        appointmentService.createAppointmentsForProject(any(), any())
      }
      assertThat(orphans.captured).isEqualTo(batch.captured.appointments)
      assertThat(saved.captured.deliusAppointmentIds).containsExactly(456L, 789L)
    }

    @Test
    fun `when updating, removes only the appointments it would create`() {
      every { appointmentService.getAppointment(any()) } returns existingAppointment()
      val orphans = slot<List<CreateAppointmentDto>>()
      every { appointmentService.deleteOrphanedAppointments(capture(orphans)) } returns Unit
      every { appointmentService.createAppointmentsForProject(any(), any()) } returns Validated.Passed(
        listOf(CreatedAppointmentDto(UUID.randomUUID(), 456L)),
        ValidationResult.success(),
      )
      every { appointmentService.updateAppointment(any(), any(), any()) } returns Validated.Passed(Unit, ValidationResult.success())

      eteService.recordCourseCompletionResolution(event.id, updateResolution)

      assertThat(orphans.captured).hasSize(1)
      assertThat(orphans.captured.single().notes).contains("Course completion appointment 2 of 2")
    }

    @Test
    fun `does not check the remaining time or remove appointments when the credit is not split`() {
      every { appointmentService.createAppointmentsForProject(any(), any()) } returns Validated.Passed(
        listOf(CreatedAppointmentDto(UUID.randomUUID(), 456L)),
        ValidationResult.success(),
      )

      eteService.recordCourseCompletionResolution(event.id, resolution.copy(creditTimeDetails = details.copy(minutesToCredit = 90)))

      verify(exactly = 0) {
        offenderService.getUnpaidWorkDetails(any())
        appointmentService.deleteOrphanedAppointments(any())
      }
      verify(exactly = 1) { appointmentService.createAppointmentsForProject(any(), any()) }
    }

    @Test
    fun `rejects a split credit that exceeds the remaining ETE time on an ETE project, before creating anything`() {
      setUpRemainingTime(remainingRequirementMinutes = 18000, remainingEteMinutes = 1499, projectTypeGroup = ProjectTypeGroupDto.ETE)

      assertThatThrownBy { eteService.recordCourseCompletionResolution(event.id, resolution) }
        .isInstanceOf(BadRequestException::class.java)
        .hasMessage("Minutes to credit (1500) exceeds the remaining ETE time (1499 minutes)")

      verify(exactly = 0) { appointmentService.createAppointmentsForProject(any(), any()) }
    }

    @Test
    fun `does not check the remaining ETE time on a project that is not ETE`() {
      setUpRemainingTime(remainingRequirementMinutes = 18000, remainingEteMinutes = 0, projectTypeGroup = ProjectTypeGroupDto.GROUP)
      every { appointmentService.createAppointmentsForProject(any(), any()) } returns Validated.Passed(
        listOf(
          CreatedAppointmentDto(UUID.randomUUID(), 456L),
          CreatedAppointmentDto(UUID.randomUUID(), 789L),
        ),
        ValidationResult.success(),
      )

      eteService.recordCourseCompletionResolution(event.id, resolution)

      verify(exactly = 1) { appointmentService.createAppointmentsForProject(any(), any()) }
    }

    @Test
    fun `time already credited to the appointment being updated counts towards the remaining time`() {
      setUpRemainingTime(remainingRequirementMinutes = 1000, remainingEteMinutes = 1000, projectTypeGroup = ProjectTypeGroupDto.ETE)
      every { appointmentService.getAppointment(any()) } returns existingAppointment().copy(minutesCredited = 500)
      every { appointmentService.createAppointmentsForProject(any(), any()) } returns Validated.Passed(
        listOf(CreatedAppointmentDto(UUID.randomUUID(), 456L)),
        ValidationResult.success(),
      )
      every { appointmentService.updateAppointment(any(), any(), any()) } returns Validated.Passed(Unit, ValidationResult.success())

      eteService.recordCourseCompletionResolution(event.id, updateResolution)

      verify(exactly = 1) { appointmentService.updateAppointment(any(), any(), any()) }
    }

    @Test
    fun `rejects updating an appointment for a different person or event, before creating anything`() {
      val otherPersonsAppointment = existingAppointment().copy(offender = OffenderDto.validFull().copy(crn = "X999999"))
      every { appointmentService.getAppointment(any()) } returns otherPersonsAppointment

      assertThatThrownBy { eteService.recordCourseCompletionResolution(event.id, updateResolution) }
        .isInstanceOf(BadRequestException::class.java)
        .hasMessage("Appointment ${otherPersonsAppointment.id} does not belong to CRN '${resolution.crn}', event ${details.deliusEventNumber}")

      verify(exactly = 0) {
        appointmentService.createAppointmentsForProject(any(), any())
        appointmentService.updateAppointment(any(), any(), any())
      }
    }
  }

  @Nested
  inner class HandleEducationCourseMessage {

    @Test
    fun `create ete course event entry with completed status`() {
      val message = EducationCourseCompletionMessage.valid()

      val mappingResult = EteCourseCompletionEventEntity.valid()
      every { eteMappers.toCourseCompletionEventEntity(message) } returns mappingResult
      every { eteCourseCompletionEventEntityRepository.save(any()) } returnsArgument 0

      eteService.recordCourseCompletionEvent(message)

      verify { eteCourseCompletionEventEntityRepository.save(mappingResult) }
    }

    @Test
    fun `auto-resolution is called when enabled`() {
      val message = EducationCourseCompletionMessage.valid()
      val mappingResult = EteCourseCompletionEventEntity.valid()
      every { eteMappers.toCourseCompletionEventEntity(message) } returns mappingResult
      every { eteCourseCompletionEventEntityRepository.save(any()) } returnsArgument 0

      eteService = EteService(
        eteMappers,
        eteCourseCompletionEventEntityRepository,
        eteCourseCompletionEventResolutionRepository,
        appointmentService,
        eteValidationService,
        contextService,
        springEventPublisher,
        courseCompletionAutoResolutionService,
        offenderService = offenderService,
        projectService = projectService,
        courseCompletionAutoResolutionEnabled = true,
        contactOutcomeEntityRepository = contactOutcomeEntityRepository,
      )

      eteService.recordCourseCompletionEvent(message)

      verify { courseCompletionAutoResolutionService.resolveAndPersistDraft(mappingResult) }
    }

    @Test
    fun `auto-resolution failure is caught and logged`() {
      val message = EducationCourseCompletionMessage.valid()
      val mappingResult = EteCourseCompletionEventEntity.valid()
      every { eteMappers.toCourseCompletionEventEntity(message) } returns mappingResult
      every { eteCourseCompletionEventEntityRepository.save(any()) } returnsArgument 0
      every { courseCompletionAutoResolutionService.resolveAndPersistDraft(any()) } throws RuntimeException("Search failed")

      eteService = EteService(
        eteMappers,
        eteCourseCompletionEventEntityRepository,
        eteCourseCompletionEventResolutionRepository,
        appointmentService,
        eteValidationService,
        contextService,
        springEventPublisher,
        courseCompletionAutoResolutionService,
        offenderService = offenderService,
        projectService = projectService,
        courseCompletionAutoResolutionEnabled = true,
        contactOutcomeEntityRepository = contactOutcomeEntityRepository,
      )

      // Should not throw exception
      eteService.recordCourseCompletionEvent(message)

      verify { courseCompletionAutoResolutionService.resolveAndPersistDraft(mappingResult) }
    }
  }

  @Nested
  inner class GetPassedEteCourseCompletionEvents {

    @Test
    fun `pass through to repository`() {
      val pageable = Pageable.unpaged()

      val pduId = UUID.randomUUID()
      val providerCode = "PC01"
      val offices = listOf("office1", "office2")
      val attempts = 1
      val externalReference = "EXT-REF-123456"
      val fromDate = LocalDate.of(2026, 1, 1).atFirstSecondOfDay()
      val toDate = LocalDate.of(2026, 12, 31).atLastSecondOfDay()

      eteService = EteService(
        eteMappers,
        eteCourseCompletionEventEntityRepository,
        eteCourseCompletionEventResolutionRepository,
        appointmentService,
        eteValidationService,
        contextService,
        springEventPublisher,
        courseCompletionAutoResolutionService = io.mockk.mockk(),
        offenderService = offenderService,
        projectService = projectService,
        courseCompletionAutoResolutionEnabled = false,
        contactOutcomeEntityRepository = contactOutcomeEntityRepository,
      )

      every {
        eteCourseCompletionEventEntityRepository.findAllWithFilters(
          providerCode = providerCode,
          pduId = pduId,
          officesCount = 2,
          offices = offices,
          resolutionStatus = ResolutionStatus.ANY,
          courseFailures = CourseFailureFilter.SHOW_ONLY_WHEN_MAX_ATTEMPTS_REACHED,
          externalReference = externalReference,
          fromDate = fromDate,
          toDate = toDate,
          pageable = pageable,
        )
      } returns PageImpl(
        listOf(
          EteCourseCompletionEventEntity.valid().copy(
            completionDateTime = LocalDate.of(2026, 6, 15).atFirstSecondOfDay(),
          ),
        ),
      )

      val result = eteService.getCourseCompletionEvents(
        providerCode = providerCode,
        pduId = pduId,
        offices = offices,
        resolutionStatus = null,
        showCourseFailures = EteCourseCompletionShowCourseFailuresDto.OnlyWhenMaxAttemptsReached,
        externalReference = externalReference,
        fromDate = fromDate,
        toDate = toDate,
        pageable = pageable,
      )

      assertThat(result.isEmpty).isFalse
      assertThat(result.content).hasSize(1)
      assertThat(result.content[0].completionDateTime).isEqualTo(LocalDate.of(2026, 6, 15).atFirstSecondOfDay())

      verify {
        eteCourseCompletionEventEntityRepository.findAllWithFilters(
          providerCode = providerCode,
          pduId = pduId,
          officesCount = 2,
          offices = offices,
          resolutionStatus = ResolutionStatus.ANY,
          courseFailures = CourseFailureFilter.SHOW_ONLY_WHEN_MAX_ATTEMPTS_REACHED,
          externalReference = externalReference,
          fromDate = fromDate,
          toDate = toDate,
          pageable = pageable,
        )
      }
    }

    @Test
    fun `use correct available dates when configured for London`() {
      val pageable = Pageable.unpaged()
      val providerCode = "N07"

      every {
        eteCourseCompletionEventEntityRepository.findAllWithFilters(
          any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
        )
      } returns PageImpl(emptyList())

      eteService.getCourseCompletionEvents(
        providerCode = providerCode,
        pduId = null,
        offices = null,
        resolutionStatus = null,
        showCourseFailures = EteCourseCompletionShowCourseFailuresDto.OnlyWhenMaxAttemptsReached,
        externalReference = null,
        fromDate = null,
        toDate = null,
        pageable = pageable,
      )

      verify {
        eteCourseCompletionEventEntityRepository.findAllWithFilters(
          providerCode = providerCode,
          pduId = null,
          officesCount = 0,
          offices = emptyList(),
          resolutionStatus = ResolutionStatus.ANY,
          courseFailures = CourseFailureFilter.SHOW_ONLY_WHEN_MAX_ATTEMPTS_REACHED,
          externalReference = null,
          fromDate = null,
          toDate = null,
          pageable = pageable,
        )
      }
    }

    @Test
    fun `use correct availableFromDate when configured for South Central`() {
      val pageable = Pageable.unpaged()
      val providerCode = "N59"

      every {
        eteCourseCompletionEventEntityRepository.findAllWithFilters(
          any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
        )
      } returns PageImpl(emptyList())

      eteService.getCourseCompletionEvents(
        providerCode = providerCode,
        pduId = null,
        offices = null,
        resolutionStatus = null,
        showCourseFailures = EteCourseCompletionShowCourseFailuresDto.OnlyWhenMaxAttemptsReached,
        externalReference = null,
        fromDate = null,
        toDate = null,
        pageable = pageable,
      )

      verify {
        eteCourseCompletionEventEntityRepository.findAllWithFilters(
          providerCode = providerCode,
          pduId = null,
          officesCount = 0,
          offices = emptyList(),
          resolutionStatus = ResolutionStatus.ANY,
          courseFailures = CourseFailureFilter.SHOW_ONLY_WHEN_MAX_ATTEMPTS_REACHED,
          externalReference = null,
          fromDate = null,
          toDate = null,
          pageable = pageable,
        )
      }
    }

    @Test
    fun `use default availableFromDate for other regions even on production`() {
      val pageable = Pageable.unpaged()
      val providerCode = "OTHER"
      val defaultDateFrom = OffsetDateTime.parse("2026-05-20T00:00:00Z")
      val defaultDateTo = OffsetDateTime.parse("2026-05-20T23:59:59.999999Z")

      every {
        eteCourseCompletionEventEntityRepository.findAllWithFilters(
          any(), any(), any(), any(), any(), any(), any(), any(), any(), any(),
        )
      } returns PageImpl(emptyList())

      eteService.getCourseCompletionEvents(
        providerCode = providerCode,
        pduId = null,
        offices = null,
        resolutionStatus = null,
        showCourseFailures = EteCourseCompletionShowCourseFailuresDto.OnlyWhenMaxAttemptsReached,
        externalReference = null,
        fromDate = null,
        toDate = null,
        pageable = pageable,
      )

      verify {
        eteCourseCompletionEventEntityRepository.findAllWithFilters(
          providerCode = providerCode,
          pduId = null,
          officesCount = 0,
          offices = emptyList(),
          resolutionStatus = ResolutionStatus.ANY,
          courseFailures = CourseFailureFilter.SHOW_ONLY_WHEN_MAX_ATTEMPTS_REACHED,
          externalReference = null,
          fromDate = null,
          toDate = null,
          pageable = pageable,
        )
      }
    }
  }

  @Nested
  inner class GetCourseCompletionEvent {

    @Test
    fun `should return course completion event when found`() {
      val eventId = UUID.randomUUID()
      val entity = EteCourseCompletionEventEntity.valid()

      every { eteCourseCompletionEventEntityRepository.findById(eventId) } returns Optional.of(entity)

      val result = eteService.getCourseCompletionEvent(eventId)

      assertThat(result).isEqualTo(entity.toDto())
    }

    @Test
    fun `returns null when event not found`() {
      val eventId = UUID.randomUUID()

      every { eteCourseCompletionEventEntityRepository.findById(eventId) } returns Optional.empty()

      val result = eteService.getCourseCompletionEvent(eventId)
      assertThat(result).isNull()
    }
  }

  @Nested
  inner class GetCourseCompletionBlock {

    @Test
    fun `should return correct block for given id and block size`() {
      val externalReference = "EXT-REF-1"
      val id100 = UUID.randomUUID()
      val id101 = UUID.randomUUID()
      val id102 = UUID.randomUUID()
      val id125 = UUID.randomUUID()

      val e100 = EteCourseCompletionEventEntity.valid().copy(id = id100, externalReference = externalReference, attempts = 1)
      val e101 = EteCourseCompletionEventEntity.valid().copy(id = id101, externalReference = externalReference, attempts = 2)
      val e102 = EteCourseCompletionEventEntity.valid().copy(id = id102, externalReference = externalReference, attempts = 3)
      val e125 = EteCourseCompletionEventEntity.valid().copy(id = id125, externalReference = externalReference, attempts = 4)

      val allEvents = listOf(e100, e101, e102, e125)

      every { eteCourseCompletionEventEntityRepository.findById(id102) } returns Optional.of(e102)
      every {
        eteCourseCompletionEventEntityRepository.findBlock(
          providerCode = e102.pdu.providerCode,
          externalReference = externalReference,
          startAttempt = 1,
          endAttempt = 3,
        )
      } returns listOf(e100, e101, e102)

      val result = eteService.getCourseCompletionBlock(id102, 3)

      assertThat(result.map { it.id }).containsExactly(id100, id101, id102)
    }

    @Test
    fun `should return correct block when an attempt is missing`() {
      val externalReference = "EXT-REF-1"
      val id101 = UUID.randomUUID()
      val id102 = UUID.randomUUID()
      val id103 = UUID.randomUUID()

      val e101 = EteCourseCompletionEventEntity.valid().copy(id = id101, externalReference = externalReference, attempts = 2)
      val e102 = EteCourseCompletionEventEntity.valid().copy(id = id102, externalReference = externalReference, attempts = 3)
      val e103 = EteCourseCompletionEventEntity.valid().copy(id = id103, externalReference = externalReference, attempts = 4)

      // Attempt 1 is missing.
      // Block for attempts 1-3 should contain only e101 and e102.

      every { eteCourseCompletionEventEntityRepository.findById(id101) } returns Optional.of(e101)

      every {
        eteCourseCompletionEventEntityRepository.findBlock(
          providerCode = e101.pdu.providerCode,
          externalReference = externalReference,
          startAttempt = 1,
          endAttempt = 3,
        )
      } returns listOf(e101, e102)

      val result = eteService.getCourseCompletionBlock(id101, 3)

      // Currently, it will return [e101, e102, e103] because Page 0 (size 3) contains all 3.
      // But it should return [e101, e102].
      assertThat(result.map { it.id }).containsExactly(id101, id102)
    }

    @Test
    fun `should return correct block for last element in the list`() {
      val externalReference = "EXT-REF-1"
      val id100 = UUID.randomUUID()
      val id101 = UUID.randomUUID()
      val id102 = UUID.randomUUID()
      val id125 = UUID.randomUUID()

      val e100 = EteCourseCompletionEventEntity.valid().copy(id = id100, externalReference = externalReference, attempts = 1)
      val e101 = EteCourseCompletionEventEntity.valid().copy(id = id101, externalReference = externalReference, attempts = 2)
      val e102 = EteCourseCompletionEventEntity.valid().copy(id = id102, externalReference = externalReference, attempts = 3)
      val e125 = EteCourseCompletionEventEntity.valid().copy(id = id125, externalReference = externalReference, attempts = 4)

      val allEvents = listOf(e100, e101, e102, e125)

      every { eteCourseCompletionEventEntityRepository.findById(id125) } returns Optional.of(e125)
      every {
        eteCourseCompletionEventEntityRepository.findBlock(
          providerCode = e125.pdu.providerCode,
          externalReference = externalReference,
          startAttempt = 4,
          endAttempt = 6,
        )
      } returns listOf(e125)

      val result = eteService.getCourseCompletionBlock(id125, 3)

      assertThat(result.map { it.id }).containsExactly(id125)
    }

    @Test
    fun `should return empty list if event id not found in list of events for external reference`() {
      val externalReference = "EXT-REF-1"
      val id = UUID.randomUUID()
      val event = EteCourseCompletionEventEntity.valid().copy(id = id, externalReference = externalReference)

      every { eteCourseCompletionEventEntityRepository.findById(id) } returns Optional.of(event)
      every {
        eteCourseCompletionEventEntityRepository.findBlock(
          providerCode = event.pdu.providerCode,
          externalReference = externalReference,
          startAttempt = 1,
          endAttempt = 3,
        )
      } returns listOf(event)

      val result = eteService.getCourseCompletionBlock(id, 3)

      assertThat(result.map { it.id }).containsExactly(id)
    }

    @Test
    fun `should return correct block even if attempts is null`() {
      val externalReference = "EXT-REF-1"
      val id = UUID.randomUUID()
      val event = EteCourseCompletionEventEntity.valid().copy(id = id, externalReference = externalReference, attempts = null)

      every { eteCourseCompletionEventEntityRepository.findById(id) } returns Optional.of(event)
      every {
        eteCourseCompletionEventEntityRepository.findBlock(
          providerCode = event.pdu.providerCode,
          externalReference = externalReference,
          startAttempt = 1,
          endAttempt = 3,
        )
      } returns listOf(event.copy(attempts = 1)) // Simulate it being found or treated as 1

      val result = eteService.getCourseCompletionBlock(id, 3)

      assertThat(result).isNotEmpty
    }

    @Test
    fun `should throw exception if event not found in repository`() {
      val id = UUID.randomUUID()
      every { eteCourseCompletionEventEntityRepository.findById(id) } returns Optional.empty()

      val exception = assertThrows<IllegalStateException> {
        eteService.getCourseCompletionBlock(id, 3)
      }
      assertThat(exception.message).isEqualTo("Can't find course completion event $id")
    }

    @Test
    fun `should throw exception if block size is less than 1`() {
      val id = UUID.randomUUID()
      val exception = assertThrows<IllegalArgumentException> {
        eteService.getCourseCompletionBlock(id, 0)
      }
      assertThat(exception.message).isEqualTo("blockSize must be greater than 0")
    }
  }

  @Nested
  inner class GetCourseCompletionDraftRecommendation {
    @Test
    fun `returns expected result for course completion`() {
      val courseCompletionEvent = EteCourseCompletionEventEntity.valid()
      val draftResolutionEntity = EteCourseCompletionDraftResolutionEntity.valid().copy(eteCourseCompletionEvent = courseCompletionEvent)

      every { courseCompletionAutoResolutionService.getDraftResolutionForCourseCompletion(courseCompletionEvent.id) } returns draftResolutionEntity

      val result = eteService.getCourseCompletionDraftResolution(courseCompletionEvent.id)

      assertThat(result).isNotNull
      assertThat(result!!.crn).isEqualTo(draftResolutionEntity.crn)
    }
  }

  @Nested
  inner class RecordCourseCompletionResolution {

    private val courseCompletionEvent = EteCourseCompletionEventEntity.valid().copy(resolution = null)

    private val dontCreditTimeResolution = CourseCompletionResolutionDto.valid().copy(
      type = CourseCompletionResolutionTypeDto.DONT_CREDIT_TIME,
      creditTimeDetails = null,
      dontCreditTimeDetails = CourseCompletionDontCreditTimeDetailsDto.valid(),
    )

    @Test
    fun `sets a lock timeout and locks the course completion before loading it`() {
      val id = courseCompletionEvent.id
      every { eteCourseCompletionEventEntityRepository.findIdForUpdate(id) } returns id
      every { eteCourseCompletionEventEntityRepository.findById(id) } returns Optional.of(courseCompletionEvent)
      every { eteValidationService.validate(any(), any()) } returns ValidationResult(emptyList(), emptyList())

      eteService.recordCourseCompletionResolution(id, dontCreditTimeResolution)

      verifyOrder {
        eteCourseCompletionEventEntityRepository.setLockTimeoutForCurrentTransaction("30000ms")
        eteCourseCompletionEventEntityRepository.findIdForUpdate(id)
        eteCourseCompletionEventEntityRepository.findById(id)
        eteValidationService.validate(dontCreditTimeResolution, any())
      }
    }

    @Test
    fun `uses the configured lock timeout`() {
      val id = courseCompletionEvent.id
      every { eteCourseCompletionEventEntityRepository.findIdForUpdate(id) } returns id
      every { eteCourseCompletionEventEntityRepository.findById(id) } returns Optional.of(courseCompletionEvent)
      every { eteValidationService.validate(any(), any()) } returns ValidationResult(emptyList(), emptyList())

      eteService = EteService(
        eteMappers,
        eteCourseCompletionEventEntityRepository,
        eteCourseCompletionEventResolutionRepository,
        appointmentService,
        eteValidationService,
        contextService,
        springEventPublisher,
        courseCompletionAutoResolutionService,
        offenderService = offenderService,
        projectService = projectService,
        courseCompletionAutoResolutionEnabled = false,
        contactOutcomeEntityRepository = contactOutcomeEntityRepository,
        lockTimeout = Duration.ofMillis(1500),
      )

      eteService.recordCourseCompletionResolution(id, dontCreditTimeResolution)

      verify { eteCourseCompletionEventEntityRepository.setLockTimeoutForCurrentTransaction("1500ms") }
    }

    @Test
    fun `rejects a lock timeout that is not positive`() {
      val exception = assertThrows<IllegalArgumentException> {
        EteService(
          eteMappers,
          eteCourseCompletionEventEntityRepository,
          eteCourseCompletionEventResolutionRepository,
          appointmentService,
          eteValidationService,
          contextService,
          springEventPublisher,
          courseCompletionAutoResolutionService,
          offenderService = offenderService,
          projectService = projectService,
          courseCompletionAutoResolutionEnabled = false,
          contactOutcomeEntityRepository = contactOutcomeEntityRepository,
          lockTimeout = Duration.ZERO,
        )
      }

      assertThat(exception.message).isEqualTo("database.lock-timeout must be positive")
    }

    @Test
    fun `returns conflict without processing if the lock cannot be acquired in time`() {
      val id = courseCompletionEvent.id
      every {
        eteCourseCompletionEventEntityRepository.findIdForUpdate(id)
      } throws CannotAcquireLockException("canceling statement due to lock timeout")

      val exception = assertThrows<ConflictException> {
        eteService.recordCourseCompletionResolution(id, dontCreditTimeResolution)
      }

      assertThat(exception.message).contains(id.toString())
      verify(exactly = 0) { eteValidationService.validate(any(), any()) }
      verify(exactly = 0) { eteCourseCompletionEventResolutionRepository.save(any()) }
    }

    @Test
    fun `throws if the course completion does not exist`() {
      val id = UUID.randomUUID()
      every { eteCourseCompletionEventEntityRepository.findIdForUpdate(id) } returns null

      val exception = assertThrows<IllegalStateException> {
        eteService.recordCourseCompletionResolution(id, dontCreditTimeResolution)
      }

      assertThat(exception.message).isEqualTo("Can't find course completion event $id")
    }
  }
}
