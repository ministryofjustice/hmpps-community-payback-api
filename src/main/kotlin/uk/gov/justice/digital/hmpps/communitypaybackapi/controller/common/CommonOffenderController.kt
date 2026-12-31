package uk.gov.justice.digital.hmpps.communitypaybackapi.controller.common

import io.swagger.v3.oas.annotations.Operation
import org.springframework.http.MediaType
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import uk.gov.justice.digital.hmpps.communitypaybackapi.controller.internal.notFound
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CommonCaseDetailsSummaryDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.DisabilityDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PersonalCircumstancesDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.RegistrationDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.ContextService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.OffenderService

@CommonController
@RequestMapping(
  "/common/offenders",
  produces = [MediaType.APPLICATION_JSON_VALUE],
)
class CommonOffenderController(private val offenderService: OffenderService, private val contextService: ContextService) {
  @GetMapping("/{crn}/summary")
  @Operation(description = "Get offender summary by CRN")
  fun getOffenderSummary(@PathVariable crn: String): CommonCaseDetailsSummaryDto = offenderService.getCommonOffenderSummaryByCrn(crn, contextService.getUserName())
    ?: notFound("Offender Summary", crn)

  @GetMapping("/{crn}/registrations")
  @Operation(description = "Get risk registrations by CRN. Empty for limited (LAO) cases")
  fun getRegistrations(@PathVariable crn: String): List<RegistrationDto> = offenderService.getRegistrations(crn, contextService.getUserName())
    ?: notFound("Registrations", crn)

  @GetMapping("/{crn}/disabilities")
  @Operation(description = "Get disabilities by CRN. Empty for limited (LAO) cases")
  fun getDisabilities(@PathVariable crn: String): List<DisabilityDto> = offenderService.getDisabilities(crn, contextService.getUserName())
    ?: notFound("Disabilities", crn)

  @GetMapping("/{crn}/personal-circumstances")
  @Operation(description = "Get all personal circumstances by CRN, e.g. boot and clothing sizes. Empty for limited (LAO) cases")
  fun getPersonalCircumstances(@PathVariable crn: String): List<PersonalCircumstancesDto> = offenderService.getPersonalCircumstancesForUser(crn, contextService.getUserName())
    ?: notFound("Personal Circumstances", crn)

  @GetMapping("/{crn}/riskSummary")
  fun getRisk(@PathVariable crn: String): String = offenderService.getRiskSummary(crn) ?: notFound("Risk Summary", crn)
}
