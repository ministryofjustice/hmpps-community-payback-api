package uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys

import io.gatling.javaapi.core.ChainBuilder
import io.gatling.javaapi.core.CoreDsl
import io.gatling.javaapi.http.HttpDsl
import uk.gov.justice.digital.hmpps.communitypayback.BaseSimulationBackEndApi
import uk.gov.justice.digital.hmpps.communitypayback.config.ScenarioConfig
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.objectMapper
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.shortPause
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import java.time.LocalDate
import java.time.LocalTime
import kotlin.random.Random

/**
 * Case Admin - Create Appointment Journey
 *
 * Covers `POST /admin/appointments`, used by the UI E2E tests
 * `tests/people/create_appointment.spec.ts`, `tests/people/create_other_ete_appointment.spec.ts`,
 * `tests/individual-placements/create_appointment.spec.ts` and `tests/group-placements/create_appointment.spec.ts`.
 * They all post to the same endpoint, so this follows the 'find a person' route only.
 *
 * To avoid piling up credited hours in NDelius on every iteration, appointments are booked on a random
 * future date with no outcome, rather than 'today, attended - complied' as the E2E tests do.
 */
class CaseAdminCreateAppointmentJourneySimulation : BaseSimulationBackEndApi() {

  private val sc = ScenarioConfig.fromEnv()

  private val scn = CoreDsl.scenario("Case Admin - Create Appointment Journey")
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
  }

  companion object {
    private const val FORM_TYPE = "APPOINTMENT_UPDATE_ADMIN"

    fun buildScenario(): ChainBuilder = CoreDsl.feed(CoreDsl.csv("data/individual-placements-data.csv").circular())
      .exec(JourneySupport.startJourney())
      // Dashboard -> find a person -> person page
      .exec(JourneySupport.getAdminProviders())
      .pause(shortPause)
      .exec(JourneySupport.getOffenderSummaryWithEventNumber())
      .exitHereIf("#{deliusEventNumber.isUndefined()}")
      .exec(JourneySupport.viewPersonAppointments())
      .pause(shortPause)
      // Add appointment -> appointment type page
      .exec(JourneySupport.getOffenderSummary())
      .exec(JourneySupport.putForm(FORM_TYPE, """{"crn":"#{crn}","deliusEventNumber":#{deliusEventNumber}}"""))
      .pause(shortPause)
      // Date page
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(JourneySupport.putForm(FORM_TYPE, """{"crn":"#{crn}","deliusEventNumber":#{deliusEventNumber}}"""))
      .pause(shortPause)
      // Region page
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(JourneySupport.getAdminProviders())
      .pause(shortPause)
      // Choose supervisor page
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(JourneySupport.getAdminTeams())
      .exec(JourneySupport.getTeamSupervisors())
      .pause(shortPause)
      // Choose project page
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(JourneySupport.chooseProject("INDIVIDUAL"))
      .exec(JourneySupport.getProject())
      .pause(shortPause)
      // Attendance outcome page
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(JourneySupport.getAdminContactOutcomes())
      .pause(shortPause)
      // Confirm page
      .exec { session ->
        val startTime = LocalTime.of(Random.nextInt(8, 17), Random.nextInt(0, 4) * 15)
        val createAppointment = CreateAppointmentDto(
          crn = session.getString("crn")!!,
          deliusEventNumber = session.getString("deliusEventNumber")!!.toInt(),
          allocationId = null,
          projectCode = session.getString("projectCode")!!,
          date = LocalDate.now().plusDays(Random.nextLong(7, 180)),
          startTime = startTime,
          endTime = startTime.plusMinutes(30),
          pickUpLocationCode = null,
          pickUpTime = null,
          supervisorOfficerCode = session.getString("supervisorCode"),
          alertActive = false,
          sensitive = false,
        )
        session.set("createAppointmentJson", objectMapper.writeValueAsString(createAppointment))
      }
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(JourneySupport.getOffenderSummary())
      .exec(JourneySupport.getProject())
      .exec(
        HttpDsl.http("POST Create Appointment")
          .post("/admin/appointments")
          .asJson()
          .body(CoreDsl.StringBody("#{createAppointmentJson}"))
          .check(HttpDsl.status().`is`(201)),
      )
      .pause(shortPause)
      // Redirected back to the person page
      .exec(JourneySupport.getOffenderSummary())
      .exec(JourneySupport.viewPersonAppointments())
  }
}
