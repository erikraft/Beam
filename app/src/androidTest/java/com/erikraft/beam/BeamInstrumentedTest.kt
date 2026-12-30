package com.erikraft.beam
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.erikraft.beam.transport.CapabilityDetector
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
@RunWith(AndroidJUnit4::class)
class BeamInstrumentedTest {
    @Test fun packageAndCapabilities() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.erikraft.beam", context.packageName)
        // Não presume NFC: só verifica que a detecção responde sem exceção.
        CapabilityDetector.detect(context)
    }
}
