package uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys

import io.gatling.javaapi.core.ChainBuilder
import io.gatling.javaapi.core.CoreDsl
import io.gatling.javaapi.http.HttpDsl
import uk.gov.justice.digital.hmpps.communitypayback.BaseSimulationBackEndApi
import uk.gov.justice.digital.hmpps.communitypayback.config.ScenarioConfig
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.objectMapper
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.shortPause
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.AppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentDto
import uk.gov.justice.digital.hmpps.communitypaybackapi.dto.UpdateAppointmentsDto

/**
 * Case Admin - Bulk Update Group Session Journey
 *
 * Mirrors the UI E2E tests `tests/group-placements/bulk_update_attended.spec.ts` and
 * `bulk_update_not_attended.spec.ts` (both use the same endpoints): open a group session,
 * pick several people, step through supervisor / project / outcome and save them in one request.
 */
class CaseAdminBulkUpdateGroupSessionJourneySimulation : BaseSimulationBackEndApi() {

  private val sc = ScenarioConfig.fromEnv()

  private val scn = CoreDsl.scenario("Case Admin - Bulk Update Group Session Journey")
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
    private const val MAX_PEOPLE_TO_UPDATE = 3

    fun buildScenario(): ChainBuilder = CoreDsl.feed(CoreDsl.csv("data/group-sessions-data.csv").circular())
      .exec(JourneySupport.startJourney())
      .exec(JourneySupport.searchGroupSessions())
      .pause(shortPause)
      .exec(JourneySupport.viewGroupSession())
      .exec { session ->
        val ids = if (session.contains("sessionAppointmentIds")) {
          session.getList<Any>("sessionAppointmentIds").map { it.toString() }
        } else {
          emptyList()
        }
        val selectedIds = ids.shuffled().take(MAX_PEOPLE_TO_UPDATE)
        session
          .set("bulkAppointmentIds", selectedIds)
          .set("bulkAppointmentIdsJson", objectMapper.writeValueAsString(selectedIds.map { it.toLong() }))
          .set("hasBulkAppointments", selectedIds.isNotEmpty())
          .set("bulkUpdates", emptyList<UpdateAppointmentDto>())
      }
      .exitHereIf { session -> !session.getBoolean("hasBulkAppointments") }
      .pause(shortPause)
      // Select people page
      .exec(JourneySupport.getProject())
      .exec(JourneySupport.putForm(FORM_TYPE, """{"appointmentIds":#{bulkAppointmentIdsJson}}"""))
      .pause(shortPause)
      // Choose supervisor page
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(JourneySupport.getAdminTeams())
      .exec(JourneySupport.getTeamSupervisors())
      .exec(JourneySupport.putForm(FORM_TYPE, """{"appointmentIds":#{bulkAppointmentIdsJson},"supervisor":"#{supervisorCode}"}"""))
      .pause(shortPause)
      // Choose project page
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(JourneySupport.chooseProject("GROUP"))
      .pause(shortPause)
      // Attendance outcome, log hours and compliance pages
      .exec(JourneySupport.getForm(FORM_TYPE))
      .exec(JourneySupport.getAdminContactOutcomes())
      .pause(shortPause)
      // Confirm page: reads each appointment to build the updates
      .exec(JourneySupport.getForm(FORM_TYPE))
      .foreach("#{bulkAppointmentIds}", "bulkAppointmentId").on(
        CoreDsl.exec(
          HttpDsl.http("GET Appointment Details")
            .get("/admin/projects/#{projectCode}/appointments/#{bulkAppointmentId}")
            .check(HttpDsl.status().`is`(200))
            .check(CoreDsl.bodyString().saveAs("bulkAppointmentJson")),
        ).exec { session ->
          val appointment = objectMapper.readValue(session.getString("bulkAppointmentJson"), AppointmentDto::class.java)
          val updates = session.getList<UpdateAppointmentDto>("bulkUpdates") +
            JourneySupport.toUpdateAppointmentDto(appointment, session.getString("supervisorCode"))
          session.set("bulkUpdates", updates)
        },
      )
      .exitHereIfFailed()
      .exec { session ->
        val request = UpdateAppointmentsDto(updates = session.getList<UpdateAppointmentDto>("bulkUpdates"))
        session.set("bulkUpdateJson", objectMapper.writeValueAsString(request))
      }
      .exec(
        HttpDsl.http("PUT Bulk Update Appointments")
          .put("/admin/projects/#{projectCode}/appointments/bulk")
          .asJson()
          .body(CoreDsl.StringBody("#{bulkUpdateJson}"))
          .check(HttpDsl.status().`in`(200, 409)),
      )
      .pause(shortPause)
      // Redirected back to the session page
      .exec(JourneySupport.viewGroupSession())
  }
}
