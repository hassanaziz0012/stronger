package app.stronger

import app.stronger.ui.components.Toast
import app.stronger.ui.components.enqueue
import org.junit.Assert.assertEquals
import org.junit.Test

class ToastTest {
    @Test fun unkeyedToastsQueueInOrder() {
        val q = emptyList<Toast>().enqueue(Toast("a")).enqueue(Toast("b"))
        assertEquals(listOf("a", "b"), q.map { it.message })
    }

    @Test fun sameKeyReplacesInPlace() {
        val q = emptyList<Toast>()
            .enqueue(Toast("sync 1", key = "sync"))
            .enqueue(Toast("other"))
            .enqueue(Toast("sync 2", key = "sync"))
        assertEquals(listOf("sync 2", "other"), q.map { it.message })
    }

    @Test fun everyToastGetsItsOwnId() {
        assertEquals(2, setOf(Toast("x").id, Toast("x").id).size)
    }
}
