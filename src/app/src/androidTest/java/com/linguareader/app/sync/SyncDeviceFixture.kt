package com.linguareader.app.sync

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import org.junit.rules.ExternalResource
import java.io.File
import java.util.UUID

/** A new Android client per test; controllers reopened inside one test share durable storage. */
class SyncDeviceFixture : ExternalResource() {
    lateinit var context: Context
        private set
    private val app: Context get() = ApplicationProvider.getApplicationContext()
    private lateinit var root: File
    private val preferences = mutableSetOf<String>()

    override fun before() {
        val namespace = "sync-device-" + UUID.randomUUID()
        root = File(app.cacheDir, namespace)
        val files = File(root, "files").apply { check(mkdirs()) }
        val cache = File(root, "cache").apply { check(mkdirs()) }
        context = object : ContextWrapper(app) {
            override fun getFilesDir(): File = files
            override fun getCacheDir(): File = cache
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences {
                val scopedName = "$namespace-$name"
                synchronized(preferences) { preferences.add(scopedName) }
                return baseContext.getSharedPreferences(scopedName, mode)
            }
        }
    }

    override fun after() {
        val names = synchronized(preferences) { preferences.toList() }
        for (name in names) {
            if (Build.VERSION.SDK_INT >= 24) app.deleteSharedPreferences(name)
            else app.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        root.deleteRecursively()
    }
}
