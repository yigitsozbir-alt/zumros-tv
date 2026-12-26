package tv.zumros.app.core.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class ServiceOrderTest {

    private val order = ServiceOrder<String>()
    private val services = listOf("chosen", "other", "third")

    @Test
    fun `the device's own order stands until a service fails`() {
        assertEquals(services, order.of(services))
    }

    @Test
    fun `trying again is not the same thing again`() {
        order.failed("chosen")
        assertEquals(listOf("other", "third", "chosen"), order.of(services))
        order.failed("other")
        assertEquals(listOf("third", "chosen", "other"), order.of(services))
        order.failed("third")
        assertEquals("round and round", services, order.of(services))
        order.failed("chosen")
        assertEquals(listOf("other", "third", "chosen"), order.of(services))
    }

    @Test
    fun `a service that has heard the viewer is asked in its place again`() {
        order.failed("chosen")
        order.failed("other")
        order.worked("chosen")
        assertEquals(listOf("chosen", "third", "other"), order.of(services))
    }

    @Test
    fun `a service that has gone is not asked`() {
        order.failed("chosen")
        assertEquals(listOf("other"), order.of(listOf("other")))
    }
}
