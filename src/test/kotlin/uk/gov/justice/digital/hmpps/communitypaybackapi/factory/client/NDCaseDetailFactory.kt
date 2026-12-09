package uk.gov.justice.digital.hmpps.communitypaybackapi.factory.client

import org.springframework.context.ApplicationContext
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCaseDetailsSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCaseSummary
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDCodeDescription
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDMainOffence
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDRequirementSubType
import uk.gov.justice.digital.hmpps.communitypaybackapi.client.NDUpwDetails
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.IncentivesSchemeEligibilityScope
import uk.gov.justice.digital.hmpps.communitypaybackapi.entity.IncentivesSchemeEligibilityScopeEntityRepository
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.random
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.randomLocalDate
import uk.gov.justice.digital.hmpps.communitypaybackapi.factory.randomPastLocalDate
import kotlin.random.Random

fun NDCaseDetailsSummary.Companion.valid() = NDCaseDetailsSummary(
  case = NDCaseSummary.Companion.valid(),
  unpaidWorkDetails = listOf(NDUpwDetails.valid()),
)

fun NDUpwDetails.Companion.valid(): NDUpwDetails = valid(List(Random.nextInt(1, 4)) { NDRequirementSubType.valid() })

private fun valid(unpaidWorkRequirements: List<NDRequirementSubType>) = NDUpwDetails(
  eventNumber = Random.nextInt(1, 6),
  sentenceDate = randomPastLocalDate(),
  requiredMinutes = unpaidWorkRequirements.sumOf { it.requiredMinutes!! },
  completedMinutes = Random.nextLong(150, 250),
  adjustments = Random.nextLong(25, 51),
  completedEteMinutes = Random.nextLong(10, 41),
  court = NDCodeDescription.Companion.valid(),
  mainOffence = NDMainOffence.Companion.valid(),
  eventOutcome = String.random(10),
  eventOutcomeCode = String.random(4),
  upwStatus = String.random(10),
  referralDate = randomLocalDate(),
  convictionDate = randomLocalDate(),
  unpaidWorkRequirements = unpaidWorkRequirements,
)

fun NDUpwDetails.Companion.valid(ctx: ApplicationContext): NDUpwDetails {
  val repository = ctx.getBean(IncentivesSchemeEligibilityScopeEntityRepository::class.java)
  val scopes = repository.findAll()
  val eventOutcomeCode = scopes.first { it.scope == IncentivesSchemeEligibilityScope.OUTCOME && it.isEligible }.code

  return valid(listOf(NDRequirementSubType.valid(ctx))).copy(
    eventOutcomeCode = eventOutcomeCode,
  )
}

fun NDMainOffence.Companion.valid() = NDMainOffence(
  code = String.random(10),
  description = String.random(100),
  date = randomLocalDate(),
  count = Random.nextInt(1, 100),
)

fun NDRequirementSubType.Companion.valid() = NDRequirementSubType(
  subType = NDCodeDescription.valid(),
  requiredMinutes = Random.nextLong(100, 301),
)

fun NDRequirementSubType.Companion.valid(ctx: ApplicationContext): NDRequirementSubType {
  val repository = ctx.getBean(IncentivesSchemeEligibilityScopeEntityRepository::class.java)
  val scopes = repository.findAll()
  val requirementSubtypeCode = scopes.first { it.scope == IncentivesSchemeEligibilityScope.REQUIREMENT_SUBTYPE && it.isEligible }.code

  return NDRequirementSubType.valid().copy(
    subType = NDCodeDescription.valid().copy(code = requirementSubtypeCode),
  )
}
