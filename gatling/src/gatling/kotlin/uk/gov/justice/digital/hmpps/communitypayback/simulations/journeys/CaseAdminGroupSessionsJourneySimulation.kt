package uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys

import io.gatling.javaapi.core.ChainBuilder
import io.gatling.javaapi.core.CoreDsl
import io.gatling.javaapi.http.HttpDsl
import uk.gov.justice.digital.hmpps.communitypayback.BaseSimulationBackEndApi
import uk.gov.justice.digital.hmpps.communitypayback.config.ScenarioConfig
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.longPause
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.shortPause

/**
 * Case Admin - Group Sessions Journey
 *
 * Mirrors the UI E2E tests in `tests/group-placements/update_appointment*.spec.ts`:
 * search for a group session, open it, open an appointment and record its outcome.
 */
class CaseAdminGroupSessionsJourneySimulation : BaseSimulationBackEndApi() {

  // ~7 NDelius calls per journey, so 0.5 users a second is about 4 NDelius requests a second
  private val sc = ScenarioConfig.fromEnv(ScenarioConfig.forRate(0.5))

  private val scn = CoreDsl.scenario("Case Admin - Group Sessions Journey")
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

    fun buildScenario(slice: Int = 0, slices: Int = 1): ChainBuilder = CoreDsl.feed(JourneySupport.sessionFeeder("data/group-sessions-data.csv", slice, slices))
      .exec(JourneySupport.startJourney())
      .exec(JourneySupport.searchGroupSessions())
      .pause(shortPause)
      .exec(JourneySupport.viewGroupSession())
      .pause(shortPause)
      .exec(JourneySupport.viewAppointmentAsAdmin())
      .pause(longPause)
      .exec { session ->
        session.set("updateAppointmentJson", JourneySupport.updateAppointmentJson(session.getString("appointmentJson")!!))
      }
      // Attendance outcome page
      .exec(JourneySupport.getAdminContactOutcomes())
      .exec(JourneySupport.putForm(FORM_TYPE, "#{updateAppointmentJson}"))
      .pause(shortPause)
      // Log hours / compliance / confirm pages each re-read the form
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
      // Redirected back to the session page
      .exec(JourneySupport.viewGroupSession())
  }
}
