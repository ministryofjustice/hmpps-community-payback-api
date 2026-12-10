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
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Case Admin - Create Appointment Journey
 *
 * Covers `POST /admin/appointments`, used by the UI E2E tests
 * `tests/people/create_appointment.spec.ts`, `tests/people/create_other_ete_appointment.spec.ts`,
 * `tests/individual-placements/create_appointment.spec.ts` and `tests/group-placements/create_appointment.spec.ts`.
 * They all post to the same endpoint, so this follows the 'find a person' route only.
 *
 * Uses the same people and projects as the group session journeys: create-appointment-data.csv has one row
 * per person, built by tools/scripts/generate_loadtest_data.sh. Each appointment is an hour long on the
 * row's session date moved forward by whole weeks until it's in the future (so it's still a day the project
 * runs). The feeder loops, so a person's later appointments take later hourly slots (then later weeks) to
 * avoid overlapping their earlier ones. The API only allows acceptable absence outcomes on a future appointment, so each one records that.
 */
class CaseAdminCreateAppointmentJourneySimulation : BaseSimulationBackEndApi() {

  // ~8 NDelius calls per journey, so 0.5 users a second is about 4 NDelius requests a second
  private val sc = ScenarioConfig.fromEnv(ScenarioConfig.forRate(0.5))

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
      .maxDuration(sc.maxDuration())
  }

  companion object {
    private val FIRST_START_TIME: LocalTime = LocalTime.of(9, 0)
    private const val APPOINTMENT_HOURS = 1L
    private const val SLOTS_PER_DAY = 8

    /** How many appointments each person on a project has had booked, so the feeder looping never books overlapping ones */
    private val bookings = ConcurrentHashMap<String, AtomicInteger>()

    /** Acceptable absence - medical */
    private const val ACCEPTABLE_ABSENCE_OUTCOME_CODE = "AAME"

    /** The row's session date moved forward by whole weeks, so it's still a day the project runs, until it's in the future */
    private fun futureDate(sessionDate: LocalDate): LocalDate {
      var date = sessionDate
      while (!date.isAfter(LocalDate.now())) date = date.plusWeeks(1)
      return date
    }

    private const val FORM_TYPE = "APPOINTMENT_UPDATE_ADMIN"

    fun buildScenario(): ChainBuilder = CoreDsl.feed(CoreDsl.csv("data/create-appointment-data.csv").circular())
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
        val booking = bookings.computeIfAbsent("${session.getString("crn")}|${session.getString("projectCode")}") { AtomicInteger() }
          .getAndIncrement()
        val date = futureDate(LocalDate.parse(session.getString("sessionDate")!!)).plusWeeks((booking / SLOTS_PER_DAY).toLong())
        val startTime = FIRST_START_TIME.plusHours((booking % SLOTS_PER_DAY) * APPOINTMENT_HOURS)
        val createAppointment = CreateAppointmentDto(
          crn = session.getString("crn")!!,
          deliusEventNumber = session.getString("deliusEventNumber")!!.toInt(),
          allocationId = null,
          projectCode = session.getString("projectCode")!!,
          date = date,
          startTime = startTime,
          endTime = startTime.plusHours(APPOINTMENT_HOURS),
          pickUpLocationCode = null,
          pickUpTime = null,
          contactOutcomeCode = ACCEPTABLE_ABSENCE_OUTCOME_CODE,
          attendanceData = null,
          supervisorOfficerCode = session.getString("supervisorCode"),
          notes = "Load test appointment ${OffsetDateTime.now()} ${UUID.randomUUID()}",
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
