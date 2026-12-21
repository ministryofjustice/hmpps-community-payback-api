package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service

import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.junit5.MockKExtension
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.springframework.web.reactive.function.client.WebClientResponseException
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.CommunityPaybackAndDeliusClient
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpdateAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpdateAppointmentItem
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpdateAppointments
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.OffenderNameDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PickUpDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectTypeGroupDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.ConflictException
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.InternalServerErrorException
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AppointmentEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventTrigger
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentRetrievalService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentUpdateService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentValidationService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.BulkUpdateEventPublicationException
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.OffenderService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.PendingCredits
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.PreparedAppointmentUpdate
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.ProjectService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.UnpaidWorkDetailsWithName
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.UpdateAppointmentValidationService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.CommunityPaybackSpringEvent.AppointmentUpdatedEvent
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.internal.SpringEventPublisher
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.ToAppointmentEntity.toAppointmentEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.unit.util.WebClientResponseExceptionFactory

@ExtendWith(MockKExtension::class)
class AppointmentUpdateServiceTest {

  @RelaxedMockK
  lateinit var appointmentRetrievalService: AppointmentRetrievalService

  @RelaxedMockK
  lateinit var appointmentEventService: AppointmentEventService

  @RelaxedMockK
  lateinit var communityPaybackAndDeliusClient: CommunityPaybackAndDeliusClient

  @RelaxedMockK
  lateinit var updateAppointmentValidationService: UpdateAppointmentValidationService

  @RelaxedMockK
  lateinit var projectService: ProjectService

  @RelaxedMockK
  lateinit var offenderService: OffenderService

  @RelaxedMockK
  lateinit var springEventPublisher: SpringEventPublisher

  @RelaxedMockK
  lateinit var appointmentEntityRepository: AppointmentEntityRepository

  @InjectMockKs
  lateinit var service: AppointmentUpdateService

  companion object {
    const val PROJECT_CODE = "PROJ123"
    const val DELIUS_APPOINTMENT_ID = 101L
    val TRIGGER = AppointmentEventTrigger.valid()
  }

  @Nested
  inner class UpdateAppointmentOutcome {

    val existingAppointment = AppointmentDto.valid().copy(id = DELIUS_APPOINTMENT_ID, projectCode = PROJECT_CODE)
    val updateRequest = UpdateAppointmentDto.valid().copy(deliusId = DELIUS_APPOINTMENT_ID)

    @Nested
    inner class PickUpLocation {
      val existingWithPickUp = existingAppointment.copy(
        pickUpData = PickUpDataDto.valid().copy(locationCode = "PICKUP1"),
      )

      private fun updateAndCaptureDeliusRequest(newProject: ProjectDto, existingProject: ProjectDto?): NDUpdateAppointment {
        every { projectService.getProject(PROJECT_CODE) } returns existingProject
        every { updateAppointmentValidationService.validate(any(), any()) } answers {
          val ctx = it.invocation.args[1] as AppointmentValidationService.AppointmentValidationContext.Update
          ctx.project = newProject
          ValidationResult.success()
        }
        every { appointmentEventService.hasUpdateAlreadyBeenSent(any()) } returns false
        val captured = slot<NDUpdateAppointment>()
        every { communityPaybackAndDeliusClient.updateAppointment(any(), any(), capture(captured)) } returns Unit

        service.updateAppointment(existingWithPickUp, updateRequest.copy(projectCode = newProject.projectCode), TRIGGER)

        return captured.captured
      }

      @Test
      fun `pickup location is cleared when the project team changes`() {
        val result = updateAndCaptureDeliusRequest(
          newProject = ProjectDto.valid().copy(projectCode = "NEWPROJ", teamCode = "TEAM2"),
          existingProject = ProjectDto.valid().copy(projectCode = PROJECT_CODE, teamCode = "TEAM1"),
        )

        assertThat(result.pickUp?.location).isNull()
      }

      @Test
      fun `pickup location is retained when the existing project cannot be found`() {
        val result = updateAndCaptureDeliusRequest(
          newProject = ProjectDto.valid().copy(projectCode = "NEWPROJ", teamCode = "TEAM2"),
          existingProject = null,
        )

        assertThat(result.pickUp?.location?.code).isEqualTo("PICKUP1")
      }

      @Test
      fun `pickup location is retained when the project changes but the team does not`() {
        val result = updateAndCaptureDeliusRequest(
          newProject = ProjectDto.valid().copy(projectCode = "NEWPROJ", teamCode = "TEAM1"),
          existingProject = ProjectDto.valid().copy(projectCode = PROJECT_CODE, teamCode = "TEAM1"),
        )

        assertThat(result.pickUp?.location?.code).isEqualTo("PICKUP1")
      }
    }

    @Test
    fun `if there's no existing entries for the delius appointment ids, persist new entry, raise domain event and invoke update endpoint`() {
      val name = OffenderNameDto.valid()
      val appointmentEntity = existingAppointment.toAppointmentEntity(name.forename, name.surname, null)
      every { offenderService.getUnpaidWorkDetailsWithName(any()) } returns UnpaidWorkDetailsWithName(UnpaidWorkDetailsDto.valid(), name)
      every { appointmentRetrievalService.getOrCreateAppointmentEntity(any(), name) } returns appointmentEntity
      every { updateAppointmentValidationService.validate(any(), any()) } answers {
        val ctx = it.invocation.args[1] as AppointmentValidationService.AppointmentValidationContext.Update
        ctx.project = ProjectDto.valid()
        ValidationResult.success()
      }

      service.updateAppointment(
        existingAppointment = existingAppointment,
        update = updateRequest,
        trigger = TRIGGER,
      )

      verify {
        appointmentRetrievalService.getOrCreateAppointmentEntity(any(), name)
        springEventPublisher.publishEvent(any())
        communityPaybackAndDeliusClient.updateAppointment(
          projectCode = PROJECT_CODE,
          appointmentId = DELIUS_APPOINTMENT_ID,
          updateAppointment = any(),
        )
      }
    }

    @Test
    fun `if there's an existing entry for the delius appointment id and it's logically identical, do not send an update`() {
      every { updateAppointmentValidationService.validate(any(), any()) } answers {
        val ctx = it.invocation.args[1] as AppointmentValidationService.AppointmentValidationContext.Update
        ctx.project = ProjectDto.valid()
        ValidationResult.success()
      }
      every { appointmentEventService.hasUpdateAlreadyBeenSent(any()) } returns true

      service.updateAppointment(
        existingAppointment = existingAppointment,
        update = updateRequest,
        trigger = TRIGGER,
      )

      verify(exactly = 0) {
        springEventPublisher.publishEvent(any())
        communityPaybackAndDeliusClient.updateAppointment(any(), any(), any())
      }
    }

    @Test
    fun `if appointment has newer version on update, throw conflict exception`() {
      every { updateAppointmentValidationService.validate(any(), any()) } answers {
        val ctx = it.invocation.args[1] as AppointmentValidationService.AppointmentValidationContext.Update
        ctx.project = ProjectDto.valid()
        ValidationResult.success()
      }

      every { appointmentEventService.hasUpdateAlreadyBeenSent(any()) } returns false

      every {
        communityPaybackAndDeliusClient.updateAppointment(any(), any(), any())
      } throws WebClientResponseExceptionFactory.conflict()

      assertThatThrownBy {
        service.updateAppointment(
          existingAppointment = existingAppointment,
          update = updateRequest,
          trigger = TRIGGER,
        )
      }.isInstanceOf(ConflictException::class.java).hasMessage("A newer version of the appointment exists. Stale version is '${updateRequest.deliusVersionToUpdate}'")
    }

    @Test
    fun `if bad request returned throw internal server error`() {
      every { updateAppointmentValidationService.validate(any(), any()) } answers {
        val ctx = it.invocation.args[1] as AppointmentValidationService.AppointmentValidationContext.Update
        ctx.project = ProjectDto.valid()
        ValidationResult.success()
      }
      every { appointmentEventService.hasUpdateAlreadyBeenSent(any()) } returns false

      every {
        communityPaybackAndDeliusClient.updateAppointment(any(), any(), any())
      } throws WebClientResponseExceptionFactory.badRequest("didn't look good")

      assertThatThrownBy {
        service.updateAppointment(
          existingAppointment = existingAppointment,
          update = updateRequest,
          trigger = TRIGGER,
        )
      }.isInstanceOf(InternalServerErrorException::class.java).hasMessage("Bad request returned updating an appointment. Upstream response is 'didn't look good'")
    }
  }

  @Nested
  inner class PendingCreditsTest {
    private val baseAppointment = AppointmentDto.valid()
    private val upwDetailsId = UnpaidWorkDetailsIdDto(baseAppointment.offender.crn, baseAppointment.deliusEventNumber)
    private val details = UnpaidWorkDetailsDto.valid().copy(completedMinutes = 100, completedEteMinutes = 20, remainingEteMinutes = 60)

    private fun projectType(group: ProjectTypeGroupDto) = ProjectTypeDto.valid().copy(group = group)

    private fun prepared(existingGroup: ProjectTypeGroupDto, newGroup: ProjectTypeGroupDto, existingCredit: Long, newCredit: Long) = PreparedAppointmentUpdate(
      existingAppointment = baseAppointment.copy(projectType = projectType(existingGroup), minutesCredited = existingCredit),
      deliusUpdate = mockk<NDUpdateAppointment>(),
      event = mockk(relaxed = true) {
        every { minutesToCredit } returns java.time.Duration.ofMinutes(newCredit)
        every { project } returns ProjectDto.valid().copy(projectType = projectType(newGroup))
      },
    )

    @Test
    fun `moving a credited appointment into ETE uses ETE allowance without changing total credit`() {
      val pending = PendingCredits()
      pending.record(prepared(ProjectTypeGroupDto.GROUP, ProjectTypeGroupDto.ETE, existingCredit = 60, newCredit = 60))

      val adjusted = pending.applyTo(upwDetailsId, details)

      assertThat(adjusted.completedMinutes).isEqualTo(100)
      assertThat(adjusted.completedEteMinutes).isEqualTo(80)
      assertThat(adjusted.remainingEteMinutes).isZero()
    }

    @Test
    fun `moving a credited appointment out of ETE releases its ETE allowance`() {
      val pending = PendingCredits()
      pending.record(prepared(ProjectTypeGroupDto.ETE, ProjectTypeGroupDto.GROUP, existingCredit = 60, newCredit = 60))

      val adjusted = pending.applyTo(upwDetailsId, details)

      assertThat(adjusted.completedMinutes).isEqualTo(100)
      assertThat(adjusted.completedEteMinutes).isEqualTo(-40)
      assertThat(adjusted.remainingEteMinutes).isEqualTo(120)
    }
  }

  @Nested
  inner class ApplyPreparedUpdates {
    private val existing = AppointmentDto.valid()
    private val staleEntity = existing.toAppointmentEntity("A", "B", null)
    private val prepared = PreparedAppointmentUpdate(
      existingAppointment = existing,
      deliusUpdate = mockk<NDUpdateAppointment>(),
      event = AppointmentUpdatedEvent(
        updateDto = UpdateAppointmentDto.valid(),
        project = ProjectDto.valid(),
        pickUpLocation = null,
        contactOutcome = null,
        minutesToCredit = null,
        appointmentEntity = staleEntity,
        existingAppointment = existing,
        trigger = TRIGGER,
      ),
    )

    @Test
    fun `sends all prepared updates to Delius in a single bulk call`() {
      service.applyPreparedUpdates(PROJECT_CODE, listOf(prepared))

      verify(exactly = 1) {
        communityPaybackAndDeliusClient.updateAppointments(
          PROJECT_CODE,
          NDUpdateAppointments(listOf(NDUpdateAppointmentItem(prepared.event.updateDto.deliusId, prepared.deliusUpdate))),
        )
      }
      verify(exactly = 1) { springEventPublisher.publishEvent(any()) }
    }

    @Test
    fun `no events are published when the bulk call fails`() {
      every { communityPaybackAndDeliusClient.updateAppointments(any(), any()) } throws WebClientResponseExceptionFactory.conflict()

      assertThatThrownBy { service.applyPreparedUpdates(PROJECT_CODE, listOf(prepared)) }
        .isInstanceOf(WebClientResponseException.Conflict::class.java)

      verify(exactly = 0) { springEventPublisher.publishEvent(any()) }
    }

    @Test
    fun `publishes events referencing the entity reloaded in the transaction`() {
      val managedEntity = existing.toAppointmentEntity("A", "B", null)
      every { appointmentEntityRepository.findByDeliusId(existing.id) } returns managedEntity
      val published = slot<AppointmentUpdatedEvent>()
      every { springEventPublisher.publishEvent(capture(published)) } returns Unit

      service.applyPreparedUpdates(PROJECT_CODE, listOf(prepared))

      assertThat(published.captured.appointmentEntity).isSameAs(managedEntity)
    }

    @Test
    fun `HTTP failures publishing events are not reported as a Delius rejection`() {
      every { springEventPublisher.publishEvent(any()) } throws WebClientResponseExceptionFactory.conflict()

      assertThatThrownBy { service.applyPreparedUpdates(PROJECT_CODE, listOf(prepared)) }
        .isInstanceOf(BulkUpdateEventPublicationException::class.java)
        .hasMessageContaining("updated in Delius but publishing the update events failed")
    }
  }
}
