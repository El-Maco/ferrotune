package com.ferrotune.core.actions

import com.ferrotune.core.network.generated.LidarrStatusResponse
import com.ferrotune.core.testing.FakeApiProvider
import com.ferrotune.core.testing.FakeFerrotuneApi
import com.ferrotune.core.testing.testAccount
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlinx.coroutines.test.runTest

class LidarrRepositoryTest {

    private fun status() = LidarrStatusResponse(
        enabled = true,
        configured = true,
        available = true,
        connected = true,
        version = "3.1.0",
        error = null,
        url = "http://lidarr:8686",
        hasApiKey = true,
        rootFolder = "/music",
        qualityProfileId = 1,
        metadataProfileId = 2,
        monitorNewItems = "none",
        addImportListExclusion = false,
        pathLidarrPrefix = "",
        pathFerrotunePrefix = "",
    )

    @Test
    fun nonAdminNeverCallsTheApi() = runTest {
        var calls = 0
        val api = FakeFerrotuneApi(onLidarrStatus = { calls++; status() })
        val repository = LidarrRepository(
            FakeApiProvider(api, testAccount().copy(isAdmin = false)),
        )

        assertNull(repository.status())
        assertEquals(0, calls)
    }

    @Test
    fun adminStatusIsCached() = runTest {
        var calls = 0
        val api = FakeFerrotuneApi(onLidarrStatus = { calls++; status() })
        val repository = LidarrRepository(
            FakeApiProvider(api, testAccount().copy(isAdmin = true)),
        )

        assertEquals("3.1.0", repository.status()?.version)
        assertEquals("3.1.0", repository.status()?.version)
        assertEquals(1, calls)
    }
}
