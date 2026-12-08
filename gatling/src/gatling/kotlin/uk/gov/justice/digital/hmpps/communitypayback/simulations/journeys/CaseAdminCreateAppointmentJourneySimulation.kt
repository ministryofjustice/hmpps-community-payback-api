package uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys

import io.gatling.javaapi.core.ChainBuilder
import io.gatling.javaapi.core.CoreDsl
import io.gatling.javaapi.http.HttpDsl
import uk.gov.justice.digital.hmpps.communitypayback.BaseSimulationBackEndApi
import uk.gov.justice.digital.hmpps.communitypayback.config.ScenarioConfig
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.objectMapper
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.shortPause
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentBehaviourDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentWorkQualityDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AttendanceDataDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.CreateAppointmentDto
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.util.UUID
import kotlin.random.Random

/**
 * Case Admin - Create Appointment Journey
 *
 * Covers `POST /admin/appointments`, used by the UI E2E tests
 * `tests/people/create_appointment.spec.ts`, `tests/people/create_other_ete_appointment.spec.ts`,
 * `tests/individual-placements/create_appointment.spec.ts` and `tests/group-placements/create_appointment.spec.ts`.
 * They all post to the same endpoint, so this follows the 'find a person' route only.
 *
 * Uses the same people and projects as the group session journeys: create-appointment-data.csv has one row
 * per person, built by tools/scripts/generate_loadtest_data.sh. Each appointment is booked on the row's session
 * date, which is in the past and on a day the project runs, so it's within the project's dates and available
 * days even after the project has ended. A past appointment needs an outcome, so each one records 1 minute
 * 'attended - complied', at a random time after the person's 09:00 to 09:01 session appointment and before
 * 17:00 (and, if the date is today, before now: the API rejects an attended outcome on a future appointment).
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
    /** After the person's 09:00 to 09:01 session appointment */
    private val EARLIEST_START: LocalTime = LocalTime.of(9, 1)

    /** So the 1 minute appointment ends by 17:00, when the project's day ends */
    private val LATEST_START: LocalTime = LocalTime.of(16, 59)

    private fun randomPastStartTime(date: LocalDate): LocalTime {
      val latest = if (date == LocalDate.now()) minOf(LATEST_START, LocalTime.now().minusMinutes(2)) else LATEST_START
      if (latest <= EARLIEST_START) return EARLIEST_START
      val minutes = Duration.between(EARLIEST_START, latest).toMinutes()
      return EARLIEST_START.plusMinutes(Random.nextLong(0, minutes + 1)).withSecond(0).withNano(0)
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
        val date = LocalDate.parse(session.getString("sessionDate")!!)
        val startTime = randomPastStartTime(date)
        val createAppointment = CreateAppointmentDto(
          crn = session.getString("crn")!!,
          deliusEventNumber = session.getString("deliusEventNumber")!!.toInt(),
          allocationId = null,
          projectCode = session.getString("projectCode")!!,
          date = date,
          startTime = startTime,
          endTime = startTime.plusMinutes(1),
          pickUpLocationCode = null,
          pickUpTime = null,
          contactOutcomeCode = "ATTC",
          attendanceData = AttendanceDataDto(
            hiVisWorn = true,
            workedIntensively = true,
            workQuality = AppointmentWorkQualityDto.entries.toTypedArray().random(),
            behaviour = AppointmentBehaviourDto.entries.toTypedArray().random(),
          ),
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
