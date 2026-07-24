package com.agentictest.crawler

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Test

class ViewFingerprintTest {

    private val base = readFixture("login-screen.xml")

    private fun readFixture(name: String): String =
        requireNotNull(javaClass.classLoader.getResourceAsStream(name)) { "missing fixture $name" }
            .readBytes().decodeToString()

    @Test
    fun `fingerprint is invariant to text and bounds changes`() {
        // Same structure, different dynamic content (text) and layout (bounds).
        val mutated = base
            .replace("Invalid credentials", "Session expired, please retry")
            .replace("""bounds="[100,700][980,820]"""", """bounds="[50,650][900,760]"""")
            .replace("""text="LOGIN"""", """text="Sign in"""")
        assertEquals(ViewFingerprint.fingerprint(base), ViewFingerprint.fingerprint(mutated))
    }

    @Test
    fun `fingerprint changes when structure changes`() {
        // Remove the error TextView node — a structural change.
        val structural = base.replace(
            Regex("""<node index="3" class="android.widget.TextView"[^>]*/>"""),
            "",
        )
        assertNotEquals(ViewFingerprint.fingerprint(base), ViewFingerprint.fingerprint(structural))
    }

    @Test
    fun `fingerprint changes when a class changes`() {
        val changed = base.replace("android.widget.Button", "android.widget.ImageButton")
        assertNotEquals(ViewFingerprint.fingerprint(base), ViewFingerprint.fingerprint(changed))
    }
}
