package uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys

import io.gatling.javaapi.core.ChainBuilder
import io.gatling.javaapi.core.CoreDsl
import io.gatling.javaapi.http.HttpDsl
import uk.gov.justice.digital.hmpps.communitypayback.BaseSimulationBackEndApi
import uk.gov.justice.digital.hmpps.communitypayback.config.ScenarioConfig
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.objectMapper
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.shortPause
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAdjustmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAdjustmentTypeDto
import java.time.LocalDate
import java.util.UUID

/**
 * Case Admin - Adjust Hours Journey
 *
 * Mirrors the UI E2E test `tests/people/add_adjustment.spec.ts`: find a person, open the
 * adjustments tab and add a manual adjustment to their required hours.
 *
 * Each iteration reduces the person's required hours by 1 minute in NDelius.
 */
class CaseAdminAdjustHoursJourneySimulation : BaseSimulationBackEndApi() {

  // ~9 NDelius calls per journey, so 0.4 users a second is about 4 NDelius requests a second
  private val sc = ScenarioConfig.fromEnv(ScenarioConfig.forRate(0.4))

  private val scn = CoreDsl.scenario("Case Admin - Adjust Hours Journey")
    .exec(buildScenario())

  init {
    setUp(
      scn.injectOpen(
        CoreDsl.nothingFor(sc.nothingFor),
        CoreDsl.atOnceUsers(sc.atOnceUsers),
        CoreDsl.rampUsers(sc.rampUsers).during(sc.rampUsersDuring),
        CoreDsl.constantUsersPerSec(sc.constantUsersPerSec).during(sc.constantUsersPerSecDuring),
      ),
    ).protocols(httpProtocol)
      .maxDuration(sc.maxDuration())
  }

  companion object {
    private const val FORM_TYPE = "ADJUSTMENT_UPDATE_FORM_TYPE"

    /** NDelius code of the 'Transfer from Another Provider' adjustment reason, as used by the E2E test */
    private const val ADJUSTMENT_REASON_CODE = "TTX"

    private fun getAdjustments(): ChainBuilder = CoreDsl.exec(
      HttpDsl.http("GET Person Adjustments")
        .get("/admin/offenders/#{crn}/unpaid-work-details/1/adjustments?page=0&size=10&sort=date,desc")
        .check(HttpDsl.status().`is`(200)),
    )

    fun buildScenario(): ChainBuilder = CoreDsl.feed(CoreDsl.csv("data/group-sessions-data.csv").circular())
      .exec(JourneySupport.startJourney())
      // Dashboard -> find a person -> person page
      .exec(JourneySupport.getAdminProviders())
      .pause(shortPause)
      .exec(JourneySupport.getOffenderSummaryWithEventNumber())
      .exitHereIf("#{deliusEventNumber.isUndefined()}")
      .exec(JourneySupport.viewPersonAppointments())
      .pause(shortPause)
      // Adjustments tab
      .exec(JourneySupport.getOffenderSummary())
      .exec(getAdjustments())
      .pause(shortPause)
      // Adjust hours page
      .exec(JourneySupport.getOffenderSummary())
      .exec(
        HttpDsl.http("GET Adjustment Reasons")
          .get("/common/references/adjustment-reasons")
          .check(HttpDsl.status().`is`(200))
          .check(
            CoreDsl.jsonPath("$.adjustmentReasons[?(@.deliusCode == '$ADJUSTMENT_REASON_CODE')].id")
              .saveAs("adjustmentReasonId"),
          ),
      )
      .exitHereIfFailed()
      .exec { session ->
        val createAdjustment = CreateAdjustmentDto(
          taskId = null,
          type = CreateAdjustmentTypeDto.Negative,
          minutes = 1,
          adjustmentReasonId = UUID.fromString(session.getString("adjustmentReasonId")!!),
          adjustmentDate = LocalDate.now(),
          appointmentId = null,
        )
        session.set("createAdjustment", objectMapper.writeValueAsString(createAdjustment))
      }
      .exec(JourneySupport.putForm(FORM_TYPE, "#{createAdjustment}"))
      .pause(shortPause)
      // Confirm page
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(JourneySupport.getOffenderSummary())
      .exec(
        HttpDsl.http("GET Adjustment Reasons")
          .get("/common/references/adjustment-reasons")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(shortPause)
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(
        HttpDsl.http("POST Adjustment")
          .post("/admin/offenders/#{crn}/unpaid-work-details/#{deliusEventNumber}/adjustments")
          .asJson()
          .body(CoreDsl.StringBody("#{createAdjustment}"))
          .check(HttpDsl.status().`in`(201, 409)),
      )
      .pause(shortPause)
      // Redirected back to the adjustments tab
      .exec(JourneySupport.getOffenderSummary())
      .exec(getAdjustments())
  }
}
