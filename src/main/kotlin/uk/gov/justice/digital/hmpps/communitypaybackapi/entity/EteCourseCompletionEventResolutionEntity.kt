package uk.gov.justice.digital.hmpps.communitypaybackapi.entity

import jakarta.persistence.CollectionTable
import jakarta.persistence.Column
import jakarta.persistence.ElementCollection
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.FetchType
import jakarta.persistence.Id
import jakarta.persistence.JoinColumn
import jakarta.persistence.ManyToOne
import jakarta.persistence.OneToOne
import jakarta.persistence.Table
import org.apache.commons.lang3.builder.CompareToBuilder.reflectionCompare
import org.hibernate.annotations.Immutable
import org.hibernate.proxy.HibernateProxy
import java.time.OffsetDateTime
import java.util.UUID

@Entity
@Table(name = "ete_course_completion_event_resolutions")
@Immutable
data class EteCourseCompletionEventResolutionEntity(
  @Id
  val id: UUID,

  @OneToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "ete_course_completion_event_id", referencedColumnName = "id")
  val eteCourseCompletionEvent: EteCourseCompletionEventEntity,

  @Enumerated(EnumType.STRING)
  val resolution: EteCourseCompletionResolution,

  val createdAt: OffsetDateTime = OffsetDateTime.now(),
  val createdByUsername: String,

  val crn: String?,
  val notes: String? = null,
  /**
   * The following fields are set when resolution is [EteCourseCompletionResolution.CREDIT_TIME]
   */
  val deliusEventNumber: Int? = null,
  /**
   * The appointment chosen by the user to update, or the first appointment created.
   * See [deliusAppointmentIds] for every appointment used by this resolution.
   */
  val deliusAppointmentId: Long? = null,
  /**
   * Every Delius appointment created or updated for this resolution, starting with [deliusAppointmentId].
   * Long course completions are split across more than one appointment.
   */
  @ElementCollection(fetch = FetchType.LAZY)
  @CollectionTable(
    name = "ete_course_completion_event_resolution_appointments",
    joinColumns = [JoinColumn(name = "ete_course_completion_event_resolution_id")],
  )
  @Column(name = "delius_appointment_id")
  val deliusAppointmentIds: List<Long> = emptyList(),
  /**
   * Refers to [deliusAppointmentId] only. Any further entries in [deliusAppointmentIds] were always created.
   *
   * true = appointment created
   * false = appointment updated
   * null = appointment not created or updated
   */
  val deliusAppointmentCreated: Boolean? = null,
  val projectCode: String? = null,
  val minutesCredited: Long? = null,
  @ManyToOne(fetch = FetchType.LAZY)
  @JoinColumn(name = "contact_outcome_id", referencedColumnName = "id")
  val contactOutcome: ContactOutcomeEntity? = null,
) {
  /**
   * Used when determining if a resolution has already been applied
   *
   * This function should be updated if a new JPA relationship is added to this entity,
   * adding an explicit comparison and excluding it from the call to [reflectionCompare].
   * For an example see contactOutcome
   */
  fun isLogicallyIdentical(other: EteCourseCompletionEventResolutionEntity): Boolean {
    if (this.eteCourseCompletionEvent.id != other.eteCourseCompletionEvent.id) return false
    if (this.contactOutcome?.id != other.contactOutcome?.id) return false

    val excludeFields = buildList {
      add("id")
      add("createdAt")
      add("createdByUsername")
      if (other.deliusAppointmentCreated == true) {
        add("deliusAppointmentId")
      }
      // only known once appointments have been created. When updating, the
      // user-selected appointment is still compared via deliusAppointmentId
      add("deliusAppointmentIds")
      // ignore because we check relationships manually
      add("eteCourseCompletionEvent")
      add("contactOutcome")
    }

    return reflectionCompare(
      this,
      other,
      excludeFields,
    ) == 0
  }

  @Suppress("USELESS_IS_CHECK")
  override fun equals(other: Any?): Boolean {
    if (this === other) return true
    if (other == null) return false
    val oEffectiveClass =
      if (other is HibernateProxy) other.hibernateLazyInitializer.persistentClass else other.javaClass
    val thisEffectiveClass =
      this.asHibernateProxy()?.hibernateLazyInitializer?.persistentClass ?: this.javaClass
    if (thisEffectiveClass != oEffectiveClass) return false
    other as EteCourseCompletionEventResolutionEntity

    return id == other.id
  }

  @Suppress("USELESS_IS_CHECK")
  override fun hashCode(): Int = this.asHibernateProxy()?.hibernateLazyInitializer?.persistentClass?.hashCode() ?: javaClass.hashCode()

  override fun toString(): String = "EteCourseCompletionEventResolutionEntity(id=$id)"

  companion object
}

enum class EteCourseCompletionResolution {
  CREDIT_TIME,
  DONT_CREDIT_TIME,
}
