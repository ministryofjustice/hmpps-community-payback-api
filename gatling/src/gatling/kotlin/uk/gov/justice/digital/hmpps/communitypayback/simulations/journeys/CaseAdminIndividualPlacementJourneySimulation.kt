package uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys

import io.gatling.javaapi.core.ChainBuilder
import io.gatling.javaapi.core.CoreDsl
import io.gatling.javaapi.http.HttpDsl
import uk.gov.justice.digital.hmpps.communitypayback.BaseSimulationBackEndApi
import uk.gov.justice.digital.hmpps.communitypayback.config.ScenarioConfig
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.longPause
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.shortPause

/**
 * Case Admin - Individual Placement Journey
 *
 * Mirrors the UI E2E test `tests/individual-placements/update_individual_placement_appointment.spec.ts`:
 * find individual placements for a team, open a project, open an appointment and record its outcome.
 */
class CaseAdminIndividualPlacementJourneySimulation : BaseSimulationBackEndApi() {

  // ~6 NDelius calls per journey, so 0.67 users a second is about 4 NDelius requests a second
  private val sc = ScenarioConfig.fromEnv(ScenarioConfig.forRate(0.67))

  private val scn = CoreDsl.scenario("Case Admin - Individual Placement Journey")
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
    private const val FORM_TYPE = "APPOINTMENT_UPDATE_ADMIN"

    fun buildScenario(): ChainBuilder = CoreDsl.feed(CoreDsl.csv("data/individual-placements-data.csv").circular())
      .exec(JourneySupport.startJourney())
      // Find individual placements page
      .exec(JourneySupport.getAdminProviders())
      .exec(JourneySupport.getAdminTeams())
      .pause(shortPause)
      .exec(
        HttpDsl.http("GET Individual Projects")
          .get("/admin/providers/#{providerCode}/teams/#{teamCode}/projects?projectTypeGroup=INDIVIDUAL&overdueDays=45&page=0&size=10")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(shortPause)
      // Project page
      .exec(JourneySupport.getProject())
      .exec(
        HttpDsl.http("GET Appointments without an Outcome")
          .get("/admin/appointments?projectCodes=#{projectCode}&fromDate=#{overdueFromDate}&toDate=#{today}&outcomeCodes=NO_OUTCOME&page=0&size=10")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(shortPause)
      .exec(JourneySupport.viewAppointmentAsAdmin())
      .pause(longPause)
      .exec { session ->
        session.set("updateAppointmentJson", JourneySupport.updateAppointmentJson(session.getString("appointmentJson")!!))
      }
      .exec(JourneySupport.getAdminContactOutcomes())
      .exec(JourneySupport.putForm(FORM_TYPE, "#{updateAppointmentJson}"))
      .pause(shortPause)
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(JourneySupport.putForm(FORM_TYPE, "#{updateAppointmentJson}"))
      .pause(shortPause)
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(
        HttpDsl.http("PUT Appointment")
          .put("/admin/projects/#{projectCode}/appointments/#{appointmentId}")
          .asJson()
          .body(CoreDsl.StringBody("#{updateAppointmentJson}"))
          .check(HttpDsl.status().`in`(200, 409)),
      )
      .pause(shortPause)
      // Redirected back to the project page
      .exec(JourneySupport.getProject())
  }
}
