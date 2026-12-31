package uk.gov.justice.digital.hmpps.communitypaybackapi.unit.service.mappers

import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCaseDetailsSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCaseSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCodeDescription
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDMainOffence
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpwDetails
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CourtDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.MainOffenceDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client.valid
import uk.gov.justice.digital.hmpps.communitypaybackapi.service.mappers.toDto
import java.time.LocalDate

class CaseDetailsSummaryMapperTest {

  @Nested
  inner class NDCaseDetailToUnpaidWorkDetailsDto {

    @Test
    fun success() {
      val result = NDUpwDetails(
        eventNumber = 1,
        sentenceDate = LocalDate.of(2022, 2, 12),
        requiredMinutes = 1000,
        completedMinutes = 400,
        adjustments = 100,
        completedEteMinutes = 200,
        eventOutcome = "Event1",
        eventOutcomeCode = "OUTC",
        upwStatus = "UPW1",
        referralDate = LocalDate.of(2022, 2, 12),
        convictionDate = LocalDate.of(2022, 2, 12),
        mainOffence = NDMainOffence(
          date = LocalDate.of(2022, 2, 12),
          description = "Offence1",
          code = "12345",
          count = 1,
        ),
        court = NDCodeDescription(
          code = "12345",
          description = "Court1",
        ),
        unpaidWorkRequirements = emptyList(),
      ).toDto()

      assertThat(result.eventNumber).isEqualTo(1)
      assertThat(result.sentenceDate).isEqualTo(LocalDate.of(2022, 2, 12))
      assertThat(result.requiredMinutes).isEqualTo(1000)
      assertThat(result.adjustments).isEqualTo(100)
      assertThat(result.completedMinutes).isEqualTo(400)
      assertThat(result.allowedEteMinutes).isEqualTo(300)
      assertThat(result.completedEteMinutes).isEqualTo(200)
      assertThat(result.remainingEteMinutes).isEqualTo(100)
      assertThat(result.eventOutcome).isEqualTo("Event1")
      assertThat(result.upwStatus).isEqualTo("UPW1")
      assertThat(result.referralDate).isEqualTo(LocalDate.of(2022, 2, 12))
      assertThat(result.convictionDate).isEqualTo(LocalDate.of(2022, 2, 12))
      assertThat(result.mainOffence).isEqualTo(
        MainOffenceDto(
          date = LocalDate.of(2022, 2, 12),
          description = "Offence1",
          code = "12345",
          count = 1,
        ),
      )
      assertThat(result.court).isEqualTo(
        CourtDto(
          code = "12345",
          description = "Court1",
        ),
      )
    }

    @Test
    fun `maps correctly when court information is not provided`() {
      val result = NDUpwDetails.valid().copy(court = null).toDto()

      assertThat(result.court).isNull()
    }

    @Test
    fun `maps correctly when conviction date is not provided`() {
      val result = NDUpwDetails.valid().copy(convictionDate = null).toDto()

      assertThat(result.convictionDate).isNull()
    }
  }

  @Nested
  inner class NDCaseDetailsSummaryNotes {
    private val upwDetails = listOf(NDUpwDetails.valid().copy(notes = "sensitive notes"))

    @Test
    fun `includes notes for a visible case`() {
      val result = NDCaseDetailsSummary(NDCaseSummary.valid(), upwDetails).toDto()

      assertThat(result.unpaidWorkDetails.single().notes).isEqualTo("sensitive notes")
    }

    @ParameterizedTest
    @CsvSource("true,false", "false,true")
    fun `hides notes for a limited case`(exclusion: Boolean, restriction: Boolean) {
      val case = NDCaseSummary.valid().copy(currentExclusion = exclusion, currentRestriction = restriction)

      val result = NDCaseDetailsSummary(case, upwDetails).toDto()

      assertThat(result.unpaidWorkDetails.single().notes).isNull()
    }
  }
}
