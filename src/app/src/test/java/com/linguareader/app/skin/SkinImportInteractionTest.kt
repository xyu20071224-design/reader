package com.linguareader.app.skin

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ApplicationProvider
import com.linguareader.app.R
import com.linguareader.app.ShelfAppearance
import com.linguareader.app.ShelfAppearanceSheet
import com.linguareader.app.UiAnimSpeed
import com.linguareader.shared.ui.skin.ImageSkinBuilder
import com.linguareader.shared.ui.skin.SkinBuiltIns
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w411dp-h1800dp-mdpi")
class SkinImportInteractionTest {
    @get:Rule val compose = createComposeRule()
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun validSelectionAppliesAndFailedOrCancelledReplacementKeepsTheSameSkin() {
        val color = 0xff176963.toInt()
        val valid = Uri.parse("content://skin-picker/photos/teal")
        val invalid = Uri.parse("content://skin-picker/photos/broken")
        val png = skinTestPng(color)
        val resolver = shadowOf(context.contentResolver)
        resolver.registerInputStreamSupplier(valid) { png.inputStream() }
        resolver.registerInputStreamSupplier(invalid) { byteArrayOf(1, 2, 3).inputStream() }
        val expected = ImageSkinBuilder.fromImage(intArrayOf(color), 1, 1, context.getString(R.string.skin_custom_name))
        val applications = mutableListOf<String?>()
        var nextResult: Uri? = valid
        var launches = 0
        val owner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?
                ) {
                    val request = contract.createIntent(context, input)
                    assertEquals(Intent.ACTION_OPEN_DOCUMENT, request.action)
                    assertEquals(listOf("image/*"), request.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)?.toList())
                    launches++
                    val uri = nextResult
                    if (uri == null) dispatchResult(requestCode, Activity.RESULT_CANCELED, null)
                    else dispatchResult(requestCode, Activity.RESULT_OK, Intent().setData(uri))
                }
            }
        }
        SkinStore.clearCustom(context)
        SkinStore.selectBuiltIn(context, SkinBuiltIns.dark.id)
        compose.setContent {
            var selected by remember { mutableStateOf(SkinStore.selected(context)) }
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides owner) {
                AppSkinTheme(selected, null, false) {
                    ShelfAppearanceSheet(
                        appearance = ShelfAppearance(),
                        onAppearanceChange = {},
                        animSpeed = UiAnimSpeed.NORMAL,
                        onAnimSpeedChange = {},
                        onReaderThemeChange = {},
                        onSkinChange = { skin ->
                            applications.add(skin?.id)
                            selected = skin
                        },
                        onDismiss = {}
                    )
                }
            }
        }

        compose.onNodeWithText(context.getString(R.string.skin_pick_image)).performClick()
        awaitFeedback(R.string.skin_import_done)
        compose.onNodeWithText(expected.name).assertIsSelected()
        compose.runOnIdle {
            assertEquals(expected.colors, SkinStore.selected(context)?.colors)
            nextResult = invalid
        }

        compose.onNodeWithText(context.getString(R.string.skin_replace_image)).performClick()
        awaitFeedback(R.string.skin_import_failed)
        compose.onNodeWithText(expected.name).assertIsSelected()
        compose.runOnIdle {
            assertEquals(expected.id, SkinStore.currentCustom(context)?.id)
            nextResult = null
        }

        compose.onNodeWithText(context.getString(R.string.skin_replace_image)).performClick()
        compose.onNodeWithText(context.getString(R.string.skin_import_failed)).assertDoesNotExist()
        compose.onNodeWithText(context.getString(R.string.skin_import_done)).assertDoesNotExist()
        compose.onNodeWithText(expected.name).assertIsSelected()
        compose.runOnIdle {
            assertEquals(3, launches)
            assertEquals(listOf(expected.id), applications)
            assertEquals(expected.id, SkinStore.selected(context)?.id)
        }
    }

    private fun awaitFeedback(message: Int) {
        val label = context.getString(message)
        compose.waitUntil(timeoutMillis = 10_000) {
            compose.onAllNodesWithText(label).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(label).assertIsDisplayed()
    }
}
