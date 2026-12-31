package uk.gov.justice.digital.hmpps.communitypaybackapi.service

import org.springframework.stereotype.Service
import org.springframework.web.reactive.function.client.WebClientResponseException
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.ArnsClient
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.CommunityPaybackAndDeliusClient
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CaseDetailsSummaryDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CommonCaseDetailsSummaryDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.DisabilityDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.OffenderNameDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PersonalCircumstancesDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PersonalCircumstancesTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.RegistrationDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.isLimited
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toCommonDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toDomain
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toOffenderNameDto

@Service
class OffenderService(
  val communityPaybackAndDeliusClient: CommunityPaybackAndDeliusClient,
  val arnsClient: ArnsClient,
) {
  fun getRiskSummary(crn: String) = try {
    arnsClient.rosh(crn).summary.overallRiskLevel.toString()
  } catch (_: WebClientResponseException.NotFound) {
    null
  }

  fun ensureUnpaidWorkDetailsExist(upwDetailsId: UnpaidWorkDetailsIdDto, userName: String? = null) = getUnpaidWorkDetails(upwDetailsId, userName)

  fun getUnpaidWorkDetails(upwDetailsId: UnpaidWorkDetailsIdDto, userName: String? = null): UnpaidWorkDetailsDto? {
    val (crn, deliusEventNumber) = upwDetailsId
    return getOffenderSummaryByCrn(crn, userName)?.unpaidWorkDetails?.firstOrNull { it.eventNumber == deliusEventNumber }
  }

  fun getCommonOffenderSummaryByCrn(crn: String, userName: String?): CommonCaseDetailsSummaryDto? = getOffenderSummaryByCrn(crn, userName)?.toCommonDto()

  fun getOffenderSummaryByCrn(crn: String, userName: String?): CaseDetailsSummaryDto? = try {
    communityPaybackAndDeliusClient.getUpwDetailsSummary(crn, userName).toDto()
  } catch (_: WebClientResponseException.NotFound) {
    return null
  }

  /** Uses one fresh summary for validation and internal name persistence, including limited cases. */
  fun getUnpaidWorkDetailsWithName(upwDetailsId: UnpaidWorkDetailsIdDto): UnpaidWorkDetailsWithName? = try {
    communityPaybackAndDeliusClient.getUpwDetailsSummary(upwDetailsId.crn, null).let { summary ->
      UnpaidWorkDetailsWithName(
        unpaidWorkDetails = summary.unpaidWorkDetails.firstOrNull { it.eventNumber == upwDetailsId.deliusEventNumber }?.toDto(),
        offenderName = summary.case.toOffenderNameDto(),
      )
    }
  } catch (_: WebClientResponseException.NotFound) {
    null
  }

  fun getNameIgnoringLimitedStatus(crn: String): OffenderNameDto? = try {
    communityPaybackAndDeliusClient.getUpwDetailsSummary(crn, null).case.toOffenderNameDto()
  } catch (_: WebClientResponseException.NotFound) {
    null
  }

  /** Registrations are sensitive, so nothing is returned for limited (LAO) cases. */
  fun getRegistrations(crn: String, userName: String?): List<RegistrationDto>? = withVisibleCase(crn, userName) {
    communityPaybackAndDeliusClient.getRegistrations(crn).registrations.map { RegistrationDto(it.code, it.description) }
  }

  fun getDisabilities(crn: String, userName: String?): List<DisabilityDto>? = withVisibleCase(crn, userName) {
    communityPaybackAndDeliusClient.getDisabilities(crn).map { it.toDto() }
  }

  /** Personal circumstances include free-text notes, so nothing is returned for limited (LAO) cases. */
  fun getPersonalCircumstancesForUser(crn: String, userName: String?): List<PersonalCircumstancesDto>? = withVisibleCase(crn, userName) {
    communityPaybackAndDeliusClient.getPersonalCircumstances(crn).toDto()
  }

  private fun <T> withVisibleCase(crn: String, userName: String?, block: () -> List<T>): List<T>? = try {
    if (communityPaybackAndDeliusClient.getUpwDetailsSummary(crn, userName).case.isLimited()) emptyList() else block()
  } catch (_: WebClientResponseException.NotFound) {
    null
  }

  fun getPersonalCircumstances(crn: String, type: PersonalCircumstancesTypeDto? = null): List<PersonalCircumstancesDto>? = try {
    val filter = type?.toDomain()
    communityPaybackAndDeliusClient.getPersonalCircumstances(crn)
      .filter { filter == null || (it.type.code == filter.typeCode && it.subType?.code == filter.subTypeCode) }
      .toDto()
  } catch (_: WebClientResponseException.NotFound) {
    null
  }
}

data class UnpaidWorkDetailsWithName(
  val unpaidWorkDetails: UnpaidWorkDetailsDto?,
  val offenderName: OffenderNameDto,
)
