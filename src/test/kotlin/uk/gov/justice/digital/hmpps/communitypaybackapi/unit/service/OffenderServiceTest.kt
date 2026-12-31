package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service

import io.mockk.every
import io.mockk.impl.annotations.InjectMockKs
import io.mockk.impl.annotations.MockK
import io.mockk.junit5.MockKExtension
import io.mockk.verify
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.AllRoshRisk
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.ArnsClient
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.CommunityPaybackAndDeliusClient
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCaseDetailsSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCodeDescription
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDPersonalCircumstances
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDRegistrationResponse
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpwDetails
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.OverallRiskLevel
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.RiskRoshSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.PersonalCircumstancesTypeDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.RegistrationDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UnpaidWorkDetailsIdDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.OffenderService
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toOffenderNameDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.unit.util.WebClientResponseExceptionFactory

@ExtendWith(MockKExtension::class)
class OffenderServiceTest {

  companion object {
    const val CRN = "CRN1"
    const val USER_NAME = "USERNAME"
  }

  @MockK
  lateinit var communityPaybackAndDeliusClient: CommunityPaybackAndDeliusClient

  @MockK
  lateinit var arnsClient: ArnsClient

  @InjectMockKs
  private lateinit var service: OffenderService

  @Nested
  inner class GetUnpaidWorkDetailsWithName {
    @Test
    fun `returns selected event and internal name from one fresh summary per call`() {
      val summary = NDCaseDetailsSummary.valid().let {
        it.copy(
          case = it.case.copy(currentRestriction = true, currentExclusion = true),
          unpaidWorkDetails = listOf(
            NDUpwDetails.valid().copy(eventNumber = 1),
            NDUpwDetails.valid().copy(eventNumber = 2, completedMinutes = 100),
          ),
        )
      }
      val updated = summary.copy(unpaidWorkDetails = listOf(summary.unpaidWorkDetails[1].copy(completedMinutes = 200)))
      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, null) } returnsMany listOf(summary, updated)

      val first = service.getUnpaidWorkDetailsWithName(UnpaidWorkDetailsIdDto(CRN, 2))
      val second = service.getUnpaidWorkDetailsWithName(UnpaidWorkDetailsIdDto(CRN, 2))

      assertThat(first?.unpaidWorkDetails).isEqualTo(summary.unpaidWorkDetails[1].toDto())
      assertThat(first?.offenderName).isEqualTo(summary.case.toOffenderNameDto())
      assertThat(second?.unpaidWorkDetails?.completedMinutes).isEqualTo(200)
      verify(exactly = 2) { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, null) }
    }

    @Test
    fun `missing event returns no unpaid work details`() {
      val summary = NDCaseDetailsSummary.valid().copy(unpaidWorkDetails = emptyList())
      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, null) } returns summary

      val result = service.getUnpaidWorkDetailsWithName(UnpaidWorkDetailsIdDto(CRN, 2))

      assertThat(result?.unpaidWorkDetails).isNull()
      assertThat(result?.offenderName).isEqualTo(summary.case.toOffenderNameDto())
      verify(exactly = 1) { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, null) }
    }

    @Test
    fun `missing case returns null`() {
      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, null) } throws WebClientResponseExceptionFactory.notFound()

      assertThat(service.getUnpaidWorkDetailsWithName(UnpaidWorkDetailsIdDto(CRN, 2))).isNull()
      verify(exactly = 1) { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, null) }
    }
  }

  @Nested
  inner class GetRiskSummary {

    @Test
    fun `Entry exists, return value`() {
      every { arnsClient.rosh(CRN) } returns AllRoshRisk(RiskRoshSummary(OverallRiskLevel.HIGH))

      val result = service.getRiskSummary(CRN)

      assertThat(result).isEqualTo("HIGH")
    }

    @Test
    fun `Entry doesnt exist, return null`() {
      every { arnsClient.rosh(CRN) } throws WebClientResponseExceptionFactory.notFound()

      val result = service.getRiskSummary(CRN)

      assertThat(result).isNull()
    }
  }

  @Nested
  inner class GetOffenderSummaryByCrn {

    @Test
    fun `returns offender summary when found`() {
      val caseDetailsSummary = NDCaseDetailsSummary.valid().copy(
        unpaidWorkDetails = listOf(
          NDUpwDetails.valid(),
          NDUpwDetails.valid(),
          NDUpwDetails.valid(),
          NDUpwDetails.valid(),
        ),
      )

      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, USER_NAME) } returns caseDetailsSummary

      val result = service.getOffenderSummaryByCrn(CRN, USER_NAME)

      result!!.unpaidWorkDetails.forEachIndexed { index, detail ->
        assertThat(detail.eventNumber).isEqualTo(caseDetailsSummary.unpaidWorkDetails[index].eventNumber)
        assertThat(detail.requiredMinutes).isEqualTo(caseDetailsSummary.unpaidWorkDetails[index].requiredMinutes)
        assertThat(detail.completedEteMinutes).isEqualTo(caseDetailsSummary.unpaidWorkDetails[index].completedEteMinutes)
        assertThat(detail.adjustments).isEqualTo(caseDetailsSummary.unpaidWorkDetails[index].adjustments)
      }
      verify(exactly = 1) { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, USER_NAME) }
    }

    @Test
    fun `returns offender summary when username is null`() {
      val caseDetailsSummary = NDCaseDetailsSummary.valid()

      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, null) } returns caseDetailsSummary

      val result = service.getOffenderSummaryByCrn(CRN, null)

      assertThat(result?.unpaidWorkDetails).hasSize(caseDetailsSummary.unpaidWorkDetails.size)
      verify(exactly = 1) { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, null) }
    }

    @Test
    fun `returns null when offender not found`() {
      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, USER_NAME) } throws WebClientResponseExceptionFactory.notFound()

      val result = service.getOffenderSummaryByCrn(CRN, USER_NAME)

      assertThat(result).isNull()
    }
  }

  @Nested
  inner class GetUnpaidWorkDetails {

    @Test
    fun `return details when found`() {
      val caseDetailsSummary = NDCaseDetailsSummary.valid().copy(
        unpaidWorkDetails = listOf(
          NDUpwDetails.valid().copy(
            eventNumber = 4,
            requiredMinutes = 1L,
          ),
          NDUpwDetails.valid().copy(
            eventNumber = 5,
            requiredMinutes = 2L,
          ),
          NDUpwDetails.valid().copy(
            eventNumber = 6,
            requiredMinutes = 3L,
          ),
        ),
      )

      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, USER_NAME) } returns caseDetailsSummary

      val result = service.getUnpaidWorkDetails(UnpaidWorkDetailsIdDto(CRN, 5), USER_NAME)!!

      assertThat(result.eventNumber).isEqualTo(5)
      assertThat(result.requiredMinutes).isEqualTo(2L)
    }

    @Test
    fun `return details when username is not passed`() {
      val caseDetailsSummary = NDCaseDetailsSummary.valid().copy(
        unpaidWorkDetails = listOf(
          NDUpwDetails.valid().copy(
            eventNumber = 5,
          ),
        ),
      )

      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, null) } returns caseDetailsSummary

      val result = service.getUnpaidWorkDetails(UnpaidWorkDetailsIdDto(CRN, 5))!!

      assertThat(result.eventNumber).isEqualTo(5)
      verify(exactly = 1) { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, null) }
    }
  }

  @Test
  fun `returns null when offender not found`() {
    every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, USER_NAME) } throws WebClientResponseExceptionFactory.notFound()

    val result = service.getUnpaidWorkDetails(UnpaidWorkDetailsIdDto(CRN, 1), USER_NAME)

    assertThat(result).isNull()
  }

  @Test
  fun `returns null when unpaid work details not found`() {
    val caseDetailsSummary = NDCaseDetailsSummary.valid().copy(
      unpaidWorkDetails = listOf(
        NDUpwDetails.valid().copy(
          eventNumber = 4,
          requiredMinutes = 1L,
        ),
      ),
    )

    every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, USER_NAME) } returns caseDetailsSummary

    val result = service.getUnpaidWorkDetails(UnpaidWorkDetailsIdDto(CRN, 5), USER_NAME)

    assertThat(result).isNull()
  }

  @Nested
  inner class GetNameIgnoringLimitedStatusTest {

    @Test
    fun `returns offender name when found`() {
      val caseDetailsSummary = NDCaseDetailsSummary.valid().copy(
        unpaidWorkDetails = listOf(
          NDUpwDetails.valid(),
          NDUpwDetails.valid(),
          NDUpwDetails.valid(),
          NDUpwDetails.valid(),
        ),
      )

      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, null) } returns caseDetailsSummary

      val result = service.getNameIgnoringLimitedStatus(CRN)

      assertThat(result).isNotNull
      assertThat(result!!.forename).isEqualTo(caseDetailsSummary.case.name.forename)
      assertThat(result.surname).isEqualTo(caseDetailsSummary.case.name.surname)
      verify(exactly = 1) { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, null) }
    }

    @Test
    fun `returns null when offender not found`() {
      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, null) } throws WebClientResponseExceptionFactory.notFound()

      val result = service.getNameIgnoringLimitedStatus(CRN)

      assertThat(result).isNull()
    }
  }

  @Nested
  inner class GetPersonalCircumstancesTest {
    @Test
    fun `returns null when offender not found`() {
      every { communityPaybackAndDeliusClient.getPersonalCircumstances(CRN) } throws WebClientResponseExceptionFactory.notFound()

      val result = service.getPersonalCircumstances(CRN)

      assertThat(result).isNull()
    }

    @Test
    fun `returns personal circumstances when offender is found`() {
      every { communityPaybackAndDeliusClient.getPersonalCircumstances(CRN) } returns listOf(NDPersonalCircumstances.valid("K", "K09"))

      val result = service.getPersonalCircumstances(CRN)

      assertThat(result).isNotNull
      assertThat(result).hasSize(1)
    }

    @Test
    fun `returns every travel time circumstance and excludes other types and subtypes`() {
      every { communityPaybackAndDeliusClient.getPersonalCircumstances(CRN) } returns listOf(
        NDPersonalCircumstances.valid("K", "K09"),
        NDPersonalCircumstances.valid("K", "K08"),
        NDPersonalCircumstances.valid("A", "K09"),
        NDPersonalCircumstances.valid("K", null),
        NDPersonalCircumstances.valid("K", "K09"),
      )

      val result = service.getPersonalCircumstances(CRN, type = PersonalCircumstancesTypeDto.TRAVEL_TIME)

      assertThat(result).hasSize(2)
      assertThat(result!!.map { it.subType?.code }).containsOnly("K09")
    }
  }

  @Nested
  inner class GetRegistrationsTest {
    @Test
    fun `returns registrations for visible case`() {
      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, USER_NAME) } returns NDCaseDetailsSummary.valid()
      every { communityPaybackAndDeliusClient.getRegistrations(CRN) } returns
        NDRegistrationResponse(listOf(NDCodeDescription("RHRH", "High RoSH")))

      assertThat(service.getRegistrations(CRN, USER_NAME)).containsExactly(RegistrationDto("RHRH", "High RoSH"))
    }

    @Test
    fun `returns nothing for limited case without calling registrations`() {
      val limited = NDCaseDetailsSummary.valid().let { it.copy(case = it.case.copy(currentExclusion = true)) }
      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, USER_NAME) } returns limited

      assertThat(service.getRegistrations(CRN, USER_NAME)).isEmpty()
      verify(exactly = 0) { communityPaybackAndDeliusClient.getRegistrations(any()) }
    }

    @Test
    fun `returns null if case not found`() {
      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, USER_NAME) } throws WebClientResponseExceptionFactory.notFound()

      assertThat(service.getRegistrations(CRN, USER_NAME)).isNull()
    }
  }

  @Nested
  inner class GetPersonalCircumstancesForUserTest {
    @Test
    fun `returns personal circumstances for visible case`() {
      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, USER_NAME) } returns NDCaseDetailsSummary.valid()
      every { communityPaybackAndDeliusClient.getPersonalCircumstances(CRN) } returns listOf(NDPersonalCircumstances.valid("K", "K09"))

      assertThat(service.getPersonalCircumstancesForUser(CRN, USER_NAME)).hasSize(1)
    }

    @Test
    fun `returns nothing for limited case without fetching circumstances`() {
      val limited = NDCaseDetailsSummary.valid().let { it.copy(case = it.case.copy(currentRestriction = true)) }
      every { communityPaybackAndDeliusClient.getUpwDetailsSummary(CRN, USER_NAME) } returns limited

      assertThat(service.getPersonalCircumstancesForUser(CRN, USER_NAME)).isEmpty()
      verify(exactly = 0) { communityPaybackAndDeliusClient.getPersonalCircumstances(any()) }
    }
  }
}
