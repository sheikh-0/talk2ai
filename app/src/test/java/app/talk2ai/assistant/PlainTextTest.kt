package app.talk2ai.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class PlainTextTest {

    @Test
    fun `plain speech is left alone`() {
        assertEquals("It's 24 degrees, sunny. Enjoy!", PlainText.clean("It's 24 degrees, sunny. Enjoy!"))
    }

    @Test
    fun `citations, links and bare URLs are dropped`() {
        assertEquals(
            "Rain is expected after four. See the forecast.",
            PlainText.clean("Rain is expected after four ([ims.gov.il](https://ims.gov.il/en)). See [the forecast](https://x.y/z). https://a.b/c"),
        )
    }

    @Test
    fun `markdown structure is removed`() {
        assertEquals("Two options:\nThe A2, about 20 minutes.\nRoute 6, about 25.", PlainText.clean("## Two options:\n- The **A2**, about 20 minutes.\n2. Route `6`, about 25."))
    }
}
