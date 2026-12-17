// SPDX-License-Identifier: AGPL-3.0-only
package com.shihab.diplay.connect

/** Begin/cancel on the UI thread. Workers may check the returned predicate between radio calls. */
class ConnectionPreparation {
    @Volatile private var active: Any? = null

    fun begin(): () -> Boolean {
        val token = Any()
        active = token
        return { active === token }
    }

    fun cancel() {
        active = null
    }
}
