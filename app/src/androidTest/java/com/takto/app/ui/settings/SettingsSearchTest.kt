package com.takto.app.ui.settings

import android.content.res.Configuration
import android.view.ContextThemeWrapper
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ScrollView
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import com.takto.app.R
import com.takto.app.playback.PlaybackConnection
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class SettingsSearchTest {
    @Test fun sharedSearchPillFiltersAndClearsSettingsInBothOrientations() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync {
            for ((width, height) in listOf(390 to 740, 840 to 320)) {
                val configuration = Configuration(instrumentation.targetContext.resources.configuration).apply {
                    orientation = if (width > height) Configuration.ORIENTATION_LANDSCAPE
                        else Configuration.ORIENTATION_PORTRAIT
                    screenWidthDp = width
                    screenHeightDp = height
                }
                val context = ContextThemeWrapper(
                    instrumentation.targetContext.createConfigurationContext(configuration), R.style.Theme_Takto,
                )
                val page = SettingsPage(context, ScrollView(context), {}, { true },
                    PlaybackConnection(context), null)
                fun dp(value: Int) = (value * context.resources.displayMetrics.density).roundToInt()
                page.measure(View.MeasureSpec.makeMeasureSpec(dp(width), View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(dp(height), View.MeasureSpec.EXACTLY))
                page.layout(0, 0, dp(width), dp(height))

                fun hasLabel(resource: Int): Boolean {
                    val text = context.getString(resource)
                    val matches = ArrayList<View>()
                    page.findViewsWithText(matches, text, View.FIND_VIEWS_WITH_TEXT)
                    return matches.filterIsInstance<TextView>().any { it.text.toString() == text }
                }
                fun hasText(text: String): Boolean {
                    val matches = ArrayList<View>()
                    page.findViewsWithText(matches, text, View.FIND_VIEWS_WITH_TEXT)
                    return matches.filterIsInstance<TextView>().any { it.text.toString() == text }
                }

                val pill = page.findViewById<View>(R.id.search_pill)
                val field = pill.findViewById<EditText>(R.id.query)
                val clear = pill.findViewById<ImageButton>(R.id.clear)
                assertEquals(dp(48), pill.height)
                assertEquals(minOf(dp(480), dp(width) - 2 * dp(16)), pill.width)
                assertEquals(context.getString(R.string.settings_search_hint), field.hint.toString())
                assertEquals(EditorInfo.IME_ACTION_SEARCH, field.imeOptions and EditorInfo.IME_MASK_ACTION)
                assertEquals(View.GONE, clear.visibility)
                assertTrue(hasLabel(R.string.settings_music))
                assertFalse(hasText("Performance"))
                assertFalse(hasText("Cassette Customization"))
                assertFalse(hasText("Filter and sort"))

                field.setText(context.getString(R.string.settings_repeat))
                assertEquals(View.VISIBLE, clear.visibility)
                assertTrue(hasLabel(R.string.settings_repeat))
                assertFalse(hasLabel(R.string.settings_music))

                assertTrue(clear.performClick())
                assertEquals("", field.text.toString())
                assertEquals(View.GONE, clear.visibility)
                assertTrue(hasLabel(R.string.settings_music))

                field.setText("Filter and sort")
                assertTrue(hasLabel(R.string.settings_no_results))
                assertFalse(hasText("Filter and sort"))
            }
        }
    }
}
