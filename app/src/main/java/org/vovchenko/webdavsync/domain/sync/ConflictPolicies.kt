package org.vovchenko.webdavsync.domain.sync

import org.vovchenko.webdavsync.data.model.ConflictPolicy
import org.vovchenko.webdavsync.domain.model.SyncAction

/** Applies a pair's [ConflictPolicy] to the planned actions before anything is transferred. */
object ConflictPolicies {

    data class Applied(
        val actions: List<SyncAction>,
        /** Conflicts set aside by [ConflictPolicy.SKIP]; both versions stay where they are. */
        val skipped: List<SyncAction.Conflict>,
    )

    fun apply(policy: ConflictPolicy, actions: List<SyncAction>): Applied = when (policy) {
        ConflictPolicy.NEWER_WINS -> Applied(actions, emptyList())
        ConflictPolicy.SERVER_WINS -> Applied(actions.map { it.withWinner(SyncAction.Side.REMOTE) }, emptyList())
        ConflictPolicy.DEVICE_WINS -> Applied(actions.map { it.withWinner(SyncAction.Side.LOCAL) }, emptyList())
        ConflictPolicy.SKIP -> {
            val (skipped, kept) = actions.partition { it is SyncAction.Conflict }
            Applied(kept, skipped.filterIsInstance<SyncAction.Conflict>())
        }
    }

    private fun SyncAction.withWinner(side: SyncAction.Side): SyncAction =
        if (this is SyncAction.Conflict) copy(winningSide = side) else this
}
