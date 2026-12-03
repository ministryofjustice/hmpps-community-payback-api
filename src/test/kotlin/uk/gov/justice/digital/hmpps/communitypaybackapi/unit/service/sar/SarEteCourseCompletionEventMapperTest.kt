package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service.sar

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionEventResolutionEntity
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EteCourseCompletionResolution
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.entity.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.sar.toSarEntry

class SarEteCourseCompletionEventMapperTest {

  @Test
  fun `appointment created`() {
    val resolution = sarResolution(deliusAppointmentCreated = true, deliusAppointmentIds = listOf(1L))

    assertThat(resolution["appointmentCreated"]).isEqualTo(true)
    assertThat(resolution["appointmentUpdated"]).isEqualTo(false)
  }

  @Test
  fun `multiple appointments created`() {
    val resolution = sarResolution(deliusAppointmentCreated = true, deliusAppointmentIds = listOf(1L, 2L))

    assertThat(resolution["appointmentCreated"]).isEqualTo(true)
    assertThat(resolution["appointmentUpdated"]).isEqualTo(false)
  }

  @Test
  fun `appointment updated`() {
    val resolution = sarResolution(deliusAppointmentCreated = false, deliusAppointmentIds = listOf(1L))

    assertThat(resolution["appointmentCreated"]).isEqualTo(false)
    assertThat(resolution["appointmentUpdated"]).isEqualTo(true)
  }

  @Test
  fun `appointment updated and further appointments created`() {
    val resolution = sarResolution(deliusAppointmentCreated = false, deliusAppointmentIds = listOf(1L, 2L))

    assertThat(resolution["appointmentCreated"]).isEqualTo(true)
    assertThat(resolution["appointmentUpdated"]).isEqualTo(true)
  }

  @Test
  fun `no appointment created or updated`() {
    val resolution = sarResolution(
      resolution = EteCourseCompletionResolution.DONT_CREDIT_TIME,
      deliusAppointmentCreated = null,
      deliusAppointmentIds = emptyList(),
    )

    assertThat(resolution["appointmentCreated"]).isEqualTo(false)
    assertThat(resolution["appointmentUpdated"]).isEqualTo(false)
  }

  private fun sarResolution(
    resolution: EteCourseCompletionResolution = EteCourseCompletionResolution.CREDIT_TIME,
    deliusAppointmentCreated: Boolean?,
    deliusAppointmentIds: List<Long>,
  ): Map<*, *> {
    val event = EteCourseCompletionEventEntity.valid()
    event.resolution = EteCourseCompletionEventResolutionEntity.valid().copy(
      eteCourseCompletionEvent = event,
      resolution = resolution,
      deliusAppointmentId = deliusAppointmentIds.firstOrNull(),
      deliusAppointmentIds = deliusAppointmentIds,
      deliusAppointmentCreated = deliusAppointmentCreated,
    )

    return event.toSarEntry()["resolution"] as Map<*, *>
  }
}
