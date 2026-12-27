/*
 * Copyright 2026 Daryl Denson and Expressive Launcher contributors.
 * SPDX-License-Identifier: Apache-2.0
 * https://github.com/denson9874/ExpressiveLauncher
 */

package app.lawnchair.smartspace

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import androidx.test.core.app.ApplicationProvider
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = Application::class)
class DoubleShadowIconDrawableTest {

    @Test
    fun generateShadowBitmap_recyclesTemporaryAlphaBitmapsWithoutRecyclingSource() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val sourceBitmap = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888)
        val extractedTemporaries = mutableListOf<Bitmap>()

        val shadowBitmap = DoubleShadowIconDrawable.generateShadowBitmap(
            iconBitmap = sourceBitmap,
            context = context,
            extractAlpha = { _, _, offset ->
                offset[0] = 0
                offset[1] = 0
                Bitmap.createBitmap(24, 24, Bitmap.Config.ALPHA_8).also {
                    extractedTemporaries.add(it)
                }
            },
        )

        assertThat(extractedTemporaries).isNotEmpty()
        extractedTemporaries.forEach { temp ->
            assertThat(temp.isRecycled).isTrue()
        }
        assertThat(sourceBitmap.isRecycled).isFalse()
        assertThat(shadowBitmap.isRecycled).isFalse()
        assertThat(shadowBitmap.width).isEqualTo(24)
        assertThat(shadowBitmap.height).isEqualTo(24)

        sourceBitmap.recycle()
        shadowBitmap.recycle()
    }

    @Test
    fun constructorAndSetTint_adjustsShadowAlphaByLuminance() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val drawable = DoubleShadowIconDrawable(ColorDrawable(Color.WHITE), context)

        assertThat(drawable.numberOfLayers).isEqualTo(2)
        assertThat(drawable.bounds.width()).isGreaterThan(0)

        drawable.setTint(Color.WHITE)
        assertThat(drawable.getDrawable(0).alpha).isEqualTo(255)

        drawable.setTint(Color.BLACK)
        assertThat(drawable.getDrawable(0).alpha).isEqualTo(0)
    }
}
