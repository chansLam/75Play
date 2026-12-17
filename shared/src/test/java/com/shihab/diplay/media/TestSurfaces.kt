// SPDX-License-Identifier: AGPL-3.0-only
package com.shihab.diplay.media

import android.graphics.SurfaceTexture
import android.view.Surface
import org.junit.rules.ExternalResource

/** JUnit releases both native objects after the test's decoder teardown has completed. */
class TestSurfaces : ExternalResource() {
    private val owned = mutableListOf<Pair<Surface, SurfaceTexture>>()

    fun create(): Surface {
        val texture = SurfaceTexture(0)
        return Surface(texture).also { owned.add(it to texture) }
    }

    override fun after() {
        for ((surface, texture) in owned) {
            surface.release()
            texture.release()
        }
        owned.clear()
    }
}
