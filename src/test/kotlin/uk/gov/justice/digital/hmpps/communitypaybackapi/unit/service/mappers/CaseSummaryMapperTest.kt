package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service.mappers

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCaseSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDGrade
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDName
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDPersonManager
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDRequirementManager
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDSupervisorName
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.ManagerDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.OffenderDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.RequirementManagerDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toOffenderNameDto
import java.time.LocalDate

class CaseSummaryMapperTest {

  @Nested
  inner class CaseSummaryToOffenderDto {

    @Test
    fun `If no limitations return OffenderFullDto`() {
      val result = NDCaseSummary(
        crn = "CRN123",
        name = NDName(
          forename = "thefore",
          surname = "thesur",
          middleNames = listOf("themid"),
        ),
        dateOfBirth = LocalDate.of(1983, 12, 11),
        currentExclusion = false,
        currentRestriction = false,
      ).toDto()

      assertThat(result).isInstanceOf(OffenderDto.OffenderFullDto::class.java)
      result as OffenderDto.OffenderFullDto

      assertThat(result.crn).isEqualTo("CRN123")
      assertThat(result.forename).isEqualTo("thefore")
      assertThat(result.surname).isEqualTo("thesur")
      assertThat(result.middleNames).contains("themid")
      assertThat(result.dateOfBirth).isEqualTo(LocalDate.of(1983, 12, 11))
    }

    @Test
    fun `If exclusion return OffenderLimitedDto`() {
      val result = NDCaseSummary.valid().copy(
        crn = "CRN123",
        currentExclusion = true,
        currentRestriction = false,
      ).toDto()

      assertThat(result).isInstanceOf(OffenderDto.OffenderLimitedDto::class.java)
      assertThat(result.crn).isEqualTo("CRN123")
    }

    @Test
    fun `If restriction return OffenderLimitedDto`() {
      val result = NDCaseSummary.valid().copy(
        crn = "CRN123",
        currentExclusion = false,
        currentRestriction = true,
      ).toDto()

      assertThat(result).isInstanceOf(OffenderDto.OffenderLimitedDto::class.java)
      assertThat(result.crn).isEqualTo("CRN123")
    }

    @Test
    fun `Full dto includes order and requirement managers`() {
      val result = NDCaseSummary.valid().copy(
        personManager = NDPersonManager(NDSupervisorName("Pat", "Smith", "Q"), NDGrade("PO", "Probation Officer")),
        requirementManagers = listOf(NDRequirementManager(5L, NDSupervisorName("Req", "Man", null), null)),
      ).toDto() as OffenderDto.OffenderFullDto

      assertThat(result.orderManager).isEqualTo(ManagerDto("Pat", "Q", "Smith", "Probation Officer"))
      assertThat(result.requirementManagers).containsExactly(RequirementManagerDto(5L, ManagerDto("Req", null, "Man", null)))
    }

    @Test
    fun `Full dto has no managers when Delius returns none`() {
      val result = NDCaseSummary.valid().toDto() as OffenderDto.OffenderFullDto

      assertThat(result.orderManager).isNull()
      assertThat(result.requirementManagers).isEmpty()
    }

    @Test
    fun `Limited dto includes only the messages for active limitations`() {
      val result = NDCaseSummary.valid().copy(
        currentExclusion = true,
        exclusionMessage = "excluded",
        currentRestriction = false,
        restrictionMessage = "stale restriction",
      ).toDto() as OffenderDto.OffenderLimitedDto

      assertThat(result.exclusionMessage).isEqualTo("excluded")
      assertThat(result.restrictionMessage).isNull()
    }
  }

  @Nested
  inner class CaseSummaryToOffenderNameDto {
    @Test
    fun `If no limitations return OffenderNameDto`() {
      val result = NDCaseSummary(
        crn = "CRN123",
        name = NDName(
          forename = "thefore",
          surname = "thesur",
          middleNames = listOf("themid"),
        ),
        dateOfBirth = LocalDate.of(1983, 12, 11),
        currentExclusion = false,
        currentRestriction = false,
      ).toOffenderNameDto()

      assertThat(result.forename).isEqualTo("thefore")
      assertThat(result.surname).isEqualTo("thesur")
    }
  }

  @Test
  fun `If exclusion return OffenderNameDto`() {
    val result = NDCaseSummary(
      crn = "CRN123",
      name = NDName(
        forename = "thefore",
        surname = "thesur",
        middleNames = listOf("themid"),
      ),
      dateOfBirth = LocalDate.of(1983, 12, 11),
      currentExclusion = true,
      currentRestriction = false,
    ).toOffenderNameDto()

    assertThat(result.forename).isEqualTo("thefore")
    assertThat(result.surname).isEqualTo("thesur")
  }

  @Test
  fun `If restriction return OffenderNameDto`() {
    val result = NDCaseSummary(
      crn = "CRN123",
      name = NDName(
        forename = "thefore",
        surname = "thesur",
        middleNames = listOf("themid"),
      ),
      dateOfBirth = LocalDate.of(1983, 12, 11),
      currentExclusion = true,
      currentRestriction = false,
    ).toOffenderNameDto()

    assertThat(result.forename).isEqualTo("thefore")
    assertThat(result.surname).isEqualTo("thesur")
  }
}
