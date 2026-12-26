package com.yet1other.bit.ui.common

import com.yet1other.bit.ui.common.CameraPermission.State
import dev.brewkits.grant.AppGrant
import dev.brewkits.grant.GrantStatus
import dev.brewkits.grant.testing.MultiGrantFakeManager
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class CameraPermissionTest {
    private val grants = MultiGrantFakeManager()

    @Test
    fun lookingNeverAsksAndSeesAChangeInTheSystemSettings() = runTest {
        val camera = CameraPermission(grants, hasCamera = true)
        assertEquals(State.NotAsked, camera.current())

        grants.setStatus(AppGrant.CAMERA, GrantStatus.DENIED_ALWAYS)
        assertEquals(State.Refused, camera.current())
        grants.setStatus(AppGrant.CAMERA, GrantStatus.GRANTED)
        assertEquals(State.Allowed, camera.current())
        assertEquals(State.Allowed, camera.request())
        assertEquals(0, grants.requestCount)
    }

    @Test
    fun aQuestionWithoutAYesIsARefusal() = runTest {
        for (answer in listOf(GrantStatus.DENIED, GrantStatus.DENIED_ALWAYS, GrantStatus.BUSY, GrantStatus.NOT_DETERMINED)) {
            grants.setRequestResult(AppGrant.CAMERA, answer)
            assertEquals(State.Refused, CameraPermission(grants, hasCamera = true).request(), "$answer")
        }
        grants.setStatus(AppGrant.CAMERA, GrantStatus.DENIED)
        grants.setRequestResult(AppGrant.CAMERA, GrantStatus.GRANTED)
        assertEquals(State.Allowed, CameraPermission(grants, hasCamera = true).request(), "refused once, the system asks again")
    }

    @Test
    fun aPhoneWithoutACameraIsNeverAsked() = runTest {
        val camera = CameraPermission(grants, hasCamera = false)

        assertEquals(State.Missing, camera.current())
        assertEquals(State.Missing, camera.request())
        assertEquals(0, grants.requestCount)
    }
}
