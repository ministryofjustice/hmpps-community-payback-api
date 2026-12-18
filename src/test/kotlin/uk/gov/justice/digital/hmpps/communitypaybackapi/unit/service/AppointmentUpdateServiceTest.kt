package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service

import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.RelaxedMockK
import io.mockk.junit5.MockKExtension
import io.mockk.slot
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.CommunityPaybackAndDeliusClient
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpdateAppointment
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.validation.ValidationResult
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.OffenderNameDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PickUpDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.ConflictException
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.exceptions.InternalServerErrorException
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.dto.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentEventTrigger
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentRetrievalService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentUpdateService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.AppointmentValidationService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.OffenderService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.ProjectService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.UnpaidWorkDetailsWithName
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.UpdateAppointmentValidationService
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
}
