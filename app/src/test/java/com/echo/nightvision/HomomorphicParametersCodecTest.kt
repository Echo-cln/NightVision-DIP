package com.echo.nightvision

import com.echo.nightvision.data.decodeProcessParameters
import com.echo.nightvision.data.encodeProcessParameters
import com.echo.nightvision.processing.ProcessParameters
import org.junit.Assert.*
import org.junit.Test

class HomomorphicParametersCodecTest {
    @Test fun restoresAllHomomorphicParameters() {
        val p=ProcessParameters(auto=false,homomorphicEnabled=true,homomorphicLow=.45f,
            homomorphicHigh=1.55f,homomorphicCutoff=.09f,homomorphicStrength=63f)
        assertEquals(p,decodeProcessParameters(encodeProcessParameters(p)))
    }

    @Test fun existingRecordsDefaultToDisabled() {
        val p=decodeProcessParameters("{}")!!
        assertFalse(p.homomorphicEnabled)
        assertEquals(.6f,p.homomorphicLow)
        assertEquals(1.2f,p.homomorphicHigh)
        assertEquals(.05f,p.homomorphicCutoff)
        assertEquals(70f,p.homomorphicStrength)
    }
}
