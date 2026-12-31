package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.CommunityPaybackAndDeliusClient
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpdateAppointmentExternalReferenceRequest
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreatedAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.DeliusAppointmentIdDto

@Service
class AppointmentLinkService(
  private val appointmentRetrievalService: AppointmentRetrievalService,
  private val communityPaybackAndDeliusClient: CommunityPaybackAndDeliusClient,
) {

  @Transactional
  fun linkDeliusAppointment(id: DeliusAppointmentIdDto): CreatedAppointmentDto? {
    val (appointment, deliusReference) = appointmentRetrievalService.getAppointmentWithDeliusReference(id) ?: return null

    val entity = appointmentRetrievalService.getOrCreateAppointmentEntity(appointment, null)

    if (deliusReference == null) {
      communityPaybackAndDeliusClient.setAppointmentReference(
        projectCode = id.projectCode,
        appointmentId = id.deliusAppointmentId,
        request = NDUpdateAppointmentExternalReferenceRequest(entity.id),
      )
    }

    return CreatedAppointmentDto(id = entity.id, deliusId = entity.deliusId)
  }
}
