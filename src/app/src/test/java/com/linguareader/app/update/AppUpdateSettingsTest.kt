package com.linguareader.app.update

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 自动更新设置：默认值与持久化往返。 */
@RunWith(RobolectricTestRunner::class)
class AppUpdateSettingsTest {

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Test
    fun `auto check defaults to off`() {
        // 隐私边界：自动检查是出网行为，出厂必须默认关闭。
        assertFalse(AppUpdateSettings.load(context).autoCheckEnabled)
        assertFalse(AppUpdateSettings.load(context).ubuntuMirrorEnabled)
    }

    @Test
    fun `settings round trip`() {
        AppUpdateSettings.save(context, AppUpdateSettings(autoCheckEnabled = true))
        assertTrue(AppUpdateSettings.load(context).autoCheckEnabled)
        AppUpdateSettings.save(context, AppUpdateSettings(autoCheckEnabled = false))
        assertFalse(AppUpdateSettings.load(context).autoCheckEnabled)
    }

    @Test
    fun `changing auto check preserves explicit mirror consent and vice versa`() {
        val repository = AppUpdateRepository(context)
        repository.setUbuntuMirror(true)
        repository.setAutoCheck(true)
        assertTrue(AppUpdateSettings.load(context).ubuntuMirrorEnabled)
        assertTrue(AppUpdateSettings.load(context).autoCheckEnabled)
        repository.setAutoCheck(false)
        assertTrue(AppUpdateSettings.load(context).ubuntuMirrorEnabled)
        repository.setUbuntuMirror(false)
        assertFalse(AppUpdateSettings.load(context).autoCheckEnabled)
        assertFalse(AppUpdateSettings.load(context).ubuntuMirrorEnabled)
    }
}
