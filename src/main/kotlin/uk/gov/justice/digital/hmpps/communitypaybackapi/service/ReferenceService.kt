package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import org.springframework.stereotype.Service
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ContactOutcomeGroupDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ProjectTypeGroupDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.AdjustmentReasonEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.CommunityCampusPduEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ContactOutcomeGroup
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.EnforcementActionEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ProjectTypeEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.ProjectTypeGroup
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toDto

@Service
class ReferenceService(
  val adjustmentReasonEntity: AdjustmentReasonEntityRepository,
  val projectTypeEntityRepository: ProjectTypeEntityRepository,
  val contactOutcomeEntityRepository: ContactOutcomeEntityRepository,
  val communityCampusPduEntityRepository: CommunityCampusPduEntityRepository,
  val enforcementActionEntityRepository: EnforcementActionEntityRepository,
) {
  fun getAdjustmentReasons(needsLinkToAppointment: Boolean?) = if (needsLinkToAppointment != null) {
    adjustmentReasonEntity.findByNeedsLinkToAppointmentOrderByRankAscNameAsc(needsLinkToAppointment)
  } else {
    adjustmentReasonEntity.findAllByOrderByRankAscNameAsc()
  }.toDto()

  fun getProjectTypes(groups: List<ProjectTypeGroupDto>) = if (groups.isEmpty()) {
    projectTypeEntityRepository.findAllByOrderByNameAsc().toDto()
  } else {
    projectTypeEntityRepository.findByProjectTypeGroupInOrderByNameAsc(groups.map { ProjectTypeGroup.fromDto(it) }).toDto()
  }

  fun getContactOutcomes(
    group: ContactOutcomeGroupDto?,
  ) = if (group != null) {
    contactOutcomeEntityRepository.findByGroupsContainsOrderByRankAscNameAsc(ContactOutcomeGroup.fromDto(group))
  } else {
    contactOutcomeEntityRepository.findAllByOrderByRankAscNameAsc()
  }.toDto()

  fun getEnforcementActions() = enforcementActionEntityRepository.findAllByOrderByNameAsc().toDto()

  fun getCommunityCampusPdus() = communityCampusPduEntityRepository.findAllByOrderByNameAsc().toDto()
}
