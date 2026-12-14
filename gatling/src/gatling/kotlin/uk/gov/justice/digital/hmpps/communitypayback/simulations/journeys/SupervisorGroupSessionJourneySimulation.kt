package uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys

import io.gatling.javaapi.core.ChainBuilder
import io.gatling.javaapi.core.CoreDsl
import io.gatling.javaapi.http.HttpDsl
import uk.gov.justice.digital.hmpps.communitypayback.BaseSimulationBackEndApi
import uk.gov.justice.digital.hmpps.communitypayback.config.ScenarioConfig
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.longPause
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.shortPause

/**
 * Supervisor - Group Session Journey
 *
 * Mirrors the supervisor UI E2E tests `record_appointment_as_arrived_and_able_to_work.spec.ts`
 * and `record_an_absence.spec.ts` (both use the same endpoints): search sessions for a team and
 * date, open a session, open an appointment, step through the outcome form and save it.
 */
class SupervisorGroupSessionJourneySimulation : BaseSimulationBackEndApi(isSupervisor = true) {

  // ~13 NDelius calls per journey, so 0.33 users a second is about 4 NDelius requests a second
  private val sc = ScenarioConfig.fromEnv(ScenarioConfig.forRate(0.33))

  private val scn = CoreDsl.scenario("Supervisor - Group Session Journey")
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
    private val sc = ScenarioConfig.fromEnv()
    private const val FORM_TYPE = "APPOINTMENT_UPDATE_SUPERVISOR"

    private fun getSession(): ChainBuilder = CoreDsl.exec(
      HttpDsl.http("GET Project Session for Supervisor")
        .get("/supervisor/projects/#{projectCode}/sessions/#{sessionDate}")
        .check(HttpDsl.status().`is`(200)),
    )

    private fun getAppointment(): ChainBuilder = CoreDsl.exec(
      HttpDsl.http("GET Appointment Details for Supervisor")
        .get("/supervisor/projects/#{projectCode}/appointments/#{appointmentId}")
        .check(HttpDsl.status().`is`(200)),
    )

    fun buildScenario(slice: Int = 0, slices: Int = 1): ChainBuilder = CoreDsl.feed(JourneySupport.sessionFeeder("data/supervisor-group-sessions-data.csv", slice, slices))
      .exec(JourneySupport.startJourney())
      // Home page: region and team dropdowns
      .exec(
        HttpDsl.http("GET Providers for Supervisor")
          .get("/common/providers?username=${sc.supervisorUsername}")
          .check(HttpDsl.status().`is`(200)),
      )
      .exec(
        HttpDsl.http("GET Teams for Supervisor")
          .get("/common/providers/#{providerCode}/teams")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(shortPause)
      // Search for sessions (re-renders the dropdowns too)
      .exec(
        HttpDsl.http("GET Providers for Supervisor")
          .get("/common/providers?username=${sc.supervisorUsername}")
          .check(HttpDsl.status().`is`(200)),
      )
      .exec(
        HttpDsl.http("GET Teams for Supervisor")
          .get("/common/providers/#{providerCode}/teams")
          .check(HttpDsl.status().`is`(200)),
      )
      .exec(
        HttpDsl.http("GET Team Sessions for Supervisor")
          .get("/common/teams/#{teamCode}/sessions?startDate=#{sessionDate}&endDate=#{sessionDate}&page=0")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(shortPause)
      // Session page
      .exec(getSession())
      .pause(longPause)
      // Appointment page
      .exec(
        HttpDsl.http("GET Appointment Details for Supervisor")
          .get("/supervisor/projects/#{projectCode}/appointments/#{appointmentId}")
          .check(HttpDsl.status().`is`(200))
          .check(CoreDsl.bodyString().saveAs("appointmentJson"))
          .check(CoreDsl.jsonPath("$.offender.crn").saveAs("crn")),
      )
      .exitHereIfFailed()
      .exec(JourneySupport.getOffenderSummary())
      .exec(
        HttpDsl.http("GET Contact Outcomes")
          .get("/common/references/contact-outcomes")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(longPause)
      .exec { session ->
        session.set("updateAppointmentJson", JourneySupport.updateAppointmentJson(session.getString("appointmentJson")!!))
      }
      // Attendance outcome page
      .exec(getAppointment())
      .exec(
        HttpDsl.http("GET Contact Outcomes")
          .get("/common/references/contact-outcomes")
          .check(HttpDsl.status().`is`(200)),
      )
      .exec(JourneySupport.putForm(FORM_TYPE, "#{updateAppointmentJson}"))
      .pause(shortPause)
      // Start time, end time, compliance and notes pages each read and save the form
      .repeat(4).on(
        getAppointment()
          .exec(JourneySupport.getForm(FORM_TYPE))
          .exec(JourneySupport.putForm(FORM_TYPE, "#{updateAppointmentJson}"))
          .pause(shortPause),
      )
      // Review page
      .exec(getAppointment())
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(
        HttpDsl.http("GET Contact Outcomes")
          .get("/common/references/contact-outcomes")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(shortPause)
      .exec(
        HttpDsl.http("GET Supervisor")
          .get("/supervisor/supervisors?username=${sc.supervisorUsername}")
          .check(HttpDsl.status().`is`(200)),
      )
      .exec(
        HttpDsl.http("PUT Appointment for Supervisor")
          .put("/supervisor/projects/#{projectCode}/appointments/#{appointmentId}")
          .asJson()
          .body(CoreDsl.StringBody("#{updateAppointmentJson}"))
          .check(HttpDsl.status().`in`(200, 409)),
      )
      .pause(shortPause)
      // Confirmation page, then back to the session
      .exec(getAppointment())
      .exec(getSession())
  }
}
