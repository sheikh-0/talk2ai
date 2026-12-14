package app.talk2ai.place

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceTextTest {
    @Test
    fun `an address comes with its coordinates, and coordinates stand alone without one`() {
        assertEquals(
            "Av. Marginal 10, 2750 Cascais, Portugal (coordinates 38.69712, -9.42100)",
            PlaceText.of(" Av. Marginal 10, 2750 Cascais, Portugal ", 38.697123, -9.421),
        )
        assertEquals("coordinates 38.69712, -9.42100", PlaceText.of(null, 38.697123, -9.421))
    }
}
