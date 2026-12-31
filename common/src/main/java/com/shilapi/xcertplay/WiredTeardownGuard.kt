package com.shilapi.xcertplay

import com.shilapi.xcertplay.orchestration.CarPlayController

/** Track unfinished wired work without keeping a retired controller or Activity alive. */
internal object WiredTeardownGuard {
    private val pending = mutableMapOf<Int, () -> Boolean>()

    @Synchronized fun hold(controller: CarPlayController) {
        pending[controller.diagnosticAttempt] = controller.wiredCloseProbe()
    }

    @Synchronized fun prune() {
        pending.entries.removeAll { it.value.invoke() }
    }

    @Synchronized fun pendingControllerAttempts(): List<Int> {
        prune()
        return pending.keys.toList()
    }
}
