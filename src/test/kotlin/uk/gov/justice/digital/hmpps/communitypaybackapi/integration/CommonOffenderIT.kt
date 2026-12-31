package uk.gov.justice.digital.hmpps.communitypaybackapi.integration

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.AllRoshRisk
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCaseSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCodeDescription
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDDisability
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDGrade
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDPersonManager
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDPersonalCircumstances
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDRegistrationResponse
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDRequirementManager
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDSupervisorName
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpwDetails
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.OverallRiskLevel
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.RiskRoshSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.common.ErrorResponse
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CommonCaseDetailsSummaryDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.DisabilityDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ManagerDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.OffenderDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PersonalCircumstancesDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.RegistrationDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.RequirementManagerDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.util.bodyAsObject
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.wiremock.ArnsMockServer
import uk.gov.justice.digital.hmpps.communitypaybackapi.integration.wiremock.CommunityPaybackAndDeliusMockServer
import java.time.LocalDate

class CommonOffenderIT : IntegrationTestBase() {

  companion object {
    const val CRN = "X123456"
  }

  @Nested
  @DisplayName("GET /common/offenders/{crn}/summary")
  inner class GetOffenderSummaryEndpoint {

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.get()
        .uri("/common/offenders/$CRN/summary")
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      webTestClient.get()
        .uri("/common/offenders/$CRN/summary")
        .headers(setAuthorisation())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.get()
        .uri("/common/offenders/$CRN/summary")
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @ParameterizedTest
    @ValueSource(strings = ["ROLE_COMMUNITY_PAYBACK__COMMUNITY_PAYBACK_UI", "ROLE_COMMUNITY_PAYBACK__SUPERVISOR"])
    fun `should return OK with offender summary`(role: String) {
      val ndCaseDetail = NDUpwDetails.valid().copy(requiredMinutes = 1000, completedMinutes = 400, adjustments = -60)
      val ndCaseSummary = NDCaseSummary.Companion.valid()
      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(CRN, ndCaseSummary, listOf(ndCaseDetail), "AUTH_ADM")

      val result = webTestClient.get()
        .uri("/common/offenders/$CRN/summary")
        .headers(setAuthorisation(username = "AUTH_ADM", roles = listOf(role)))
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<CommonCaseDetailsSummaryDto>()

      assertThat(result.unpaidWorkDetails.size).isEqualTo(1)
      val caseSummaryDetail = result.unpaidWorkDetails[0]
      assertThat(caseSummaryDetail.eventNumber).isEqualTo(ndCaseDetail.eventNumber)
      assertThat(caseSummaryDetail.requiredMinutes).isEqualTo(ndCaseDetail.requiredMinutes)
      assertThat(caseSummaryDetail.completedEteMinutes).isEqualTo(ndCaseDetail.completedEteMinutes)
      assertThat(caseSummaryDetail.totalAdjustmentMinutes).isEqualTo(-60)
      assertThat(caseSummaryDetail.attendedAppointmentsMinutes).isEqualTo(400)
      assertThat(caseSummaryDetail.completedMinutes).isEqualTo(460)
      assertThat(caseSummaryDetail.remainingMinutes).isEqualTo(540)
    }

    @Test
    fun `should return 404 when offender not found`() {
      val nonExistentCrn = "NONEXISTENT"

      CommunityPaybackAndDeliusMockServer.setGetUpwDetailsSummary404Response(crn = nonExistentCrn)

      webTestClient.get()
        .uri("/common/offenders/$nonExistentCrn/summary")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isNotFound
    }
  }

  @Nested
  @DisplayName("GET /common/offenders/{crn}/summary - supervisor data points")
  inner class GetOffenderSummaryDataPoints {

    @Test
    fun `should include managers and notes for a full case`() {
      val manager = NDSupervisorName("Pat", "Smith", "Q")
      val case = NDCaseSummary.valid().copy(
        personManager = NDPersonManager(manager, NDGrade("PO", "Probation Officer")),
        requirementManagers = listOf(NDRequirementManager(12L, NDSupervisorName("Req", "Manager", null), null)),
      )
      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(
        CRN,
        case,
        listOf(NDUpwDetails.valid().copy(notes = "Size 9 boots")),
        "AUTH_ADM",
      )

      val result = webTestClient.get()
        .uri("/common/offenders/$CRN/summary")
        .headers(setAuthorisation(username = "AUTH_ADM", roles = listOf("ROLE_COMMUNITY_PAYBACK__SUPERVISOR")))
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<CommonCaseDetailsSummaryDto>()

      val offender = result.offender as OffenderDto.OffenderFullDto
      assertThat(offender.orderManager).isEqualTo(ManagerDto("Pat", "Q", "Smith", "Probation Officer"))
      assertThat(offender.requirementManagers).containsExactly(RequirementManagerDto(12L, ManagerDto("Req", null, "Manager", null)))
      assertThat(result.unpaidWorkDetails.single().notes).isEqualTo("Size 9 boots")
    }

    @Test
    fun `should include only the active limitation message and hide notes for a limited case`() {
      val case = NDCaseSummary.valid().copy(
        currentExclusion = true,
        exclusionMessage = "You are excluded",
        currentRestriction = false,
        restrictionMessage = "stale",
      )
      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(CRN, case, listOf(NDUpwDetails.valid().copy(notes = "sensitive notes")), "AUTH_ADM")

      val result = webTestClient.get()
        .uri("/common/offenders/$CRN/summary")
        .headers(setAuthorisation(username = "AUTH_ADM", roles = listOf("ROLE_COMMUNITY_PAYBACK__SUPERVISOR")))
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<CommonCaseDetailsSummaryDto>()

      val offender = result.offender as OffenderDto.OffenderLimitedDto
      assertThat(result.unpaidWorkDetails.single().notes).isNull()
      assertThat(offender.exclusionMessage).isEqualTo("You are excluded")
      assertThat(offender.restrictionMessage).isNull()
    }
  }

  @Nested
  @DisplayName("GET /common/offenders/{crn}/registrations")
  inner class GetRegistrations {

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.get().uri("/common/offenders/$CRN/registrations").exchange().expectStatus().isUnauthorized
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.get()
        .uri("/common/offenders/$CRN/registrations")
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return registrations for a visible case`() {
      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(CRN, NDCaseSummary.valid(), emptyList(), "AUTH_ADM")
      CommunityPaybackAndDeliusMockServer.setupGetRegistrationsResponse(
        CRN,
        NDRegistrationResponse(listOf(NDCodeDescription("RHRH", "High RoSH"), NDCodeDescription("RVAD", "Weapons"))),
      )

      val result = webTestClient.get()
        .uri("/common/offenders/$CRN/registrations")
        .headers(setAuthorisation(username = "AUTH_ADM", roles = listOf("ROLE_COMMUNITY_PAYBACK__SUPERVISOR")))
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<List<RegistrationDto>>()

      assertThat(result).containsExactly(RegistrationDto("RHRH", "High RoSH"), RegistrationDto("RVAD", "Weapons"))
    }

    @Test
    fun `should return empty list for a limited case`() {
      val limited = NDCaseSummary.valid().copy(currentRestriction = true)
      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(CRN, limited, emptyList(), "AUTH_ADM")
      CommunityPaybackAndDeliusMockServer.setupGetRegistrationsResponse(CRN, NDRegistrationResponse(listOf(NDCodeDescription("RHRH", "High RoSH"))))

      val result = webTestClient.get()
        .uri("/common/offenders/$CRN/registrations")
        .headers(setAuthorisation(username = "AUTH_ADM", roles = listOf("ROLE_COMMUNITY_PAYBACK__SUPERVISOR")))
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<List<RegistrationDto>>()

      assertThat(result).isEmpty()
    }

    @Test
    fun `should return 404 when offender not found`() {
      CommunityPaybackAndDeliusMockServer.setGetUpwDetailsSummary404Response(CRN)

      webTestClient.get()
        .uri("/common/offenders/$CRN/registrations")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isNotFound
    }
  }

  @Nested
  @DisplayName("GET /common/offenders/{crn}/disabilities")
  inner class GetDisabilities {

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.get().uri("/common/offenders/$CRN/disabilities").exchange().expectStatus().isUnauthorized
    }

    @Test
    fun `should return disabilities for a visible case`() {
      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(CRN, NDCaseSummary.valid(), emptyList(), "AUTH_ADM")
      CommunityPaybackAndDeliusMockServer.setupGetDisabilitiesResponse(
        CRN,
        listOf(NDDisability(NDCodeDescription("D", "Medical"), NDCodeDescription("E", "Epilepsy"), null, LocalDate.of(2020, 1, 2), null, "Carries medication")),
      )

      val result = webTestClient.get()
        .uri("/common/offenders/$CRN/disabilities")
        .headers(setAuthorisation(username = "AUTH_ADM", roles = listOf("ROLE_COMMUNITY_PAYBACK__SUPERVISOR")))
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<List<DisabilityDto>>()

      val disability = result.single()
      assertThat(disability.condition?.description).isEqualTo("Epilepsy")
      assertThat(disability.startDate).isEqualTo(LocalDate.of(2020, 1, 2))
      assertThat(disability.notes).isEqualTo("Carries medication")
    }

    @Test
    fun `should return empty list for a limited case`() {
      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(CRN, NDCaseSummary.valid().copy(currentExclusion = true), emptyList(), "AUTH_ADM")

      val result = webTestClient.get()
        .uri("/common/offenders/$CRN/disabilities")
        .headers(setAuthorisation(username = "AUTH_ADM", roles = listOf("ROLE_COMMUNITY_PAYBACK__SUPERVISOR")))
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<List<DisabilityDto>>()

      assertThat(result).isEmpty()
    }
  }

  @Nested
  @DisplayName("GET /common/offenders/{crn}/personal-circumstances")
  inner class GetPersonalCircumstances {

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.get().uri("/common/offenders/$CRN/personal-circumstances").exchange().expectStatus().isUnauthorized
    }

    @Test
    fun `should return personal circumstances for a visible case`() {
      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(CRN, NDCaseSummary.valid(), emptyList(), "AUTH_ADM")
      CommunityPaybackAndDeliusMockServer.setupGetPersonalCircumstancesResponse(
        CRN,
        listOf(NDPersonalCircumstances.valid("K", "K09"), NDPersonalCircumstances.valid("A", null)),
      )

      val result = webTestClient.get()
        .uri("/common/offenders/$CRN/personal-circumstances")
        .headers(setAuthorisation(username = "AUTH_ADM", roles = listOf("ROLE_COMMUNITY_PAYBACK__SUPERVISOR")))
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<List<PersonalCircumstancesDto>>()

      assertThat(result.map { it.type.code }).containsExactly("K", "A")
    }

    @ParameterizedTest
    @ValueSource(strings = ["exclusion", "restriction"])
    fun `should return empty list for a limited case`(limitation: String) {
      val limited = NDCaseSummary.valid().copy(
        currentExclusion = limitation == "exclusion",
        currentRestriction = limitation == "restriction",
      )
      CommunityPaybackAndDeliusMockServer.setupGetUpwDetailsSummaryResponse(CRN, limited, emptyList(), "AUTH_ADM")
      CommunityPaybackAndDeliusMockServer.setupGetPersonalCircumstancesResponse(CRN, listOf(NDPersonalCircumstances.valid("K", "K09")))

      val result = webTestClient.get()
        .uri("/common/offenders/$CRN/personal-circumstances")
        .headers(setAuthorisation(username = "AUTH_ADM", roles = listOf("ROLE_COMMUNITY_PAYBACK__SUPERVISOR")))
        .exchange()
        .expectStatus()
        .isOk
        .bodyAsObject<List<PersonalCircumstancesDto>>()

      assertThat(result).isEmpty()
    }

    @Test
    fun `should return 404 when offender not found`() {
      CommunityPaybackAndDeliusMockServer.setGetUpwDetailsSummary404Response(CRN)

      webTestClient.get()
        .uri("/common/offenders/$CRN/personal-circumstances")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isNotFound
    }
  }

  @Nested
  @DisplayName("GET /common/offenders/{crn}/riskSummary")
  inner class GetOffenderRisk {

    @Test
    fun `should return unauthorized if no token`() {
      webTestClient.get()
        .uri("/common/offenders/CRN123/riskSummary")
        .exchange()
        .expectStatus()
        .isUnauthorized
    }

    @Test
    fun `should return forbidden if no role`() {
      webTestClient.get()
        .uri("/common/offenders/CRN123/riskSummary")
        .headers(setAuthorisation())
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `should return forbidden if wrong role`() {
      webTestClient.get()
        .uri("/common/offenders/CRN123/riskSummary")
        .headers(setAuthorisation(roles = listOf("ROLE_WRONG")))
        .exchange()
        .expectStatus()
        .isForbidden
    }

    @Test
    fun `Should return 404 if offender risk can't be found`() {
      ArnsMockServer.roshNotFound("CRN123")

      val response = webTestClient.get()
        .uri("/common/offenders/CRN123/riskSummary")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isNotFound()
        .bodyAsObject<ErrorResponse>()

      assertThat(response.userMessage).isEqualTo("No resource found failure: Risk Summary not found for ID 'CRN123'")
    }

    @Test
    fun `Should return offender risk summary if found`() {
      ArnsMockServer.rosh(
        crn = "CRN123",
        allRoshRisk = AllRoshRisk(RiskRoshSummary(OverallRiskLevel.MEDIUM)),
      )

      val response = webTestClient.get()
        .uri("/common/offenders/CRN123/riskSummary")
        .addAdminUiAuthHeader()
        .exchange()
        .expectStatus()
        .isOk()
        .bodyAsObject<String>()

      assertThat(response).isEqualTo("MEDIUM")
    }
  }
}
