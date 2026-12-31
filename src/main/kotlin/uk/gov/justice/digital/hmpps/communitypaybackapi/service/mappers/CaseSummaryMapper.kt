package uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers

import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCaseSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ManagerDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.OffenderDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.OffenderNameDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.RequirementManagerDto

fun NDCaseSummary.toDto() = if (isLimited()) {
  OffenderDto.OffenderLimitedDto(
    crn = crn,
    exclusionMessage = exclusionMessage.takeIf { currentExclusion },
    restrictionMessage = restrictionMessage.takeIf { currentRestriction },
  )
} else {
  OffenderDto.OffenderFullDto(
    crn = crn,
    forename = name.forename,
    surname = name.surname,
    middleNames = name.middleNames,
    dateOfBirth = dateOfBirth,
    orderManager = personManager?.let { ManagerDto(it.name.forename, it.name.middleName, it.name.surname, it.grade?.description) },
    requirementManagers = requirementManagers.map {
      RequirementManagerDto(it.requirementId, ManagerDto(it.name.forename, it.name.middleName, it.name.surname, it.grade?.description))
    },
  )
}

fun NDCaseSummary.toOffenderNameDto() = OffenderNameDto(this.name.forename, this.name.surname)

fun NDCaseSummary.isLimited() = this.currentExclusion || this.currentRestriction
