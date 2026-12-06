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
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.view.View.MeasureSpec
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import app.lawnchair.icons.LawnchairIconProvider
import app.lawnchair.smartspace.BcSmartspaceCard
import app.lawnchair.smartspace.PageIndicator
import com.android.launcher3.DeviceProfile
import com.android.launcher3.R
import com.android.launcher3.graphics.ShapeDelegate
import com.android.launcher3.popup.PopupContainerWithArrow
import com.android.launcher3.shortcuts.DeepShortcutView
import com.android.launcher3.util.BaseContext
import com.android.launcher3.util.TouchController
import com.android.launcher3.views.BaseDragLayer
import com.google.common.truth.Truth.assertThat
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.util.ReflectionHelpers
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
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
        ReflectionHelpers.setStaticField(LawnchairApp::class.java, "instance", app)
        shadowOf(Looper.getMainLooper()).idle()
    }

    @After
    fun tearDown() {
        Settings.Secure.putInt(context.contentResolver, "eos_black_theme", 0)
        shadowOf(Looper.getMainLooper()).idle()
        ReflectionHelpers.setStaticField(LawnchairApp::class.java, "instance", null)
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

    @Test(timeout = 30_000)
    fun deepShortcutView_darkPureBlack_replacesNearWhitePlatesAndPreservesColorfulGlyphs() {
        Settings.Secure.putInt(context.contentResolver, "eos_black_theme", 1)
        val nightConfig = Configuration(context.resources.configuration).apply {
            uiMode = (uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                Configuration.UI_MODE_NIGHT_YES
        }
        val darkContext = ContextThemeWrapper(
            context.createConfigurationContext(nightConfig),
            R.style.AppTheme,
        )

        // 1. AdaptiveIconDrawable with #FFFFFF background + vibrant green glyph (e.g. Play Store My apps)
        val greenFgBitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(15, 157, 88) }
            c.drawCircle(24f, 24f, 8f, p)
        }
        val adaptiveShortcut = AdaptiveIconDrawable(
            ColorDrawable(Color.WHITE),
            BitmapDrawable(darkContext.resources, greenFgBitmap),
        )
        val replatedAdaptive = DeepShortcutView.tryReplateNearWhiteShortcutForDark(
            darkContext,
            adaptiveShortcut,
        ) as? BitmapDrawable
        assertThat(replatedAdaptive).isNotNull()
        val outBmp = replatedAdaptive!!.bitmap
        // Outer ring pixel must be #26262B Pure Black shortcut plate, never #FFFFFF
        val ringPixel = outBmp.getPixel(outBmp.width / 2, (outBmp.height * 0.14f).toInt())
        assertThat(ringPixel).isEqualTo(DeepShortcutView.PURE_BLACK_SHORTCUT_PLATE_COLOR)
        // Center pixel must preserve the green glyph
        val centerPixel = outBmp.getPixel(outBmp.width / 2, outBmp.height / 2)
        assertThat(Color.green(centerPixel)).isGreaterThan(Color.red(centerPixel) + 80)

        // 2. Non-adaptive transparent-corner grey glyph (e.g. Bible Read/Plans)
        val greyGlyphBitmap = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply {
            val c = Canvas(this)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(136, 136, 136) }
            c.drawRect(16f, 16f, 32f, 32f, p)
        }
        val replatedStandalone = DeepShortcutView.tryReplateNearWhiteShortcutForDark(
            darkContext,
            BitmapDrawable(darkContext.resources, greyGlyphBitmap),
        ) as? BitmapDrawable
        assertThat(replatedStandalone).isNotNull()
        val standaloneBmp = replatedStandalone!!.bitmap
        val standaloneRing = standaloneBmp.getPixel(
            standaloneBmp.width / 2,
            (standaloneBmp.height * 0.12f).toInt(),
        )
        assertThat(standaloneRing).isEqualTo(DeepShortcutView.PURE_BLACK_SHORTCUT_PLATE_COLOR)
    }

    @Test(timeout = 30_000)
    fun popupSixIconRow_synchronizesMiddleSystemShortcutWidthWithSixIconHeader() {
        val uiContext = TestPopupContext(context)
        val inflater = LayoutInflater.from(uiContext)
        val popup = PopupContainerWithArrow<TestPopupContext>(uiContext, null, 0)

        val iconsRow = inflater.inflate(
            R.layout.system_shortcut_icons_container,
            popup,
            false,
        ) as LinearLayout
        repeat(6) { idx ->
            val layoutId = when (idx) {
                0 -> R.layout.system_shortcut_icon_only_start
                5 -> R.layout.system_shortcut_icon_only_end
                else -> R.layout.system_shortcut_icon_only
            }
            iconsRow.addView(inflater.inflate(layoutId, iconsRow, false))
            if (idx < 5) {
                iconsRow.addView(inflater.inflate(R.layout.system_shortcut_spacer, iconsRow, false))
            }
        }
        popup.addView(iconsRow)

        val widgetsRowContainer = inflater.inflate(
            R.layout.system_shortcut_rows_container,
            popup,
            false,
        ) as LinearLayout
        val widgetsShortcut = inflater.inflate(
            R.layout.system_shortcut,
            widgetsRowContainer,
            false,
        ) as DeepShortcutView
        widgetsRowContainer.addView(widgetsShortcut)
        popup.addView(widgetsRowContainer)

        val deepContainer = inflater.inflate(
            R.layout.deep_shortcut_container,
            popup,
            false,
        ) as LinearLayout
        val deepShortcut = inflater.inflate(
            R.layout.deep_shortcut,
            deepContainer,
            false,
        ) as DeepShortcutView
        deepContainer.addView(deepShortcut)
        popup.addView(deepContainer)

        popup.synchronizePopupRowWidths()
        popup.measure(MeasureSpec.UNSPECIFIED, MeasureSpec.UNSPECIFIED)

        val defaultSingleWidth = uiContext.resources.getDimensionPixelSize(R.dimen.bg_popup_item_width)
        val syncedWidth = iconsRow.measuredWidth
        assertThat(syncedWidth).isGreaterThan(defaultSingleWidth)
        assertThat(widgetsShortcut.measuredWidth).isEqualTo(syncedWidth)
        assertThat(widgetsRowContainer.measuredWidth).isEqualTo(syncedWidth)
        assertThat(deepShortcut.measuredWidth).isEqualTo(syncedWidth)
        assertThat(deepContainer.measuredWidth).isEqualTo(syncedWidth)
    }

    private class TestPopupContext(base: Context) :
        BaseContext(base, R.style.LauncherTheme, destroyOnDetach = false) {
        private val profile = DeviceProfile()
        private val dragLayer = object : BaseDragLayer<TestPopupContext>(this, null, 1) {
            override fun recreateControllers() {
                super.recreateControllers()
                mControllers = emptyArray<TouchController>()
            }
        }

        override fun getDragLayer(): BaseDragLayer<*> = dragLayer

        override fun getDeviceProfile(): DeviceProfile = profile
    }
}
