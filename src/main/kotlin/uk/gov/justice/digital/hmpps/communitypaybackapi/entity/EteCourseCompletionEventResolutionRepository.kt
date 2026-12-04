package uk.gov.justice.digital.hmpps.communitypaybackapi.entity

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
interface EteCourseCompletionEventResolutionRepository : JpaRepository<EteCourseCompletionEventResolutionEntity, UUID> {
  fun findFirstByEteCourseCompletionEventEmailOrderByCreatedAtDesc(email: String): EteCourseCompletionEventResolutionEntity?

  fun findFirstByEteCourseCompletionEventOfficeAndEteCourseCompletionEventCourseNameOrderByCreatedAtDesc(
    office: String,
    courseName: String,
  ): EteCourseCompletionEventResolutionEntity?

  @Query(
    value = """
      SELECT DISTINCT appointmentId
      FROM EteCourseCompletionEventResolutionEntity r
      JOIN r.deliusAppointmentIds appointmentId
      WHERE appointmentId IN (:appointmentIds)
    """,
  )
  fun existsByDeliusAppointmentId(appointmentIds: List<Long>): List<Long>
}
