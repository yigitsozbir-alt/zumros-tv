package tv.zumros.app.core.speech

/**
 * Which speech service to ask first. A television can have several, and not each of them hears
 * the microphone in the remote: one that has just failed goes behind the others, so that trying
 * again is not the same thing again.
 */
class ServiceOrder<T> {
    private val behind = mutableListOf<T>()

    fun of(services: List<T>): List<T> = services.sortedBy(behind::indexOf)

    fun worked(service: T) {
        behind -= service
    }

    fun failed(service: T) {
        behind -= service
        behind += service
    }
}
