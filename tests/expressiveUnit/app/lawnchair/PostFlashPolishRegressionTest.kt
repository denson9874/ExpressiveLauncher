/*
 * Copyright 2026, Expressive Launcher
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package app.lawnchair

import android.app.Application
import android.content.Context
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.icons.LawnchairIconProvider
import app.lawnchair.smartspace.BcSmartspaceCard
import app.lawnchair.smartspace.PageIndicator
import com.android.launcher3.R
import com.android.launcher3.graphics.ShapeDelegate
import com.google.common.truth.Truth.assertThat
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
class PostFlashPolishRegressionTest {

    private val context: Context
        get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        val app = LawnchairApp()
        ReflectionHelpers.callInstanceMethod<Any>(
            app,
            "attachBaseContext",
            ReflectionHelpers.ClassParameter.from(Context::class.java, context),
        )
    }

    @Test
    fun createRoundedRect_centersAtBoundsMidpointForNonZeroOrigin() {
        val polygon = ShapeDelegate.createRoundedRect(
            left = 500f,
            top = 20f,
            right = 900f,
            bottom = 420f,
            cornerR = 16f,
        )

        assertThat(polygon.centerX).isWithin(0.01f).of(700f)
        assertThat(polygon.centerY).isWithin(0.01f).of(220f)
    }

    @Test
    fun parseThemeEngineIconPackPackage_handlesEnabledDisabledAndMissing() {
        assertThat(LawnchairIconProvider.parseThemeEngineIconPackPackage(null)).isNull()
        assertThat(LawnchairIconProvider.parseThemeEngineIconPackPackage("")).isNull()
        assertThat(LawnchairIconProvider.parseThemeEngineIconPackPackage("{bad json")).isNull()
        assertThat(LawnchairIconProvider.parseThemeEngineIconPackPackage("""{"themes":{}}""")).isNull()

        assertThat(
            LawnchairIconProvider.parseThemeEngineIconPackPackage(
                """{"themes":{"icon_pack":{"enabled":true,"packageName":"com.example.pack"}}}""",
            ),
        ).isEqualTo("com.example.pack")

        assertThat(
            LawnchairIconProvider.parseThemeEngineIconPackPackage(
                """{"themes":{"icon_pack":{"enabled":false,"packageName":null}}}""",
            ),
        ).isEqualTo("")

        assertThat(
            LawnchairIconProvider.parseThemeEngineIconPackPackage(
                """{"themes":{"icon_pack":{"enabled":true,"packageName":"null"}}}""",
            ),
        ).isEqualTo("")
    }

    @Test
    fun allAppsSearchBarLayout_hasNoVisibleHintAndDoesNotShadowTypedText() {
        val parser = context.resources.getLayout(R.layout.search_container_all_apps)
        var foundInput = false
        var hintAttr: String? = null
        var contentDescAttr: String? = null
        try {
            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                if (event == XmlPullParser.START_TAG &&
                    parser.name == "app.lawnchair.allapps.FallbackSearchInputView"
                ) {
                    foundInput = true
                    hintAttr = parser.getAttributeValue(
                        "http://schemas.android.com/apk/res/android",
                        "hint",
                    )
                    contentDescAttr = parser.getAttributeValue(
                        "http://schemas.android.com/apk/res/android",
                        "contentDescription",
                    )
                    break
                }
                event = parser.next()
            }
        } finally {
            parser.close()
        }

        assertThat(foundInput).isTrue()
        assertThat(hintAttr).isNull()
        assertThat(contentDescAttr).isNull()
    }

    @Test
    fun smartspaceDateCard_clearsPaginationBarsAndInstallsTouchDelegate() {
        val themedContext = ContextThemeWrapper(context, R.style.AppTheme)
        val density = themedContext.resources.displayMetrics.density
        val widthPx = (360 * density).toInt()
        val smartspaceHeightPx =
            themedContext.resources.getDimensionPixelSize(R.dimen.enhanced_smartspace_height)

        val dateCard = LayoutInflater.from(themedContext).inflate(
            R.layout.smartspace_card_date,
            FrameLayout(themedContext),
            false,
        ) as BcSmartspaceCard
        dateCard.findViewById<TextView>(R.id.date).text = "Thu, Dec 3"
        dateCard.findViewById<TextView>(R.id.subtitle_text).text = "72°F"
        dateCard.measure(
            MeasureSpec.makeMeasureSpec(widthPx, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(smartspaceHeightPx, MeasureSpec.EXACTLY),
        )
        dateCard.layout(0, 0, widthPx, smartspaceHeightPx)

        val dateView = dateCard.findViewById<View>(R.id.date)
        val subtitleGroup = dateCard.findViewById<View>(R.id.smartspace_subtitle_group)
        val subtitleBottomInCard = dateCard.paddingTop + subtitleGroup.bottom

        val enhancedRoot = LayoutInflater.from(themedContext).inflate(
            R.layout.smartspace_enhanced,
            FrameLayout(themedContext),
            false,
        )
        val indicator = enhancedRoot.findViewById<PageIndicator>(R.id.smartspace_page_indicator)
        indicator.setNumPages(3)
        enhancedRoot.measure(
            MeasureSpec.makeMeasureSpec(widthPx, MeasureSpec.EXACTLY),
            MeasureSpec.makeMeasureSpec(smartspaceHeightPx, MeasureSpec.EXACTLY),
        )
        enhancedRoot.layout(0, 0, widthPx, smartspaceHeightPx)

        val indicatorDotsTop = indicator.top + indicator.paddingTop
        // Date view must not inflate its layout minHeight to 48dp (which pushes weather into the
        // pagination indicator); instead BcSmartspaceCard installs a TouchDelegate for the 48dp
        // touch target while keeping weather cleanly above the indicator even under Robolectric's
        // taller default font metrics.
        assertThat(dateView.minimumHeight).isEqualTo(0)
        assertThat(indicatorDotsTop).isGreaterThan(subtitleBottomInCard)
        assertThat(dateCard.touchDelegate).isNotNull()
    }
}
