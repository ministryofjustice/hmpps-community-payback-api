package uk.gov.justice.digital.hmpps.communitypaybackapi.entity

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.stereotype.Repository
import java.util.UUID

@Repository
interface ContactOutcomeEntityRepository : JpaRepository<ContactOutcomeEntity, UUID> {
  fun findByCode(code: String): ContactOutcomeEntity?
  fun findByGroupsContainsOrderByRankAscNameAsc(group: ContactOutcomeGroup): List<ContactOutcomeEntity>
  fun findAllByOrderByRankAscNameAsc(): List<ContactOutcomeEntity>
}
