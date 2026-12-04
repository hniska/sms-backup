package se.niska.smsbackup.auth

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class AuthErrorsTest {
    private val pkg = "se.niska.smsbackup"
    private val sha1 = "AA:BB:CC:DD"

    @Test fun `unregistered client explains the cloud setup with package and sha1`() {
        val text = AuthErrors.explain("8: [8] Unknown error [status=UNREGISTERED_ON_API_CONSOLE].", pkg, sha1)
        assertContains(text, "Android OAuth client")
        assertContains(text, pkg)
        assertContains(text, sha1)
        assertFalse(text.contains("cancelled"))
    }

    @Test fun `developer error code 10 gets the same explanation`() {
        assertContains(AuthErrors.explain("10: DEVELOPER_ERROR", pkg, sha1), sha1)
    }

    @Test fun `user cancel says cancelled`() {
        assertEquals("Google sign-in was cancelled.", AuthErrors.explain("16: [16] User cancelled flow.", pkg, sha1))
    }

    @Test fun `other errors show the raw message`() {
        assertEquals("Google sign-in failed: 7: NETWORK_ERROR", AuthErrors.explain("7: NETWORK_ERROR", pkg, sha1))
    }
}
