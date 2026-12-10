package io.github.daneshselwal.cmfcompanion

import io.github.daneshselwal.cmfcompanion.sync.WatchLink
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DeadLinkTest {
    private class DeadObjectException : RuntimeException() // same simple name as Android's

    @Test fun deadObjectIsADeadLink() = assertTrue(WatchLink.deadLink(DeadObjectException()))
    @Test fun wrappedDeadObjectIsADeadLink() = assertTrue(WatchLink.deadLink(IllegalStateException("send", DeadObjectException())))
    @Test fun watchErrorsAreNot() = assertFalse(WatchLink.deadLink(IllegalStateException("watch said no")))
    @Test fun nullIsNot() = assertFalse(WatchLink.deadLink(null))
}
