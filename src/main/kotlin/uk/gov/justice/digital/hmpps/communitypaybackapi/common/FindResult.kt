package uk.gov.justice.digital.hmpps.communitypaybackapi.common

sealed interface FindResult<T> {
  class None<T> : FindResult<T>
  class Unknown<T> : FindResult<T>
  data class Found<T>(private val inner: T) : FindResult<T> {
    override val value: T?
      get() = this.inner
  }

  val value: T?
    get() = null

  companion object {
    fun <T> find(code: String?, findFunc: (String) -> T?): FindResult<T> = code?.let {
      when (val entity = findFunc(it)) {
        null -> Unknown()
        else -> Found(entity)
      }
    } ?: None()
  }
}
