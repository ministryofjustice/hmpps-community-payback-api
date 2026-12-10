package uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys

import io.gatling.javaapi.core.ChainBuilder
import io.gatling.javaapi.core.CoreDsl
import io.gatling.javaapi.http.HttpDsl
import uk.gov.justice.digital.hmpps.communitypayback.BaseSimulationBackEndApi
import uk.gov.justice.digital.hmpps.communitypayback.config.ScenarioConfig
import uk.gov.justice.digital.hmpps.communitypayback.simulations.journeys.JourneySupport.shortPause
import java.util.UUID

/**
 * Case Admin - Appointment Files Journey
 *
 * Mirrors the UI E2E test `tests/appointment-files/manage_appointment_files.spec.ts`:
 * on an appointment, upload an evidence file, download it, then delete it.
 * The journey deletes the file it uploads, so it leaves no documents behind.
 */
class CaseAdminAppointmentFilesJourneySimulation : BaseSimulationBackEndApi() {

  // ~15 NDelius calls per journey, so 0.25 users a second is about 4 NDelius requests a second
  private val sc = ScenarioConfig.fromEnv(ScenarioConfig.forRate(0.25))

  private val scn = CoreDsl.scenario("Case Admin - Appointment Files Journey")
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
    fun buildScenario(slice: Int = 0, slices: Int = 1): ChainBuilder = CoreDsl.feed(JourneySupport.sessionFeeder("data/group-sessions-data.csv", slice, slices))
      .exec(JourneySupport.startJourney())
      .exec { session ->
        session
          .set("evidenceFileName", "loadtest-evidence-${UUID.randomUUID()}.txt")
          .set("evidenceFileContents", "Load test evidence for appointment ${session.getString("appointmentId")}")
      }
      // Appointment details page
      .exec(JourneySupport.viewAppointmentAsAdmin())
      .pause(shortPause)
      // Upload file page
      .exec(
        HttpDsl.http("GET Appointment Details")
          .get("/admin/projects/#{projectCode}/appointments/#{appointmentId}")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(shortPause)
      .exec(
        HttpDsl.http("POST Upload Appointment Document")
          .post("/admin/appointments/#{appointmentId}/documents")
          .asMultipartForm()
          .bodyPart(
            HttpDsl.StringBodyPart("file", "#{evidenceFileContents}")
              .fileName("#{evidenceFileName}")
              .contentType("text/plain"),
          )
          .check(HttpDsl.status().`is`(200))
          .check(CoreDsl.jsonPath("$.documentId").saveAs("documentId")),
      )
      .exitHereIfFailed()
      // Back on the appointment details page
      .exec(JourneySupport.viewAppointmentAsAdmin())
      .pause(shortPause)
      // Download the file
      .exec(
        HttpDsl.http("GET Appointment Details")
          .get("/admin/projects/#{projectCode}/appointments/#{appointmentId}")
          .check(HttpDsl.status().`is`(200)),
      )
      .exec(
        HttpDsl.http("GET Download Appointment Document")
          .get("/admin/appointments/#{appointmentId}/documents/#{documentId}")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(shortPause)
      // Delete file page
      .exec(
        HttpDsl.http("GET Appointment Details")
          .get("/admin/projects/#{projectCode}/appointments/#{appointmentId}")
          .check(HttpDsl.status().`is`(200)),
      )
      .exec(JourneySupport.getAppointmentDocuments())
      .pause(shortPause)
      .exec(
        HttpDsl.http("DELETE Appointment Document")
          .delete("/admin/appointments/#{appointmentId}/documents/#{documentId}")
          .check(HttpDsl.status().`is`(200)),
      )
      .pause(shortPause)
      // Back on the appointment details page
      .exec(JourneySupport.viewAppointmentAsAdmin())
  }
}
