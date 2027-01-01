package org.vovchenko.webdavsync.domain.sync

import org.junit.Assert.assertEquals
import org.junit.Test
import org.vovchenko.webdavsync.data.model.ConflictPolicy
import org.vovchenko.webdavsync.domain.model.SyncAction

class ConflictPoliciesTest {

    private val upload = SyncAction.UploadFile("a.txt")
    private val localWins = SyncAction.Conflict("b.txt", SyncAction.Side.LOCAL)
    private val remoteWins = SyncAction.Conflict("c.txt", SyncAction.Side.REMOTE)
    private val plan = listOf(upload, localWins, remoteWins)

    @Test
    fun `newer wins keeps the planned winners`() {
        val applied = ConflictPolicies.apply(ConflictPolicy.NEWER_WINS, plan)
        assertEquals(plan, applied.actions)
        assertEquals(emptyList<SyncAction.Conflict>(), applied.skipped)
    }

    @Test
    fun `server or device wins overrides every conflict and nothing else`() {
        val server = ConflictPolicies.apply(ConflictPolicy.SERVER_WINS, plan)
        assertEquals(listOf(upload, localWins.copy(winningSide = SyncAction.Side.REMOTE), remoteWins), server.actions)
        val device = ConflictPolicies.apply(ConflictPolicy.DEVICE_WINS, plan)
        assertEquals(listOf(upload, localWins, remoteWins.copy(winningSide = SyncAction.Side.LOCAL)), device.actions)
    }

    @Test
    fun `skip leaves conflicts out of the plan and reports them`() {
        val applied = ConflictPolicies.apply(ConflictPolicy.SKIP, plan)
        assertEquals(listOf(upload), applied.actions)
        assertEquals(listOf(localWins, remoteWins), applied.skipped)
    }
}
